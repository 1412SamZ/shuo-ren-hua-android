package com.example.humanizer.text;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A conservative, extractive cleaner for short Mandarin speech transcripts.
 *
 * <p>This class deliberately does not generate facts or paraphrase. It only
 * removes a small set of unmistakable fillers, applies explicit corrections
 * such as "周四，不对，周五", removes exact repeated clauses, and keeps the
 * original sentence order. It has no Android or third-party dependency so it
 * can be unit-tested on the JVM.</p>
 */
public final class SpokenTextCleaner {
    private static final Pattern SENTENCE_BOUNDARY = Pattern.compile("[。！？!?；;\\n\\r]+");
    private static final Pattern LEADING_FILLER = Pattern.compile(
            "^(?:嗯+|呃+|额+|啊+|哦+|那个|然后(?:那个|呢)?|就是说|怎么说呢|我觉得吧)[，,、\\s]*");
    private static final Pattern DELIMITED_FILLER = Pattern.compile(
            "([，,、])\\s*(?:嗯+|呃+|额+|啊+|哦+|那个|然后呢|就是说|怎么说呢|我觉得吧)(?=([，,、。！？!?；;]|$))");
    private static final Pattern CORRECTION = Pattern.compile(
            "([，,])\\s*(?:哦\\s*)?(?:不对|不)\\s*([，,])");
    private static final String CLOCK = "(?:上午|下午|早上|晚上|凌晨)?[0-9零一二三四五六七八九十百两]{1,4}(?:点|时)(?:[0-9零一二三四五六七八九十百两]{1,3}分)?";
    private static final Pattern DATE_OR_TIME = Pattern.compile(
            "(?:周[一二三四五六日天]|星期[一二三四五六日天])(?:" + CLOCK + ")?|" + CLOCK);
    private static final Pattern EXACT_DUPLICATE_CLAUSE = Pattern.compile(
            "([\\u4e00-\\u9fffA-Za-z0-9]{1,12})[，,、]\\1(?=([，,、。！？!?；;]|$))");
    private static final Pattern TRAILING_META = Pattern.compile("[，,、]\\s*(?:就这(?:两|两三|几)件事|就这些|以上|就这样)\\s*$");
    private static final Pattern TOPIC_REORDER = Pattern.compile(
            "^(.+?)这个事，我跟(.+?)(" + DATE_OR_TIME.pattern() + ")(对一下|确认一下|聊一下)(.*)$");

    private SpokenTextCleaner() {
    }

    /**
     * Cleans a transcript while preserving uncertain content. Null or blank
     * input returns the empty string.
     */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String source = normalize(raw);
        if (source.isEmpty()) {
            return "";
        }

        // A transcript without sentence punctuation is intentionally treated
        // as one unit. Guessing sentence boundaries here can delete facts.
        boolean hadHardBoundary = containsHardBoundary(source);
        List<String> pieces = split(source);
        List<String> cleaned = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String piece : pieces) {
            String sentence = cleanSentence(piece);
            if (sentence.isEmpty()) {
                continue;
            }
            String key = compact(sentence);
            if (key.isEmpty() || seen.contains(key)) {
                continue;
            }
            seen.add(key);
            cleaned.add(sentence);
        }
        // Do not drop merely similar sentences. Character TF-IDF cannot tell
        // "我让小王通知小张" from "我让小张通知小王"; the subject/object
        // reversal is a real fact. Exact duplicates were already removed by
        // the compact-key set above. A later ranking pass may *highlight*
        // candidates, but it must not delete content without an explicit
        // user-selected compression policy.
        if (cleaned.isEmpty()) {
            return "";
        }

        String result = join(cleaned);
        if (hadHardBoundary && !result.endsWith("。") && !result.endsWith("！") && !result.endsWith("？")) {
            result += "。";
        }
        return result;
    }

    private static String normalize(String value) {
        String text = value.replace('\u00a0', ' ')
                .replace('，', '，')
                .replace(',', '，')
                .replace(';', '；')
                .replace('?', '？')
                .replace('!', '！');
        text = text.replaceAll("[ \\t\\f\\u000B]+", " ");
        text = text.replaceAll("\\s*([，、。！？；])\\s*", "$1");
        return text.trim();
    }

    private static boolean containsHardBoundary(String text) {
        return text.indexOf('。') >= 0 || text.indexOf('！') >= 0 || text.indexOf('？') >= 0
                || text.indexOf('；') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0;
    }

    private static List<String> split(String text) {
        List<String> result = new ArrayList<>();
        Matcher matcher = SENTENCE_BOUNDARY.matcher(text);
        int start = 0;
        while (matcher.find()) {
            String piece = text.substring(start, matcher.start()).trim();
            if (!piece.isEmpty()) {
                // Keep the original terminal punctuation so that a question
                // remains a question after cleaning.
                result.add(piece + matcher.group());
            }
            start = matcher.end();
        }
        String tail = text.substring(start).trim();
        if (!tail.isEmpty()) {
            result.add(tail);
        }
        return result;
    }

    private static String cleanSentence(String input) {
        String sentence = input.trim();
        String terminal = "";
        Matcher terminalMatcher = Pattern.compile("([。！？；]+)$").matcher(sentence);
        if (terminalMatcher.find()) {
            terminal = terminalMatcher.group(1);
            sentence = sentence.substring(0, terminalMatcher.start()).trim();
        }
        sentence = applyExplicitCorrections(sentence);
        sentence = LEADING_FILLER.matcher(sentence).replaceFirst("");
        sentence = DELIMITED_FILLER.matcher(sentence).replaceAll("$1");
        sentence = EXACT_DUPLICATE_CLAUSE.matcher(sentence).replaceAll("$1");
        sentence = removeTrailingMeta(sentence);
        sentence = reorderTopic(sentence);
        sentence = sentence.replaceAll("[，、]{2,}", "，");
        sentence = sentence.replaceAll("^([，、])|([，、])$", "");
        if (sentence.trim().isEmpty()) {
            return "";
        }
        // A semicolon is a paragraph-level boundary for this short-output
        // cleaner; normalize it to a full stop while retaining ?/!.
        terminal = terminal.replace('；', '。');
        return sentence.trim() + terminal;
    }

    /**
     * Applies only corrections with explicit punctuation around the marker.
     * This avoids changing "不对劲", "对不对", or an uncertain "可能不...".
     */
    private static String applyExplicitCorrections(String sentence) {
        StringBuilder out = new StringBuilder(sentence);
        while (true) {
            String current = out.toString();
            Matcher marker = CORRECTION.matcher(current);
            if (!marker.find()) {
                break;
            }
            int markerStart = marker.start();
            int markerEnd = marker.end();
            // The comma at markerStart belongs to the correction itself; find
            // the delimiter before it. If none exists, the clause starts at 0.
            int previousComma = current.lastIndexOf("，", markerStart - 1);
            if (previousComma < 0) {
                previousComma = current.lastIndexOf(",", markerStart - 1);
            }
            int clauseStart = previousComma >= 0 ? previousComma + 1 : 0;
            int nextComma = current.indexOf("，", markerEnd);
            if (nextComma < 0) {
                nextComma = current.indexOf(",", markerEnd);
            }
            if (nextComma < 0 || nextComma > current.length()) {
                nextComma = current.length();
            }
            if (nextComma <= markerEnd) {
                break;
            }

            String oldChunk = current.substring(clauseStart, markerStart).trim();
            String replacement = current.substring(markerEnd, nextComma).trim();
            Matcher time = DATE_OR_TIME.matcher(oldChunk);
            if (!time.find() || replacement.isEmpty()) {
                // Do not spin forever on an ordinary phrase such as
                // "这个方案，不对，但是..."; it is not a date/time correction.
                break;
            }
            int absoluteStart = clauseStart + time.start();
            int absoluteEnd = clauseStart + time.end();
            // Build the replacement in one pass. This removes both the
            // explicit correction marker and its candidate, while retaining
            // the comma after the candidate and every surrounding word.
            String rewritten = current.substring(0, absoluteStart)
                    + replacement
                    + current.substring(absoluteEnd, markerStart)
                    + current.substring(nextComma);
            if (rewritten.equals(current)) {
                break;
            }
            out = new StringBuilder(rewritten);
        }
        return out.toString();
    }

    private static String removeTrailingMeta(String sentence) {
        String result = sentence;
        Matcher matcher = TRAILING_META.matcher(result);
        if (matcher.find()) {
            result = result.substring(0, matcher.start());
        }
        return result;
    }

    private static String reorderTopic(String sentence) {
        Matcher matcher = TOPIC_REORDER.matcher(sentence);
        if (!matcher.matches()) {
            return sentence;
        }
        String topic = matcher.group(1).trim();
        String person = matcher.group(2).trim();
        String time = matcher.group(3).trim();
        String action = matcher.group(4);
        String suffix = matcher.group(5).trim();
        return "我" + time + "跟" + person + action + topic + suffix;
    }

    private static String compact(String value) {
        return value.replaceAll("[，、。！？；\\s]", "");
    }

    /** Returns a sparse character TF-IDF vector for a Chinese sentence. */
    private static Map<String, Double> tfIdf(String sentence, List<String> corpus) {
        String text = compact(sentence);
        Map<String, Integer> termFrequency = new HashMap<>();
        for (int i = 0; i < text.length(); i++) {
            String token = String.valueOf(text.charAt(i));
            termFrequency.put(token, termFrequency.containsKey(token)
                    ? termFrequency.get(token) + 1 : 1);
        }
        Map<String, Double> vector = new HashMap<>();
        for (Map.Entry<String, Integer> entry : termFrequency.entrySet()) {
            int documentsWithToken = 0;
            for (String other : corpus) {
                if (compact(other).contains(entry.getKey())) {
                    documentsWithToken++;
                }
            }
            double idf = Math.log((corpus.size() + 1.0) / (documentsWithToken + 1.0)) + 1.0;
            vector.put(entry.getKey(), (entry.getValue() / (double) Math.max(1, text.length())) * idf);
        }
        return vector;
    }

    private static double cosine(Map<String, Double> left, Map<String, Double> right) {
        double dot = 0.0;
        double leftNorm = 0.0;
        double rightNorm = 0.0;
        for (double value : left.values()) {
            leftNorm += value * value;
        }
        for (double value : right.values()) {
            rightNorm += value * value;
        }
        for (Map.Entry<String, Double> entry : left.entrySet()) {
            Double other = right.get(entry.getKey());
            if (other != null) {
                dot += entry.getValue() * other;
            }
        }
        if (leftNorm == 0.0 || rightNorm == 0.0) {
            return 0.0;
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }

    private static String join(List<String> sentences) {
        StringBuilder result = new StringBuilder();
        for (String sentence : sentences) {
            // Each split piece retains its terminal punctuation. If a future
            // caller supplies a boundary-less piece after a punctuated one,
            // separate it conservatively with a full stop.
            if (result.length() > 0 && !endsWithBoundary(result)) {
                result.append('。');
            }
            result.append(sentence);
        }
        return result.toString();
    }

    private static boolean endsWithBoundary(CharSequence value) {
        if (value.length() == 0) return false;
        char last = value.charAt(value.length() - 1);
        return last == '。' || last == '！' || last == '？';
    }
}
