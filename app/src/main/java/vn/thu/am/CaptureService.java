package vn.thu.am;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Foreground Service giữ nguyên cơ chế thu âm đã chạy ổn định trên máy thật:
 * MediaProjection + AudioPlaybackCapture, 16 kHz mono PCM16.
 * Chặng 2: SenseVoice int8 (HSK / Chặng 3-4) + Pinyin + dịch Edge/ML Kit.
 */
public class CaptureService extends Service {
    public static final String EXTRA_VAD_PRESET = "vad_preset";

    private static final int MAX_ENTRIES = 5000;
    private static final String CHANNEL_ID = "thu";

    public static final List<SubtitleEntry> entries = Collections.synchronizedList(new ArrayList<>());
    public static volatile String status = "Chưa thu. Bấm \"Bắt đầu\" cùng lúc với video để đồng bộ giờ.";
    public static volatile String translateStatus = "Dịch chính: Edge · Dự phòng offline: ML Kit";
    public static volatile boolean translateError = false;
    public static volatile boolean isError = false;
    public static volatile boolean isRunning = false;
    public static volatile boolean finishing = false;
    public static volatile int dataVersion = 0;

    public static volatile int lastPeak = 0;
    public static volatile int queueSize = 0;
    public static volatile int droppedCount = 0;
    public static volatile long lastProcessMs = 0;
    public static volatile long avgProcessMs = 0;
    public static volatile long sessionStartElapsedMs = 0L;
    public static volatile String activeVadLabel = SpeechPipeline.VadPreset.FAST_MOVIE.label;

    private volatile boolean running;
    private MediaProjection projection;
    private SpeechPipeline pipeline;
    private TranslationHelper translationHelper;
    private Thread captureThread;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    private Notification note(String text) {
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Phụ đề tiếng Trung")
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .build();
    }

    public static void clearEntries() {
        synchronized (entries) {
            entries.clear();
        }
        queueSize = 0;
        droppedCount = 0;
        lastProcessMs = 0;
        avgProcessMs = 0;
        dataVersion++;
    }

    private void setStatus(String message, boolean error) {
        status = message;
        isError = error;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        CrashHandler.install(this);
        if (running) return START_NOT_STICKY;

        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "Thu âm và nhận dạng", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, note("Đang khởi tạo SenseVoice…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        if (intent == null) {
            setStatus("Lỗi: Không nhận được dữ liệu quyền thu âm màn hình.", true);
            stopSelf();
            return START_NOT_STICKY;
        }

        SpeechPipeline.VadPreset vadPreset = parseVad(intent.getStringExtra(EXTRA_VAD_PRESET));
        activeVadLabel = vadPreset.label;

        if (translationHelper == null) {
            translationHelper = new TranslationHelper();
        }
        translationHelper.initOfflineTranslator((msg, err) -> {
            translateStatus = msg;
            translateError = err;
            dataVersion++;
        });

        try {
            int resultCode = intent.getIntExtra("code", 0);
            Intent resultData = intent.getParcelableExtra("data");
            if (resultData == null) {
                setStatus("Lỗi: Thiếu dữ liệu cấp quyền thu âm (MediaProjection).", true);
                stopSelf();
                return START_NOT_STICKY;
            }

            projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(resultCode, resultData);
            if (projection == null) {
                setStatus("Lỗi: Không tạo được MediaProjection. Hãy thử bấm Bắt đầu lại.", true);
                stopSelf();
                return START_NOT_STICKY;
            }

            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    setStatus("Hệ thống đã dừng chia sẻ âm thanh màn hình.", false);
                    stopSelf();
                }
            }, new Handler(Looper.getMainLooper()));

            AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();

            int minBufBytes = AudioRecord.getMinBufferSize(
                    SpeechPipeline.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
            );
            if (minBufBytes <= 0) {
                setStatus("Lỗi: Thiết bị không hỗ trợ định dạng thu âm 16 kHz mono PCM16.", true);
                stopSelf();
                return START_NOT_STICKY;
            }
            int bufferBytes = Math.max(minBufBytes, SpeechPipeline.SAMPLE_RATE * 2);

            AudioRecord record = new AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(SpeechPipeline.SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build())
                    .setBufferSizeInBytes(bufferBytes)
                    .build();

            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                record.release();
                setStatus("Lỗi: Không khởi tạo được AudioRecord. Hãy đóng app khác đang thu âm rồi thử lại.", true);
                stopSelf();
                return START_NOT_STICKY;
            }

            running = true;
            isRunning = true;
            queueSize = 0;
            droppedCount = 0;
            lastProcessMs = 0;
            avgProcessMs = 0;
            sessionStartElapsedMs = 0L;

            captureThread = new Thread(() -> runCaptureAndAsr(record, nm, vadPreset), "CaptureAndVadThread");
            captureThread.start();
        } catch (Throwable t) {
            setStatus("Lỗi khởi động thu âm: " + SpeechPipeline.safeMessage(t), true);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private SpeechPipeline.VadPreset parseVad(String name) {
        if (name != null) {
            try {
                return SpeechPipeline.VadPreset.valueOf(name);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return SpeechPipeline.VadPreset.FAST_MOVIE;
    }

    private void runCaptureAndAsr(AudioRecord record, NotificationManager nm, SpeechPipeline.VadPreset vadPreset) {
        try {
            pipeline = new SpeechPipeline(getAssets(), vadPreset, new SpeechPipeline.Listener() {
                @Override
                public void onStateChanged(String message, boolean error) {
                    setStatus(message, error);
                    if (running) {
                        nm.notify(1, note(message));
                    }
                }

                @Override
                public void onSubtitle(SubtitleEntry entry) {
                    boolean droppedOldest = false;
                    synchronized (entries) {
                        entries.add(entry);
                        while (entries.size() > MAX_ENTRIES) {
                            entries.remove(0);
                            droppedOldest = true;
                        }
                    }
                    if (droppedOldest) {
                        setStatus("Đã đạt giới hạn " + MAX_ENTRIES + " câu — các câu đầu đã bị đẩy ra. Hãy bấm Lưu bài để giữ toàn bộ.", true);
                    }
                    saveDraftAsync();
                    dataVersion++;
                    if (running) {
                        nm.notify(1, note("#" + entry.index + " (" + entry.processMs + " ms): " + entry.text));
                    }

                    // Dịch Edge (ưu tiên) / ML Kit offline (dự phòng) bất đồng bộ
                    if (translationHelper != null) {
                        translationHelper.translateAuto(entry.text, new TranslationHelper.TranslateCallback() {
                            @Override
                            public void onSuccess(String translatedText, String sourceTag) {
                                if (!"Gemini".equals(entry.translationSource)) {
                                    entry.translation = translatedText;
                                    entry.translationSource = sourceTag;
                                    dataVersion++;
                                    saveDraftAsync();
                                }
                            }

                            @Override
                            public void onError(String vietnameseError) {
                                if (!"Gemini".equals(entry.translationSource) && entry.translation.isEmpty()) {
                                    entry.translation = vietnameseError;
                                    entry.translationSource = "Lỗi";
                                    dataVersion++;
                                }
                            }
                        });
                    }
                }

                @Override
                public void onStatsChanged(int q, int dropped, long lastMs, long avgMs) {
                    queueSize = q;
                    droppedCount = dropped;
                    lastProcessMs = lastMs;
                    avgProcessMs = avgMs;
                }
            });

            int startIdx;
            long offsetMs = 0L;
            synchronized (entries) {
                if (entries.isEmpty()) {
                    LessonStore.clearTempClips(this);
                    startIdx = 0;
                } else {
                    SubtitleEntry last = entries.get(entries.size() - 1);
                    startIdx = last.index;
                    offsetMs = last.endMs;
                }
            }
            String sessionTag = String.valueOf(System.currentTimeMillis());
            pipeline.setTempClipsDir(LessonStore.getTempClipsDir(this), sessionTag, startIdx);
            pipeline.setTimeOffsetMs(offsetMs);
            pipeline.init();
            if (!running) {
                return;
            }

            long startMs = SystemClock.elapsedRealtime();
            sessionStartElapsedMs = startMs;
            pipeline.setSessionStartElapsedMs(startMs);

            record.startRecording();
            setStatus("Đang nghe · SenseVoice int8 · " + vadPreset.label, false);
            nm.notify(1, note("Đang nghe…"));

            short[] frame = new short[SpeechPipeline.VAD_WINDOW_SIZE];
            long lastNotifyMs = 0;
            int peakInWindow = 0;

            while (running) {
                int n = record.read(frame, 0, frame.length);
                if (n <= 0) {
                    if (running) {
                        setStatus("Lỗi đọc âm thanh (mã " + n + "). Đã dừng thu.", true);
                    }
                    break;
                }

                for (int i = 0; i < n; i++) {
                    int a = Math.abs(frame[i]);
                    if (a > peakInWindow) peakInWindow = a;
                }

                pipeline.feedPcmFrame(frame, n);

                long now = System.currentTimeMillis();
                if (now - lastNotifyMs >= 500) {
                    lastPeak = peakInWindow;
                    peakInWindow = 0;
                    lastNotifyMs = now;
                }
            }

            if (pipeline != null) {
                pipeline.flush();
                pipeline.release();
                pipeline = null;
            }
            saveDraftAsync();
        } catch (Throwable t) {
            setStatus("Lỗi: " + SpeechPipeline.safeMessage(t), true);
            nm.notify(1, note("Lỗi: " + SpeechPipeline.safeMessage(t)));
        } finally {
            try {
                if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop();
                }
            } catch (Throwable ignored) {
            }
            try {
                record.release();
            } catch (Throwable ignored) {
            }
            if (pipeline != null) {
                pipeline.release();
                pipeline = null;
            }
            running = false;
            isRunning = false;
            sessionStartElapsedMs = 0L;
            if (!isError) {
                setStatus("Đã dừng. Tổng số câu: " + entries.size(), false);
            }
            stopSelf();
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        isRunning = false;
        if (projection != null) {
            try {
                projection.stop();
            } catch (Throwable ignored) {
            }
            projection = null;
        }
        // Chờ xử lý nốt ở luồng nền để không làm đơ giao diện
        final Thread worker = captureThread;
        final TranslationHelper helper = translationHelper;
        captureThread = null;
        finishing = true;
        new Thread(() -> {
            try {
                if (worker != null) worker.join(60000);
            } catch (InterruptedException ignored) {
            }
            if (helper != null) helper.close();
            finishing = false;
            dataVersion++;
        }, "CaptureFinishThread").start();
        super.onDestroy();
    }

    private void saveDraftAsync() {
        LessonStore.saveDraftAsync(this);
    }
}
