package com.example.huaren;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.example.huaren.speech.OfflineSpeech;
import com.example.humanizer.text.SpokenTextCleaner;

import java.util.Locale;

/** Main screen for the local-only voice-to-clear-text flow. */
public final class MainActivity extends Activity {
    private static final int RECORD_AUDIO_REQUEST = 40;
    private static final long MAX_RECORDING_MS = 60_000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private OfflineSpeech speech;
    private LinearLayout page;
    private ScrollView scroll;
    private TextView stateLabel;
    private TextView timerLabel;
    private Button recordButton;
    private LinearLayout recorderCard;
    private LinearLayout resultCard;
    private TextView summaryText;
    private TextView originalText;
    private Button originalToggle;
    private enum Stage { READY, PREPARING, RECORDING, PROCESSING, RESULT }
    private Stage stage = Stage.READY;
    private int session;
    private long startedAt;

    private final Runnable timerTick = new Runnable() {
        @Override public void run() {
            if (stage != Stage.RECORDING) return;
            long elapsed = Math.max(0, SystemClock.elapsedRealtime() - startedAt);
            timerLabel.setText(formatDuration(elapsed / 1000));
            if (elapsed >= MAX_RECORDING_MS) finishSpeech();
            else handler.postDelayed(this, 250);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(color(R.color.canvas));
        getWindow().setNavigationBarColor(color(R.color.canvas));
        speech = new OfflineSpeech(this);
        buildScreen();
    }

    private void buildScreen() {
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(color(R.color.canvas));
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(18), dp(22), dp(28));
        scroll.addView(page, new ViewGroup.LayoutParams(-1, -1));

        LinearLayout top = row();
        top.addView(text("说人话", 20, R.color.ink, true), weightParams(0, 1));
        TextView local = text("●  全程本地", 11, R.color.accent, false);
        local.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(local, wrapParams());
        page.addView(top, matchParams(dp(42)));

        TextView title = text("想说什么，\n直接开口。", 38, R.color.ink, true);
        title.setPadding(0, dp(30), 0, dp(14));
        page.addView(title, matchParams(-2));

        TextView intro = text("按一下开始说，说完就得到一段能直接发出去的话。", 16, R.color.muted, false);
        intro.setPadding(0, 0, 0, dp(20));
        intro.setLineSpacing(0, 1.35f);
        page.addView(intro, matchParams(-2));

        recorderCard = card();
        LinearLayout recorder = recorderCard;
        stateLabel = text("准备好了就开始", 12, R.color.muted, true);
        stateLabel.setGravity(Gravity.CENTER);
        stateLabel.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        recorder.addView(stateLabel, matchParams(-2));
        timerLabel = text("00:00", 44, R.color.ink, true);
        timerLabel.setGravity(Gravity.CENTER);
        recorder.addView(timerLabel, matchParams(dp(82)));
        recordButton = button("开始说", R.color.accent, R.color.accent_dark);
        recordButton.setOnClickListener(v -> toggleRecording());
        recorder.addView(recordButton, matchParams(dp(54)));
        TextView privacy = text("普通话 · 最长 1 分钟 · 不保存录音", 12, R.color.muted, false);
        privacy.setGravity(Gravity.CENTER);
        privacy.setPadding(0, dp(12), 0, 0);
        recorder.addView(privacy, matchParams(-2));
        page.addView(recorderCard);

        resultCard = card();
        resultCard.setVisibility(View.GONE);
        resultCard.addView(text("整理后的话", 12, R.color.accent, true), matchParams(dp(28)));
        summaryText = text("", 20, R.color.ink, false);
        summaryText.setLineSpacing(0, 1.45f);
        summaryText.setTextIsSelectable(true);
        summaryText.setPadding(0, dp(7), 0, dp(18));
        resultCard.addView(summaryText, matchParams(-2));

        LinearLayout actions = row();
        Button copy = button("复制", R.color.accent, R.color.accent_dark);
        copy.setOnClickListener(v -> copySummary());
        actions.addView(copy, weightParams(0, 1));
        Button again = button("再说一段", R.color.line, R.color.ink);
        again.setOnClickListener(v -> {
            showReady("准备好了就开始", false);
            toggleRecording();
        });
        LinearLayout.LayoutParams againParams = weightParams(0, 1);
        againParams.leftMargin = dp(8);
        actions.addView(again, againParams);
        resultCard.addView(actions, matchParams(dp(52)));

        originalToggle = button("查看原话", R.color.panel, R.color.muted);
        resultCard.addView(originalToggle, matchParams(dp(48)));
        originalText = text("", 14, R.color.muted, false);
        originalText.setVisibility(View.GONE);
        originalText.setTextIsSelectable(true);
        originalText.setLineSpacing(0, 1.4f);
        resultCard.addView(originalText, matchParams(-2));
        originalToggle.setOnClickListener(v -> {
            boolean showing = originalText.getVisibility() == View.VISIBLE;
            originalText.setVisibility(showing ? View.GONE : View.VISIBLE);
            originalToggle.setText(showing ? "查看原话" : "收起原话");
        });
        page.addView(resultCard);
        setContentView(scroll);
    }

    private void toggleRecording() {
        if (stage == Stage.RECORDING) {
            finishSpeech();
            return;
        }
        if (stage != Stage.READY) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_REQUEST);
            return;
        }
        beginSpeech();
    }

    private void beginSpeech() {
        if (stage != Stage.READY) return;
        stage = Stage.PREPARING;
        int activeSession = ++session;
        stateLabel.setText("正在准备麦克风…");
        stateLabel.setTextColor(color(R.color.muted));
        recordButton.setEnabled(false);
        speech.start(new OfflineSpeech.Listener() {
            @Override public void onRecording() {
                if (session != activeSession || stage != Stage.PREPARING) return;
                stage = Stage.RECORDING;
                startedAt = SystemClock.elapsedRealtime();
                stateLabel.setText("正在录音");
                stateLabel.setTextColor(color(R.color.accent));
                recordButton.setEnabled(true);
                recordButton.setText("说完了");
                styleButton(recordButton, R.color.danger, R.color.accent_dark);
                handler.post(timerTick);
            }

            @Override public void onTranscript(String transcript) {
                if (session != activeSession || (stage != Stage.RECORDING && stage != Stage.PROCESSING)) return;
                handler.removeCallbacks(timerTick);
                String original = transcript == null ? "" : transcript.trim();
                if (original.isEmpty()) {
                    showReady("没有听清，再说一遍吧", true);
                    return;
                }
                try {
                    String cleaned = SpokenTextCleaner.clean(original);
                    if (cleaned == null || cleaned.trim().isEmpty()) {
                        showReady("没有听清，再说一遍吧", true);
                    } else {
                        showResult(cleaned, original);
                    }
                } catch (RuntimeException ignored) {
                    showReady("没能整理这段话，请再试一次", true);
                }
            }

            @Override public void onError(String message) {
                if (session != activeSession) return;
                handler.removeCallbacks(timerTick);
                showReady(message == null || message.trim().isEmpty() ? "没有录好，请再试一次" : message, true);
            }
        });
    }

    private void finishSpeech() {
        if (stage != Stage.RECORDING) return;
        stage = Stage.PROCESSING;
        handler.removeCallbacks(timerTick);
        stateLabel.setText("正在整理…");
        stateLabel.setTextColor(color(R.color.muted));
        recordButton.setEnabled(false);
        speech.finish();
    }

    private void showResult(String summary, String original) {
        stage = Stage.RESULT;
        recorderCard.setVisibility(View.GONE);
        summaryText.setText(summary.trim());
        originalText.setText(original);
        resultCard.setVisibility(View.VISIBLE);
        scroll.announceForAccessibility("整理好了");
    }

    private void copySummary() {
        if (stage != Stage.RESULT) return;
        String value = summaryText.getText().toString().trim();
        if (value.isEmpty()) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        ClipData clip = ClipData.newPlainText("整理后的话", value);
        if (Build.VERSION.SDK_INT >= 33) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
    }

    private void showReady(String status, boolean error) {
        stage = Stage.READY;
        recorderCard.setVisibility(View.VISIBLE);
        resultCard.setVisibility(View.GONE);
        summaryText.setText("");
        originalText.setText("");
        originalText.setVisibility(View.GONE);
        originalToggle.setText("查看原话");
        timerLabel.setText("00:00");
        stateLabel.setText(status);
        stateLabel.setTextColor(color(error ? R.color.danger : R.color.muted));
        recordButton.setEnabled(true);
        recordButton.setText("开始说");
        styleButton(recordButton, R.color.accent, R.color.accent_dark);
        scroll.post(() -> scroll.scrollTo(0, 0));
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != RECORD_AUDIO_REQUEST || stage != Stage.READY) return;
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            beginSpeech();
        } else {
            showReady("请在系统设置中允许麦克风权限", true);
        }
    }

    @Override protected void onStop() {
        if (stage == Stage.PREPARING || stage == Stage.RECORDING || stage == Stage.PROCESSING) {
            ++session;
            handler.removeCallbacks(timerTick);
            speech.cancel();
            showReady("已结束本次录音，可以重新开始", false);
        }
        super.onStop();
    }

    @Override protected void onDestroy() {
        ++session;
        handler.removeCallbacksAndMessages(null);
        speech.close();
        super.onDestroy();
    }

    private LinearLayout row() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.HORIZONTAL); v.setGravity(Gravity.CENTER_VERTICAL); return v; }
    private LinearLayout card() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setPadding(dp(18), dp(18), dp(18), dp(18));
        GradientDrawable border = background(R.color.panel, 24);
        border.setStroke(dp(1), color(R.color.line));
        view.setBackground(border);
        LinearLayout.LayoutParams params = matchParams(-2);
        params.topMargin = dp(12);
        view.setLayoutParams(params);
        return view;
    }
    private Button button(String label, int background, int foreground) {
        Button view = new Button(this);
        view.setText(label);
        view.setTextSize(15);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setAllCaps(false);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(10), 0, dp(10), 0);
        view.setStateListAnimator(null);
        styleButton(view, background, foreground);
        return view;
    }
    private void styleButton(Button view, int background, int foreground) {
        view.setTextColor(color(foreground));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33888888), background(background, 14), null));
    }
    private GradientDrawable background(int fill, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color(fill));
        shape.setCornerRadius(dp(radius));
        return shape;
    }
    private TextView text(String value, float size, int foreground, boolean bold) { TextView v = new TextView(this); v.setText(value); v.setTextSize(size); v.setTextColor(color(foreground)); v.setTypeface(Typeface.DEFAULT, bold ? Typeface.BOLD : Typeface.NORMAL); return v; }
    private LinearLayout.LayoutParams matchParams(int height) { return new LinearLayout.LayoutParams(-1, height < 0 ? -2 : height); }
    private LinearLayout.LayoutParams wrapParams() { return new LinearLayout.LayoutParams(-2, -1); }
    private LinearLayout.LayoutParams weightParams(int width, float weight) { return new LinearLayout.LayoutParams(width, -1, weight); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private int color(int resource) { return getResources().getColor(resource); }
    private String formatDuration(long seconds) { return String.format(Locale.CHINA, "%02d:%02d", seconds / 60, seconds % 60); }
}
