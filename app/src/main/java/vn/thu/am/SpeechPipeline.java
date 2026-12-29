package vn.thu.am;

import android.content.res.AssetManager;
import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.File;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Pipeline Chặng 2 (Whisper Base int8 + lọc ảo giác & cắt câu theo HanziiTube):
 * - Hỗ trợ 2 chế độ Silero VAD (Phim nhanh <=8s, Bình thường <=12s)
 * - Hỗ trợ chế độ HanziiTube (8–15s): gom câu tối thiểu 8s, ép cắt ở 15s, cắt tự nhiên
 *   khi gặp khoảng lặng >= 400ms (RMS < 0.003), và bỏ qua đoạn có tỷ lệ khung có tiếng < 12%.
 * - Lọc câu lặp / câu ảo giác (blocklist) bê từ file index HanziiTube.
 */
public class SpeechPipeline {
    public static final int SAMPLE_RATE = 16000;
    public static final int VAD_WINDOW_SIZE = 512; // 32 ms ở 16 kHz (Silero VAD v5)
    private static final int MAX_QUEUE_SIZE = 8;

    // Thông số cắt câu & lọc im lặng lấy từ HanziiTube (index HTML)
    private static final int HANZII_MIN_SAMPLES = 8 * SAMPLE_RATE;   // tối thiểu 8s mới xét cắt
    private static final int HANZII_MAX_SAMPLES = 15 * SAMPLE_RATE;  // ép cắt ở 15s
    private static final int HANZII_SILENCE_MS = 400;                // khoảng lặng >= 0.4s
    private static final int HANZII_SILENCE_SAMPLES = (SAMPLE_RATE * HANZII_SILENCE_MS) / 1000;
    private static final float HANZII_MIN_RMS = 0.003f;              // ngưỡng 1 khung có tiếng
    private static final float HANZII_MIN_VOICED_RATIO = 0.12f;      // tối thiểu 12% khung có tiếng

    private static final String VAD_ASSET = "silero_vad.onnx";
    private static final String SV_MODEL_ASSET = "sense-voice/model.int8.onnx";
    private static final String SV_TOKENS_ASSET = "sense-voice/tokens.txt";

    // Lọc thẻ đặc biệt nếu model còn sót (vd: <|zh|>, <|NEUTRAL|>, <|Speech|>)
    private static final Pattern META_TAG_PATTERN = Pattern.compile("<\\|[^|]+\\|>");

    // Lọc câu lặp & ảo giác bê từ HanziiTube
    private static final Pattern REPEAT_PATTERN = Pattern.compile("(.)\\1{4,}|(.{2,8}?)\\2{2,}");
    private static final Pattern HALLUCINATION_BLOCKLIST = Pattern.compile(
            "^谢谢大家[。！!.,，]*$"
                    + "|谢谢(大家)?(观看|收看)"
                    + "|感谢(您的|你的)?(观看|收看)"
                    + "|字幕(由|组|志愿)"
                    + "|请(不吝)?(点赞|订阅|关注)"
                    + "|订阅(我的|本)?频道"
                    + "|amara\\.org"
                    + "|thanks? for watching"
                    + "|thank you for watching"
                    + "|subtitles? by"
                    + "|cảm ơn (các bạn|bạn) (đã )?(xem|theo dõi)"
                    + "|đăng ký (kênh|theo dõi)",
            Pattern.CASE_INSENSITIVE
    );

    public enum VadPreset {
        FAST_MOVIE("Phim nhanh (≤8s)", 0.42f, 0.30f, 0.20f, 8.0f, false),
        NORMAL("Bình thường (≤12s)", 0.50f, 0.45f, 0.25f, 12.0f, false),
        HANZII_LONG("Hanzii (8–15s)", 0.45f, 0.40f, 0.25f, 15.0f, true);

        public final String label;
        public final float threshold;
        public final float minSilenceSec;
        public final float minSpeechSec;
        public final float maxSpeechSec;
        public final boolean useHanziiChunking;

        VadPreset(String label, float threshold, float minSilenceSec, float minSpeechSec, float maxSpeechSec, boolean useHanziiChunking) {
            this.label = label;
            this.threshold = threshold;
            this.minSilenceSec = minSilenceSec;
            this.minSpeechSec = minSpeechSec;
            this.maxSpeechSec = maxSpeechSec;
            this.useHanziiChunking = useHanziiChunking;
        }
    }

    public interface Listener {
        void onStateChanged(String message, boolean isError);
        void onSubtitle(SubtitleEntry entry);
        void onStatsChanged(int queueSize, int droppedCount, long lastProcessMs, long avgProcessMs);
    }

    private static final class SpeechTask {
        final float[] samples;
        final long endElapsedMs;

        SpeechTask(float[] samples, long endElapsedMs) {
            this.samples = samples;
            this.endElapsedMs = endElapsedMs;
        }
    }

    private final AssetManager assets;
    private final VadPreset vadPreset;
    private final Listener listener;
    private File tempClipsDir;
    private String sessionTag = "s0";
    private final ArrayBlockingQueue<SpeechTask> queue = new ArrayBlockingQueue<>(MAX_QUEUE_SIZE);
    private final AtomicInteger droppedCount = new AtomicInteger(0);

    private Vad vad;
    private OfflineRecognizer recognizer;
    private Thread workerThread;
    private volatile boolean running = false;
    private volatile boolean initialized = false;
    private volatile long sessionStartElapsedMs = 0L;

    // Bộ đệm gom câu kiểu HanziiTube (8–15s, cắt ở khoảng lặng >= 400ms)
    private float[] chunkBuffer = new float[HANZII_MAX_SAMPLES + SAMPLE_RATE];
    private int chunkLength = 0;
    private int trailingSilenceSamples = 0;

    private int sentenceCount = 0;
    private int processedCount = 0;
    private long timeOffsetMs = 0L;
    private long totalProcessMs = 0;
    private long lastProcessMs = 0;

    public SpeechPipeline(AssetManager assets, VadPreset vadPreset, Listener listener) {
        this.assets = assets;
        this.vadPreset = vadPreset != null ? vadPreset : VadPreset.HANZII_LONG;
        this.listener = listener;
    }

    public void setTempClipsDir(File dir, String sessionTag, int startingSentenceIndex) {
        this.tempClipsDir = dir;
        this.sessionTag = (sessionTag != null && !sessionTag.isEmpty()) ? sessionTag : String.valueOf(System.currentTimeMillis());
        this.sentenceCount = Math.max(0, startingSentenceIndex);
    }

    public void setTimeOffsetMs(long offsetMs) {
        this.timeOffsetMs = Math.max(0L, offsetMs);
    }

    public void setSessionStartElapsedMs(long elapsedMs) {
        this.sessionStartElapsedMs = elapsedMs;
    }

    public void init() throws Exception {
        if (initialized) return;

        listener.onStateChanged("Đang kiểm tra mô hình SenseVoice int8…", false);
        if (!vadPreset.useHanziiChunking) {
            requireAsset(VAD_ASSET, "Thiếu file silero_vad.onnx trong app. Hãy kiểm tra bước tải mô hình trên GitHub Actions.");
        }
        requireAsset(SV_MODEL_ASSET, "Thiếu file sense-voice/model.int8.onnx trong app.");
        requireAsset(SV_TOKENS_ASSET, "Thiếu file sense-voice/tokens.txt trong app.");

        if (!vadPreset.useHanziiChunking) {
            listener.onStateChanged("Đang nạp Silero VAD (" + vadPreset.label + ")…", false);
            SileroVadModelConfig silero = new SileroVadModelConfig();
            silero.setModel(VAD_ASSET);
            silero.setThreshold(vadPreset.threshold);
            silero.setMinSilenceDuration(vadPreset.minSilenceSec);
            silero.setMinSpeechDuration(vadPreset.minSpeechSec);
            silero.setWindowSize(VAD_WINDOW_SIZE);
            silero.setMaxSpeechDuration(vadPreset.maxSpeechSec);

            VadModelConfig vadConfig = new VadModelConfig();
            vadConfig.setSileroVadModelConfig(silero);
            vadConfig.setSampleRate(SAMPLE_RATE);
            vadConfig.setNumThreads(1);
            vadConfig.setProvider("cpu");
            vadConfig.setDebug(false);
            vad = new Vad(assets, vadConfig);
        } else {
            listener.onStateChanged("Đang bật cắt câu kiểu HanziiTube (8–15s)…", false);
        }

        listener.onStateChanged("Đang nạp SenseVoice int8…", false);
        OfflineSenseVoiceModelConfig sv = new OfflineSenseVoiceModelConfig();
        sv.setModel(SV_MODEL_ASSET);
        sv.setLanguage("zh");
        sv.setUseInverseTextNormalization(true);

        OfflineModelConfig modelConfig = new OfflineModelConfig();
        modelConfig.setSenseVoice(sv);
        modelConfig.setTokens(SV_TOKENS_ASSET);
        modelConfig.setNumThreads(4);
        modelConfig.setProvider("cpu");
        modelConfig.setDebug(false);

        FeatureConfig feat = new FeatureConfig();
        feat.setSampleRate(SAMPLE_RATE);
        feat.setFeatureDim(80);

        OfflineRecognizerConfig recConfig = new OfflineRecognizerConfig();
        recConfig.setFeatConfig(feat);
        recConfig.setModelConfig(modelConfig);
        recConfig.setDecodingMethod("greedy_search");

        recognizer = new OfflineRecognizer(assets, recConfig);

        running = true;
        initialized = true;
        workerThread = new Thread(this::runWorker, "AsrWorker-SV");
        workerThread.setPriority(Thread.NORM_PRIORITY);
        workerThread.start();
    }

    private void requireAsset(String path, String vietnameseError) {
        try {
            assets.open(path).close();
        } catch (Exception e) {
            throw new IllegalStateException(vietnameseError);
        }
    }

    public void feedPcmFrame(short[] pcm, int length) {
        if (!running || length <= 0) return;

        float[] floats = new float[length];
        for (int i = 0; i < length; i++) {
            floats[i] = pcm[i] / 32768.0f;
        }

        if (vadPreset.useHanziiChunking) {
            feedHanziiChunker(floats, length);
            return;
        }

        if (vad == null) return;
        try {
            vad.acceptWaveform(floats);
            drainVadSegments();
        } catch (Throwable t) {
            listener.onStateChanged("Lỗi cắt câu (VAD): " + safeMessage(t), true);
        }
    }

    private void feedHanziiChunker(float[] floats, int length) {
        if (chunkLength + length > chunkBuffer.length) {
            flushHanziiChunk();
        }
        int copyLen = Math.min(length, chunkBuffer.length - chunkLength);
        System.arraycopy(floats, 0, chunkBuffer, chunkLength, copyLen);
        chunkLength += copyLen;

        float rms = computeRms(floats, 0, length);
        if (rms < HANZII_MIN_RMS) {
            trailingSilenceSamples += length;
        } else {
            trailingSilenceSamples = 0;
        }

        boolean hitMax = chunkLength >= HANZII_MAX_SAMPLES;
        boolean hitNaturalSilence = chunkLength >= HANZII_MIN_SAMPLES && trailingSilenceSamples >= HANZII_SILENCE_SAMPLES;
        if (hitMax || hitNaturalSilence) {
            flushHanziiChunk();
        }
    }

    private void flushHanziiChunk() {
        if (chunkLength < SAMPLE_RATE / 2) { // bỏ đoạn quá ngắn < 0.5s
            chunkLength = 0;
            trailingSilenceSamples = 0;
            return;
        }
        float[] seg = Arrays.copyOf(chunkBuffer, chunkLength);
        chunkLength = 0;
        trailingSilenceSamples = 0;

        if (!hasEnoughVoice(seg)) {
            return;
        }
        long relMs = sessionStartElapsedMs > 0
                ? Math.max(0L, SystemClock.elapsedRealtime() - sessionStartElapsedMs)
                : 0L;
        enqueue(seg, relMs);
    }

    public void flush() {
        if (!initialized) return;
        if (vadPreset.useHanziiChunking) {
            flushHanziiChunk();
            return;
        }
        if (vad == null) return;
        try {
            vad.flush();
            drainVadSegments();
        } catch (Throwable t) {
            listener.onStateChanged("Lỗi xả bộ đệm VAD: " + safeMessage(t), true);
        }
    }

    private void drainVadSegments() {
        while (vad != null && !vad.empty()) {
            SpeechSegment seg = vad.front();
            vad.pop();
            if (seg == null) continue;
            float[] samples = seg.getSamples();
            if (samples == null || samples.length < SAMPLE_RATE / 5) continue; // bỏ đoạn < 0.2s
            if (!hasEnoughVoice(samples)) continue; // lọc im lặng / nhiễu rất nhỏ

            long relMs = sessionStartElapsedMs > 0
                    ? Math.max(0L, SystemClock.elapsedRealtime() - sessionStartElapsedMs)
                    : 0L;
            enqueue(samples, relMs);
        }
    }

    private static float computeRms(float[] samples, int offset, int length) {
        if (length <= 0) return 0f;
        double sum = 0.0;
        int end = offset + length;
        for (int i = offset; i < end; i++) {
            double v = samples[i];
            sum += v * v;
        }
        return (float) Math.sqrt(sum / length);
    }

    private static boolean hasEnoughVoice(float[] samples) {
        if (samples == null || samples.length == 0) return false;
        int frameSize = VAD_WINDOW_SIZE;
        int totalFrames = 0;
        int voicedFrames = 0;
        for (int offset = 0; offset < samples.length; offset += frameSize) {
            int len = Math.min(frameSize, samples.length - offset);
            if (len < frameSize / 4) break;
            totalFrames++;
            if (computeRms(samples, offset, len) >= HANZII_MIN_RMS) {
                voicedFrames++;
            }
        }
        if (totalFrames == 0) return false;
        return (voicedFrames / (float) totalFrames) >= HANZII_MIN_VOICED_RATIO;
    }

    static boolean isHallucinatedText(String text) {
        if (text == null) return true;
        String clean = text.replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) return true;
        if (REPEAT_PATTERN.matcher(clean).find()) return true;
        return HALLUCINATION_BLOCKLIST.matcher(clean).find();
    }

    private void enqueue(float[] samples, long endElapsedMs) {
        SpeechTask task = new SpeechTask(samples, endElapsedMs);
        while (!queue.offer(task)) {
            SpeechTask dropped = queue.poll();
            if (dropped != null) {
                droppedCount.incrementAndGet();
            }
        }
        notifyStats();
    }

    private void runWorker() {
        while (running || !queue.isEmpty()) {
            SpeechTask task;
            try {
                task = queue.poll(250, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                break;
            }
            if (task == null) continue;

            OfflineStream stream = null;
            try {
                long t0 = SystemClock.elapsedRealtime();
                stream = recognizer.createStream();
                stream.acceptWaveform(task.samples, SAMPLE_RATE);
                recognizer.decode(stream);
                OfflineRecognizerResult result = recognizer.getResult(stream);
                long elapsedMs = SystemClock.elapsedRealtime() - t0;

                String text = result != null && result.getText() != null ? result.getText() : "";
                text = META_TAG_PATTERN.matcher(text).replaceAll("").trim();

                lastProcessMs = elapsedMs;
                totalProcessMs += elapsedMs;
                processedCount++;

                if (!text.isEmpty() && !isHallucinatedText(text)) {
                    sentenceCount++;
                    float durationSec = task.samples.length / (float) SAMPLE_RATE;
                    long durationMs = (long) (durationSec * 1000f);
                    long startMs = Math.max(0L, task.endElapsedMs - durationMs);
                    String pinyin = TranslationHelper.toPinyin(text);
                    SubtitleEntry entry = new SubtitleEntry(
                            sentenceCount,
                            text,
                            pinyin,
                            timeOffsetMs + startMs,
                            timeOffsetMs + task.endElapsedMs,
                            formatElapsed(timeOffsetMs + startMs),
                            durationSec,
                            elapsedMs
                    );
                    if (tempClipsDir != null) {
                        File wavFile = new File(tempClipsDir, String.format(Locale.US, "tmp_%s_%04d.wav", sessionTag, sentenceCount));
                        if (WavUtil.saveFloatPcmToWav(task.samples, SAMPLE_RATE, wavFile)) {
                            entry.audioPath = wavFile.getAbsolutePath();
                        }
                    }
                    listener.onSubtitle(entry);
                }
                notifyStats();
            } catch (Throwable t) {
                listener.onStateChanged("Lỗi nhận dạng một đoạn: " + safeMessage(t), true);
            } finally {
                if (stream != null) {
                    try {
                        stream.release();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private void notifyStats() {
        long avg = processedCount > 0 ? totalProcessMs / processedCount : 0;
        listener.onStatsChanged(queue.size(), droppedCount.get(), lastProcessMs, avg);
    }

    public void release() {
        // Đợi luồng worker xử lý nốt toàn bộ câu còn lại trong hàng đợi (từ flush()) trước khi giải phóng recognizer
        running = false;
        if (workerThread != null) {
            try {
                workerThread.join(15000);
            } catch (InterruptedException ignored) {
            }
            workerThread = null;
        }
        queue.clear();
        chunkLength = 0;
        trailingSilenceSamples = 0;
        if (vad != null) {
            try {
                vad.release();
            } catch (Throwable ignored) {
            }
            vad = null;
        }
        if (recognizer != null) {
            try {
                recognizer.release();
            } catch (Throwable ignored) {
            }
            recognizer = null;
        }
        initialized = false;
    }

    public static String formatElapsed(long elapsedMs) {
        long totalSec = Math.max(0L, elapsedMs / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) {
            return String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.getDefault(), "%02d:%02d", m, s);
    }

    public static String safeMessage(Throwable t) {
        if (t == null) return "Lỗi không xác định";
        String msg = t.getMessage();
        return (msg == null || msg.trim().isEmpty()) ? t.getClass().getSimpleName() : msg;
    }
}
