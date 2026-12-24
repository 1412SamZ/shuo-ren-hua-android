package com.example.huaren.speech;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Small local-only speech adapter. It records 16 kHz mono PCM and decodes it
 * with the bundled SenseVoice model through sherpa-onnx. No network fallback is
 * present: if the model or microphone is unavailable the listener gets an error.
 */
public final class OfflineSpeech implements AutoCloseable {
    public interface Listener {
        void onRecording();
        void onTranscript(String transcript);
        void onError(String message);
    }

    private static final int SAMPLE_RATE = 16_000;
    private static final int MAX_SECONDS = 60;
    private final Context context;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Object lock = new Object();
    private volatile boolean closed;
    private volatile boolean recording;
    private volatile Listener currentListener;
    private int generation;
    private AudioRecord recorder;
    private short[] samples = new short[SAMPLE_RATE * MAX_SECONDS];
    private int sampleCount;
    private OfflineRecognizer recognizer;

    public OfflineSpeech(Context context) {
        this.context = context.getApplicationContext();
    }

    public void start(final Listener listener) {
        if (listener == null) return;
        final int session;
        synchronized (lock) {
            if (closed) {
                postError(listener, "语音模块已经关闭");
                return;
            }
            if (recording) return;
            recording = true;
            sampleCount = 0;
            currentListener = listener;
            session = ++generation;
        }
        executor.execute(() -> {
            try {
                ensureRecognizer();
                AudioRecord local = createRecorder();
                synchronized (lock) {
                    if (!isActive(session)) {
                        local.release();
                        return;
                    }
                    recorder = local;
                }
                local.startRecording();
                post(() -> { if (isActive(session)) listener.onRecording(); });
                readLoop(local, session);
            } catch (Throwable error) {
                synchronized (lock) {
                    if (generation == session) {
                        recording = false;
                        currentListener = null;
                    }
                    if (recorder != null) {
                        recorder.release();
                        recorder = null;
                    }
                }
                postError(listener, friendlyMessage(error));
            }
        });
    }

    public void finish() {
        synchronized (lock) {
            if (!recording) return;
            recording = false;
            if (recorder != null) {
                try { recorder.stop(); } catch (IllegalStateException ignored) { }
            }
        }
    }

    public void cancel() {
        synchronized (lock) {
            recording = false;
            currentListener = null;
            generation++;
            sampleCount = 0;
            if (recorder != null) {
                try { recorder.stop(); } catch (IllegalStateException ignored) { }
            }
        }
    }

    private boolean isActive(int session) {
        synchronized (lock) { return !closed && generation == session && recording; }
    }

    private void readLoop(AudioRecord local, int session) {
        short[] chunk = new short[1024];
        while (isActive(session) && sampleCount < samples.length) {
            int read = local.read(chunk, 0, chunk.length);
            if (read < 0) break;
            if (read == 0) continue;
            synchronized (lock) {
                if (!isActive(session)) break;
                int copy = Math.min(read, samples.length - sampleCount);
                System.arraycopy(chunk, 0, samples, sampleCount, copy);
                sampleCount += copy;
                if (copy < read) recording = false;
            }
        }
        Listener listener;
        float[] pcm;
        synchronized (lock) {
            try { local.stop(); } catch (IllegalStateException ignored) { }
            local.release();
            if (recorder == local) recorder = null;
            if (generation == session) recording = false;
            listener = generation == session ? currentListener : null;
            if (generation == session) currentListener = null;
            if (closed || listener == null) return;
            if (sampleCount == 0) {
                postError(listener, "没有录到可识别的语音，请再试一次");
                return;
            }
            pcm = new float[sampleCount];
            for (int i = 0; i < sampleCount; i++) pcm[i] = samples[i] / 32768.0f;
        }
        decode(pcm, listener);
    }

    private void decode(float[] pcm, Listener listener) {
        try {
                com.k2fsa.sherpa.onnx.OfflineStream stream = recognizer.createStream();
                stream.acceptWaveform(pcm, SAMPLE_RATE);
                recognizer.decode(stream);
                OfflineRecognizerResult result = recognizer.getResult(stream);
                String text = result.getText() == null ? "" : result.getText().trim();
                stream.release();
                post(() -> listener.onTranscript(text));
        } catch (Throwable error) {
            postError(listener, friendlyMessage(error));
        }
    }

    private AudioRecord createRecorder() {
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) min = SAMPLE_RATE;
        int buffer = Math.max(min, 4096);
        return new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buffer);
    }

    private void ensureRecognizer() {
        if (recognizer != null) return;
        OfflineModelConfig model = new OfflineModelConfig();
        model.getSenseVoice().setModel("model/model.int8.onnx");
        model.getSenseVoice().setLanguage("zh");
        model.getSenseVoice().setUseInverseTextNormalization(true);
        model.setTokens("model/tokens.txt");
        model.setModelType("sense_voice");
        model.setNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())));
        model.setProvider("cpu");

        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setFeatConfig(new FeatureConfig(SAMPLE_RATE, 80, 0.0f));
        config.setModelConfig(model);
        config.setDecodingMethod("greedy_search");
        recognizer = new OfflineRecognizer(context.getAssets(), config);
    }

    private void post(Runnable action) { main.post(action); }

    private void postError(Listener listener, String message) {
        post(() -> listener.onError(message));
    }

    private String friendlyMessage(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) return "无法启动本地语音识别";
        return "本地语音识别失败，请重试";
    }

    @Override public void close() {
        synchronized (lock) {
            closed = true;
            recording = false;
            currentListener = null;
            generation++;
            if (recorder != null) {
                try { recorder.stop(); } catch (IllegalStateException ignored) { }
            }
        }
        executor.execute(() -> {
            if (recognizer != null) {
                recognizer.release();
                recognizer = null;
            }
            executor.shutdown();
        });
    }
}
