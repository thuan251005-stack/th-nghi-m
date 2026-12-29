package vn.thu.am;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Giao diện Chặng 2 (tối ưu chia đôi màn hình dọc/ngang & xoay máy trên Xiaomi Poco Pad):
 * - Dùng Whisper Base int8 (mặc định cắt câu kiểu HanziiTube 8-15s + lọc ảo giác)
 * - Hiển thị Chữ Hán + Pinyin có dấu + Dịch Trung->Việt offline (ML Kit)
 * - Nút "✨ Gemini" trên từng câu để dịch lại bằng Gemini API (key tự nhập trong Cài đặt)
 * - Nút "Xuất" để trích file phụ đề .srt hoặc .txt
 */
public class MainActivity extends Activity {
    private static final int REQ_RECORD_AUDIO = 1;
    private static final int REQ_POST_NOTIF = 2;
    private static final int REQ_PROJECTION = 3;
    private static final int REQ_EXPORT_DOC = 4;

    private static final String PREFS_NAME = "chang2_prefs";
    private static final String PREF_VAD_PRESET = "vad_preset";
    private static final String PREF_GEMINI_KEY = "gemini_api_key";
    private static final String PREF_GEMINI_MODEL = "gemini_model";
    private static final String PREF_SHOW_PINYIN = "show_pinyin";
    private static final String PREF_SHOW_TRANS = "show_translation";

    // Bảng màu thống nhất với bản Chặng 1
    private static final int COLOR_BG = Color.parseColor("#F6F7F4");
    private static final int COLOR_CARD = Color.parseColor("#FFFFFF");
    private static final int COLOR_CARD_BORDER = Color.parseColor("#E3E6E0");
    private static final int COLOR_PRIMARY = Color.parseColor("#B92D1D");
    private static final int COLOR_CHIP_ACTIVE = Color.parseColor("#1E2E2B");
    private static final int COLOR_CHIP_INACTIVE = Color.parseColor("#EDF0EB");
    private static final int COLOR_TEXT_MAIN = Color.parseColor("#111827");
    private static final int COLOR_TEXT_SUB = Color.parseColor("#5B6460");
    private static final int COLOR_PINYIN = Color.parseColor("#0F766E");
    private static final int COLOR_TRANS = Color.parseColor("#374151");
    private static final int COLOR_ERROR = Color.parseColor("#B91C1C");
    private static final int COLOR_GEMINI_BG = Color.parseColor("#EEF2FF");
    private static final int COLOR_GEMINI_TEXT = Color.parseColor("#3730A3");

    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private SpeechPipeline.VadPreset selectedVad = SpeechPipeline.VadPreset.HANZII_LONG;
    private boolean showPinyin = true;
    private boolean showTranslation = true;
    private String pendingExportContent = "";

    private TextView statusView;
    private TextView translateStatusView;
    private TextView statsView;
    private Button btnStart;
    private Button btnStop;
    private Button btnExport;
    private Button btnClear;
    private Button btnVadFast;
    private Button btnVadNormal;
    private Button btnVadHanzii;
    private ScrollView scrollView;
    private LinearLayout listContainer;
    private TextView emptyHintView;

    private int lastRenderedVersion = -1;
    private boolean lastRunningState = false;
    private boolean userScrolledUp = false;

    private final Runnable refreshTask = new Runnable() {
        @Override
        public void run() {
            updateUi();
            handler.postDelayed(this, 350);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashHandler.install(this);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        loadPrefs();

        buildUi();
        restoreDraft();
        showLastCrashIfAny();
        requestNotifIfNeeded();
        updateUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refreshTask);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refreshTask);
        super.onPause();
    }

    private void restoreDraft() {
        if (CaptureService.isRunning || CaptureService.finishing) return;
        synchronized (CaptureService.entries) {
            if (!CaptureService.entries.isEmpty()) return;
            CaptureService.entries.addAll(LessonStore.loadDraft(this));
            if (CaptureService.entries.isEmpty()) return;
        }
        CaptureService.dataVersion++;
        CaptureService.status = "Đã khôi phục bản nháp chưa lưu.";
    }

    private boolean stillFinishing() {
        if (!CaptureService.finishing) return false;
        Toast.makeText(this, "Đang xử lý nốt các câu cuối, chờ vài giây rồi thử lại.", Toast.LENGTH_SHORT).show();
        return true;
    }

    private void loadPrefs() {
        String vadName = prefs.getString(PREF_VAD_PRESET, SpeechPipeline.VadPreset.HANZII_LONG.name());
        try {
            selectedVad = SpeechPipeline.VadPreset.valueOf(vadName);
        } catch (IllegalArgumentException e) {
            selectedVad = SpeechPipeline.VadPreset.HANZII_LONG;
        }
        showPinyin = prefs.getBoolean(PREF_SHOW_PINYIN, true);
        showTranslation = prefs.getBoolean(PREF_SHOW_TRANS, true);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);
        int pad = dp(12);
        root.setPadding(pad, dp(10), pad, dp(8));

        // 1. Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(8));

        TextView badge = new TextView(this);
        badge.setText("汉");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundBg(COLOR_PRIMARY, 8, 0));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        badgeLp.rightMargin = dp(10);
        header.addView(badge, badgeLp);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("Phụ đề tiếng Trung");
        title.setTextColor(COLOR_TEXT_MAIN);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleBox.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Chặng 3–4 · SenseVoice · Pinyin · Luyện tập");
        subtitle.setTextColor(COLOR_TEXT_SUB);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        titleBox.addView(subtitle);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnSaveLesson = makeCompactButton("Lưu bài", COLOR_CHIP_ACTIVE, Color.WHITE);
        btnSaveLesson.setOnClickListener(v -> showSaveLessonDialog());
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        saveLp.rightMargin = dp(4);
        header.addView(btnSaveLesson, saveLp);

        Button btnLessons = makeCompactButton("Bài học", COLOR_CHIP_INACTIVE, COLOR_TEXT_MAIN);
        btnLessons.setOnClickListener(v -> startActivity(new Intent(this, LessonListActivity.class)));
        LinearLayout.LayoutParams lesLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        lesLp.rightMargin = dp(4);
        header.addView(btnLessons, lesLp);

        Button btnSettings = makeCompactButton("Cài đặt", COLOR_CHIP_INACTIVE, COLOR_TEXT_MAIN);
        btnSettings.setOnClickListener(v -> showSettingsDialog());
        header.addView(btnSettings, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));

        root.addView(header);

        // 2. Hàng chọn chế độ cắt câu (VAD)
        LinearLayout vadRow = new LinearLayout(this);
        vadRow.setOrientation(LinearLayout.HORIZONTAL);
        vadRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams vadRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vadRowLp.bottomMargin = dp(8);

        TextView vadLabel = new TextView(this);
        vadLabel.setText("Cắt câu:");
        vadLabel.setTextColor(COLOR_TEXT_SUB);
        vadLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(dp(58), LinearLayout.LayoutParams.WRAP_CONTENT);
        vadRow.addView(vadLabel, lblLp);

        btnVadFast = makeCompactButton("Nhanh ≤8s", COLOR_CHIP_ACTIVE, Color.WHITE);
        btnVadNormal = makeCompactButton("Vừa ≤12s", COLOR_CHIP_INACTIVE, COLOR_TEXT_MAIN);
        btnVadHanzii = makeCompactButton("Hanzii 8–15s", COLOR_CHIP_INACTIVE, COLOR_TEXT_MAIN);
        btnVadFast.setOnClickListener(v -> selectVad(SpeechPipeline.VadPreset.FAST_MOVIE));
        btnVadNormal.setOnClickListener(v -> selectVad(SpeechPipeline.VadPreset.NORMAL));
        btnVadHanzii.setOnClickListener(v -> selectVad(SpeechPipeline.VadPreset.HANZII_LONG));

        LinearLayout.LayoutParams chipLp1 = new LinearLayout.LayoutParams(0, dp(34), 1f);
        chipLp1.rightMargin = dp(4);
        LinearLayout.LayoutParams chipLp2 = new LinearLayout.LayoutParams(0, dp(34), 1f);
        chipLp2.rightMargin = dp(4);
        LinearLayout.LayoutParams chipLp3 = new LinearLayout.LayoutParams(0, dp(34), 1.15f);
        vadRow.addView(btnVadFast, chipLp1);
        vadRow.addView(btnVadNormal, chipLp2);
        vadRow.addView(btnVadHanzii, chipLp3);
        root.addView(vadRow, vadRowLp);

        // 3. Hàng nút điều khiển: Bắt đầu / Dừng / Xuất / Xóa
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnRowLp.bottomMargin = dp(8);

        btnStart = makeCompactButton("Bắt đầu", COLOR_PRIMARY, Color.WHITE);
        btnStop = makeCompactButton("Dừng", COLOR_CHIP_INACTIVE, COLOR_TEXT_MAIN);
        btnExport = makeCompactButton("Xuất", COLOR_CHIP_INACTIVE, COLOR_TEXT_MAIN);
        btnClear = makeCompactButton("Xóa", COLOR_CHIP_INACTIVE, COLOR_TEXT_MAIN);

        btnStart.setOnClickListener(v -> startFlow());
        btnStop.setOnClickListener(v -> stopService(new Intent(this, CaptureService.class)));
        btnExport.setOnClickListener(v -> showExportDialog());
        btnClear.setOnClickListener(v -> {
            if (stillFinishing()) return;
            new AlertDialog.Builder(this)
                    .setTitle("Xóa toàn bộ câu?")
                    .setMessage("Các câu và audio chưa lưu thành bài học sẽ mất.")
                    .setPositiveButton("Xóa", (d, w) -> {
                        CaptureService.clearEntries();
                        if (!CaptureService.isRunning) LessonStore.clearTempClips(this);
                        LessonStore.clearDraft(this);
                        updateUi();
                    })
                    .setNegativeButton("Hủy", null)
                    .show();
        });

        LinearLayout.LayoutParams pStart = new LinearLayout.LayoutParams(0, dp(40), 1.4f);
        pStart.rightMargin = dp(6);
        LinearLayout.LayoutParams pStop = new LinearLayout.LayoutParams(0, dp(40), 1.0f);
        pStop.rightMargin = dp(6);
        LinearLayout.LayoutParams pExport = new LinearLayout.LayoutParams(0, dp(40), 0.9f);
        pExport.rightMargin = dp(6);
        LinearLayout.LayoutParams pClear = new LinearLayout.LayoutParams(0, dp(40), 0.8f);

        btnRow.addView(btnStart, pStart);
        btnRow.addView(btnStop, pStop);
        btnRow.addView(btnExport, pExport);
        btnRow.addView(btnClear, pClear);
        root.addView(btnRow, btnRowLp);

        // 4. Hộp trạng thái chính
        statusView = new TextView(this);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusView.setTextColor(COLOR_TEXT_MAIN);
        statusView.setPadding(dp(10), dp(7), dp(10), dp(7));
        statusView.setBackground(roundBg(COLOR_CARD, 8, COLOR_CARD_BORDER));
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.bottomMargin = dp(4);
        root.addView(statusView, statusLp);

        // 5. Dòng trạng thái ML Kit + thông số
        statsView = new TextView(this);
        statsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statsView.setTextColor(COLOR_TEXT_SUB);
        statsView.setPadding(dp(2), 0, dp(2), dp(2));
        root.addView(statsView);

        translateStatusView = new TextView(this);
        translateStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        translateStatusView.setTextColor(COLOR_PINYIN);
        translateStatusView.setPadding(dp(2), 0, dp(2), dp(6));
        root.addView(translateStatusView);

        // 6. Danh sách phụ đề
        scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.getViewTreeObserver().addOnScrollChangedListener(() -> {
            View child = scrollView.getChildAt(0);
            if (child == null) return;
            int diff = child.getBottom() - (scrollView.getHeight() + scrollView.getScrollY());
            userScrolledUp = diff > dp(60);
        });

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(0, 0, 0, dp(16));

        emptyHintView = new TextView(this);
        emptyHintView.setText("Chưa có câu phụ đề nào.\nBấm \"Bắt đầu\" cùng lúc với video trên Cốc Cốc để mốc giờ 00:00 đồng bộ.\n\nBạn có thể bấm \"Cài đặt\" để nhập Gemini API key khi muốn dịch lại câu khó.");
        emptyHintView.setTextColor(COLOR_TEXT_SUB);
        emptyHintView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        emptyHintView.setGravity(Gravity.CENTER);
        emptyHintView.setPadding(dp(20), dp(40), dp(20), dp(40));
        listContainer.addView(emptyHintView);

        scrollView.addView(listContainer);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        refreshVadButtons();
    }

    private void selectVad(SpeechPipeline.VadPreset preset) {
        if (CaptureService.isRunning) return;
        selectedVad = preset;
        prefs.edit().putString(PREF_VAD_PRESET, preset.name()).apply();
        refreshVadButtons();
    }

    private void refreshVadButtons() {
        boolean running = CaptureService.isRunning;
        boolean fast = selectedVad == SpeechPipeline.VadPreset.FAST_MOVIE;
        boolean normal = selectedVad == SpeechPipeline.VadPreset.NORMAL;
        boolean hanzii = selectedVad == SpeechPipeline.VadPreset.HANZII_LONG;

        btnVadFast.setBackground(roundBg(fast ? COLOR_CHIP_ACTIVE : COLOR_CHIP_INACTIVE, 8, 0));
        btnVadFast.setTextColor(fast ? Color.WHITE : COLOR_TEXT_MAIN);
        btnVadNormal.setBackground(roundBg(normal ? COLOR_CHIP_ACTIVE : COLOR_CHIP_INACTIVE, 8, 0));
        btnVadNormal.setTextColor(normal ? Color.WHITE : COLOR_TEXT_MAIN);
        btnVadHanzii.setBackground(roundBg(hanzii ? COLOR_CHIP_ACTIVE : COLOR_CHIP_INACTIVE, 8, 0));
        btnVadHanzii.setTextColor(hanzii ? Color.WHITE : COLOR_TEXT_MAIN);

        btnVadFast.setEnabled(!running);
        btnVadNormal.setEnabled(!running);
        btnVadHanzii.setEnabled(!running);
        btnVadFast.setAlpha(running ? 0.55f : 1f);
        btnVadNormal.setAlpha(running ? 0.55f : 1f);
        btnVadHanzii.setAlpha(running ? 0.55f : 1f);
    }

    private void updateUi() {
        boolean running = CaptureService.isRunning;
        statusView.setText(CaptureService.status);
        statusView.setTextColor(CaptureService.isError ? COLOR_ERROR : COLOR_TEXT_MAIN);

        translateStatusView.setText(CaptureService.translateStatus);
        translateStatusView.setTextColor(CaptureService.translateError ? COLOR_ERROR : COLOR_PINYIN);

        long elapsedMs = (running && CaptureService.sessionStartElapsedMs > 0L)
                ? Math.max(0L, SystemClock.elapsedRealtime() - CaptureService.sessionStartElapsedMs)
                : 0L;
        int count = CaptureService.entries.size();
        String stats = String.format(Locale.getDefault(),
                "Giờ: %s  ·  Câu: %d  ·  Mức: %d  ·  Chờ: %d  ·  Bỏ: %d  ·  TB: %d ms",
                SpeechPipeline.formatElapsed(elapsedMs),
                count,
                CaptureService.lastPeak,
                CaptureService.queueSize,
                CaptureService.droppedCount,
                CaptureService.avgProcessMs);
        statsView.setText(stats);

        if (running != lastRunningState) {
            lastRunningState = running;
            btnStart.setEnabled(!running);
            btnStart.setAlpha(running ? 0.5f : 1f);
            btnStop.setEnabled(running);
            btnStop.setAlpha(running ? 1f : 0.55f);
            btnStop.setBackground(roundBg(running ? COLOR_CHIP_ACTIVE : COLOR_CHIP_INACTIVE, 8, 0));
            btnStop.setTextColor(running ? Color.WHITE : COLOR_TEXT_MAIN);
            refreshVadButtons();
        }

        int ver = CaptureService.dataVersion;
        if (ver != lastRenderedVersion) {
            lastRenderedVersion = ver;
            renderSubtitleList();
        }
    }

    private void renderSubtitleList() {
        List<SubtitleEntry> snapshot;
        synchronized (CaptureService.entries) {
            snapshot = new ArrayList<>(CaptureService.entries);
        }

        listContainer.removeAllViews();
        if (snapshot.isEmpty()) {
            listContainer.addView(emptyHintView);
            return;
        }

        for (SubtitleEntry e : snapshot) {
            listContainer.addView(createEntryCard(e));
        }

        if (!userScrolledUp) {
            scrollView.post(() -> scrollView.fullScroll(View.FOCUS_DOWN));
        }
    }

    private View createEntryCard(SubtitleEntry e) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(COLOR_CARD, 10, COLOR_CARD_BORDER));
        card.setPadding(dp(11), dp(8), dp(11), dp(9));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.bottomMargin = dp(7);
        card.setLayoutParams(cardLp);

        // Dòng metadata + nút Dịch lại bằng Gemini
        LinearLayout metaRow = new LinearLayout(this);
        metaRow.setOrientation(LinearLayout.HORIZONTAL);
        metaRow.setGravity(Gravity.CENTER_VERTICAL);

        String metaText = String.format(Locale.getDefault(),
                "#%d  ·  %s  ·  dài %.1fs  ·  %d ms",
                e.index, e.elapsedLabel, e.durationSec, e.processMs);
        TextView meta = new TextView(this);
        meta.setText(metaText);
        meta.setTextColor(COLOR_PINYIN);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        metaRow.addView(meta, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnGemini = new TextView(this);
        if (e.geminiBusy) {
            btnGemini.setText("Đang dịch…");
            btnGemini.setEnabled(false);
        } else if ("Gemini".equals(e.translationSource)) {
            btnGemini.setText("Gemini ✓");
        } else {
            btnGemini.setText("✨ Gemini");
        }
        btnGemini.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        btnGemini.setTextColor(COLOR_GEMINI_TEXT);
        btnGemini.setBackground(roundBg(COLOR_GEMINI_BG, 6, 0));
        btnGemini.setPadding(dp(8), dp(3), dp(8), dp(3));
        btnGemini.setOnClickListener(v -> triggerGeminiTranslate(e));
        metaRow.addView(btnGemini);
        card.addView(metaRow);

        // Chữ Hán
        TextView hanziView = new TextView(this);
        hanziView.setText(e.text);
        hanziView.setTextColor(COLOR_TEXT_MAIN);
        hanziView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        hanziView.setTextIsSelectable(true);
        hanziView.setPadding(0, dp(3), 0, dp(2));
        card.addView(hanziView);

        // Pinyin
        if (showPinyin && e.pinyin != null && !e.pinyin.isEmpty()) {
            TextView pinyinView = new TextView(this);
            pinyinView.setText(e.pinyin);
            pinyinView.setTextColor(COLOR_PINYIN);
            pinyinView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            pinyinView.setTextIsSelectable(true);
            pinyinView.setPadding(0, 0, 0, dp(2));
            card.addView(pinyinView);
        }

        // Bản dịch Việt
        if (showTranslation) {
            TextView transView = new TextView(this);
            if (e.translation == null || e.translation.isEmpty()) {
                transView.setText("Đang dịch…");
                transView.setTextColor(COLOR_TEXT_SUB);
            } else if ("Lỗi".equals(e.translationSource)) {
                transView.setText(e.translation);
                transView.setTextColor(COLOR_ERROR);
            } else {
                String tag = (e.translationSource != null && !e.translationSource.isEmpty())
                        ? "[" + e.translationSource + "] "
                        : "";
                transView.setText(tag + e.translation);
                transView.setTextColor(COLOR_TRANS);
            }
            transView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            transView.setTextIsSelectable(true);
            card.addView(transView);
        }

        return card;
    }

    private void triggerGeminiTranslate(SubtitleEntry e) {
        String apiKey = prefs.getString(PREF_GEMINI_KEY, "").trim();
        if (apiKey.isEmpty()) {
            Toast.makeText(this, "Hãy nhập Gemini API key trong Cài đặt trước.", Toast.LENGTH_SHORT).show();
            showSettingsDialog();
            return;
        }
        String model = prefs.getString(PREF_GEMINI_MODEL, TranslationHelper.DEFAULT_GEMINI_MODEL).trim();

        e.geminiBusy = true;
        CaptureService.dataVersion++;
        updateUi();

        TranslationHelper.translateWithGemini(apiKey, model, e.text, new TranslationHelper.TranslateCallback() {
            @Override
            public void onSuccess(String translatedText, String sourceTag) {
                e.geminiBusy = false;
                e.translation = translatedText;
                e.translationSource = sourceTag;
                CaptureService.dataVersion++;
                LessonStore.saveDraftAsync(MainActivity.this);
                handler.post(() -> updateUi());
            }

            @Override
            public void onError(String vietnameseError) {
                e.geminiBusy = false;
                CaptureService.dataVersion++;
                handler.post(() -> {
                    Toast.makeText(MainActivity.this, vietnameseError, Toast.LENGTH_LONG).show();
                    updateUi();
                });
            }
        });
    }

    private void showSettingsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(6));

        TextView keyLbl = new TextView(this);
        keyLbl.setText("Gemini API key (chỉ lưu trên máy này):");
        keyLbl.setTextColor(COLOR_TEXT_MAIN);
        keyLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(keyLbl);

        EditText keyInput = new EditText(this);
        keyInput.setHint("AIza...");
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setText(prefs.getString(PREF_GEMINI_KEY, ""));
        box.addView(keyInput);

        TextView modelLbl = new TextView(this);
        modelLbl.setText("Tên mô hình Gemini:");
        modelLbl.setTextColor(COLOR_TEXT_MAIN);
        modelLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        modelLbl.setPadding(0, dp(10), 0, 0);
        box.addView(modelLbl);

        EditText modelInput = new EditText(this);
        modelInput.setHint(TranslationHelper.DEFAULT_GEMINI_MODEL);
        modelInput.setText(prefs.getString(PREF_GEMINI_MODEL, TranslationHelper.DEFAULT_GEMINI_MODEL));
        box.addView(modelInput);

        CheckBox cbPinyin = new CheckBox(this);
        cbPinyin.setText("Hiện Pinyin có dấu");
        cbPinyin.setChecked(showPinyin);
        cbPinyin.setPadding(0, dp(10), 0, 0);
        box.addView(cbPinyin);

        CheckBox cbTrans = new CheckBox(this);
        cbTrans.setText("Hiện bản dịch tiếng Việt");
        cbTrans.setChecked(showTranslation);
        box.addView(cbTrans);

        new AlertDialog.Builder(this)
                .setTitle("Cài đặt")
                .setView(box)
                .setPositiveButton("Lưu", (d, w) -> {
                    String modelVal = modelInput.getText().toString().trim();
                    if (modelVal.isEmpty()) modelVal = TranslationHelper.DEFAULT_GEMINI_MODEL;
                    showPinyin = cbPinyin.isChecked();
                    showTranslation = cbTrans.isChecked();
                    prefs.edit()
                            .putString(PREF_GEMINI_KEY, keyInput.getText().toString().trim())
                            .putString(PREF_GEMINI_MODEL, modelVal)
                            .putBoolean(PREF_SHOW_PINYIN, showPinyin)
                            .putBoolean(PREF_SHOW_TRANS, showTranslation)
                            .apply();
                    lastRenderedVersion = -1;
                    updateUi();
                    Toast.makeText(this, "Đã lưu cài đặt", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void showExportDialog() {
        List<SubtitleEntry> snapshot;
        synchronized (CaptureService.entries) {
            snapshot = new ArrayList<>(CaptureService.entries);
        }
        if (snapshot.isEmpty()) {
            Toast.makeText(this, "Chưa có phụ đề để xuất.", Toast.LENGTH_SHORT).show();
            return;
        }

        String[] items = new String[]{
                "Xuất file .srt (có mốc giờ chuẩn SubRip)",
                "Xuất file .txt (văn bản dễ đọc)"
        };
        new AlertDialog.Builder(this)
                .setTitle("Trích xuất phụ đề (" + snapshot.size() + " câu)")
                .setItems(items, (d, which) -> {
                    String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
                    if (which == 0) {
                        pendingExportContent = SubtitleExporter.buildSrt(snapshot, showPinyin, showTranslation);
                        launchCreateDocument("phude-" + stamp + ".srt", "application/x-subrip");
                    } else {
                        pendingExportContent = SubtitleExporter.buildTxt(snapshot, showPinyin, showTranslation);
                        launchCreateDocument("phude-" + stamp + ".txt", "text/plain");
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void launchCreateDocument(String fileName, String mimeType) {
        try {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType(mimeType);
            intent.putExtra(Intent.EXTRA_TITLE, fileName);
            startActivityForResult(intent, REQ_EXPORT_DOC);
        } catch (Throwable t) {
            Toast.makeText(this, "Không mở được trình lưu file: " + SpeechPipeline.safeMessage(t), Toast.LENGTH_LONG).show();
        }
    }

    private void startFlow() {
        if (stillFinishing()) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
            return;
        }
        requestProjection();
    }

    private void requestNotifIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_POST_NOTIF);
        }
    }

    private void requestProjection() {
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_RECORD_AUDIO && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            requestProjection();
        } else if (req == REQ_RECORD_AUDIO) {
            Toast.makeText(this, "Cần cấp quyền âm thanh để thu tiếng từ Cốc Cốc.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int code, Intent data) {
        super.onActivityResult(req, code, data);
        if (req == REQ_PROJECTION) {
            if (code == RESULT_OK && data != null) {
                Intent svc = new Intent(this, CaptureService.class);
                svc.putExtra("code", code);
                svc.putExtra("data", data);
                svc.putExtra(CaptureService.EXTRA_VAD_PRESET, selectedVad.name());
                startForegroundService(svc);
            } else {
                Toast.makeText(this, "Bạn đã hủy cấp quyền thu âm màn hình.", Toast.LENGTH_SHORT).show();
            }
        } else if (req == REQ_EXPORT_DOC && code == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os != null) {
                    os.write(pendingExportContent.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    Toast.makeText(this, "Đã xuất file phụ đề thành công!", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Lỗi: Không mở được file đích để ghi.", Toast.LENGTH_LONG).show();
                }
            } catch (Throwable t) {
                Toast.makeText(this, "Lỗi khi lưu file: " + SpeechPipeline.safeMessage(t), Toast.LENGTH_LONG).show();
            } finally {
                pendingExportContent = "";
            }
        }
    }

    private Button makeCompactButton(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundBg(bgColor, 8, 0));
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setStateListAnimator(null);
        return b;
    }

    private GradientDrawable roundBg(int fillColor, int radiusDp, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
        }
        return gd;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void showSaveLessonDialog() {
        if (stillFinishing()) return;
        List<SubtitleEntry> snapshot;
        synchronized (CaptureService.entries) {
            snapshot = new ArrayList<>(CaptureService.entries);
        }
        if (snapshot.isEmpty()) {
            Toast.makeText(this, "Chưa có câu nào để lưu.", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText input = new EditText(this);
        input.setHint("Ví dụ: HSK 3 - Bài 5");
        new AlertDialog.Builder(this)
                .setTitle("Lưu thành bài học (" + snapshot.size() + " câu)")
                .setMessage("Sẽ lưu chữ Hán, Pinyin, bản dịch và file âm thanh của từng câu.")
                .setView(input)
                .setPositiveButton("Lưu", (d, w) -> {
                    try {
                        LessonStore.Lesson saved = LessonStore.saveNewLesson(
                                this, input.getText().toString(), snapshot);
                        LessonStore.clearDraft(this);
                        Toast.makeText(this, "Đã lưu: " + saved.title, Toast.LENGTH_SHORT).show();
                        Intent i = new Intent(this, LessonDetailActivity.class);
                        i.putExtra(LessonDetailActivity.EXTRA_LESSON_ID, saved.id);
                        startActivity(i);
                    } catch (Exception e) {
                        Toast.makeText(this, "Lỗi lưu bài: " + SpeechPipeline.safeMessage(e), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void showLastCrashIfAny() {
        String trace = CrashHandler.consumeLastCrash(this);
        if (trace == null || trace.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("Phát hiện lỗi ở lần chạy trước")
                .setMessage(trace)
                .setPositiveButton("Sao chép", (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", trace));
                        Toast.makeText(this, "Đã sao chép log lỗi.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }
}
