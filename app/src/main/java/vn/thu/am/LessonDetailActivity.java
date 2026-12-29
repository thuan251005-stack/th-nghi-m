package vn.thu.am;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Chặng 3: Xem chi tiết bài học đã lưu.
 * - Bấm từng câu để nghe lại file WAV cắt riêng
 * - Sửa chữ Hán (tự tạo lại Pinyin) và sửa bản dịch tiếng Việt
 * - Xuất .srt / .txt
 * - Mở sang màn hình Luyện tập (Chặng 4)
 */
public class LessonDetailActivity extends Activity {
    public static final String EXTRA_LESSON_ID = "lesson_id";
    private static final int REQ_EXPORT = 201;

    private static final int COLOR_BG = Color.parseColor("#F6F7F4");
    private static final int COLOR_CARD = Color.parseColor("#FFFFFF");
    private static final int COLOR_BORDER = Color.parseColor("#E3E6E0");
    private static final int COLOR_PRIMARY = Color.parseColor("#B92D1D");
    private static final int COLOR_DARK = Color.parseColor("#1E2E2B");
    private static final int COLOR_CHIP = Color.parseColor("#EDF0EB");
    private static final int COLOR_TEXT = Color.parseColor("#111827");
    private static final int COLOR_SUB = Color.parseColor("#5B6460");
    private static final int COLOR_PINYIN = Color.parseColor("#0F766E");

    private LessonStore.Lesson lesson;
    private LinearLayout listContainer;
    private String query = "";
    private TextView titleView;
    private MediaPlayer player;
    private String pendingExport = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashHandler.install(this);
        if (CaptureService.isRunning) {
            stopService(new Intent(this, CaptureService.class));
            Toast.makeText(this, "Đã tạm dừng thu âm để nghe lại bài học.", Toast.LENGTH_SHORT).show();
        }

        String lessonId = getIntent().getStringExtra(EXTRA_LESSON_ID);
        lesson = lessonId != null ? LessonStore.loadLesson(this, lessonId) : null;
        if (lesson == null) {
            Toast.makeText(this, "Không mở được bài học này.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button backBtn = makeBtn("← Danh sách", COLOR_CHIP, COLOR_TEXT);
        backBtn.setOnClickListener(v -> finish());
        header.addView(backBtn, new LinearLayout.LayoutParams(dp(100), dp(34)));

        titleView = new TextView(this);
        titleView.setText(lesson.title);
        titleView.setTextColor(COLOR_TEXT);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setSingleLine(true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = dp(8);
        header.addView(titleView, tLp);
        root.addView(header);

        // Action bar
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(8);
        aLp.bottomMargin = dp(8);

        Button practiceBtn = makeBtn("Luyện tập (Chặng 4)", COLOR_PRIMARY, Color.WHITE);
        practiceBtn.setOnClickListener(v -> {
            stopAudio();
            Intent i = new Intent(this, PracticeActivity.class);
            i.putExtra(PracticeActivity.EXTRA_LESSON_ID, lesson.id);
            startActivity(i);
        });

        Button exportBtn = makeBtn("Xuất SRT/TXT", COLOR_DARK, Color.WHITE);
        exportBtn.setOnClickListener(v -> showExportDialog());

        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(36), 1.4f);
        pLp.rightMargin = dp(6);
        actions.addView(practiceBtn, pLp);
        actions.addView(exportBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));
        root.addView(actions, aLp);

        android.widget.EditText search = new android.widget.EditText(this);
        search.setHint("Tìm chữ Hán, Pinyin hoặc bản dịch…");
        search.setSingleLine(true);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            public void onTextChanged(CharSequence c, int a, int b, int d) { }
            public void afterTextChanged(android.text.Editable t) {
                query = t.toString().trim().toLowerCase();
                renderEntries();
            }
        });
        root.addView(search);

        ScrollView scroll = new ScrollView(this);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        renderEntries();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (lesson == null) return;
        LessonStore.Lesson fresh = LessonStore.loadLesson(this, lesson.id);
        if (fresh != null) {
            lesson = fresh;
            renderEntries();
        }
    }

    private void renderEntries() {
        listContainer.removeAllViews();
        for (SubtitleEntry e : lesson.entries) {
            if (!(e.text + " " + e.pinyin + " " + e.translation).toLowerCase().contains(query)) continue;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundBg(COLOR_CARD, 10, COLOR_BORDER));
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);

            // Top row: #index · time · buttons
            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            TextView meta = new TextView(this);
            meta.setText("#" + e.index + " · " + e.elapsedLabel);
            meta.setTextColor(COLOR_SUB);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            top.addView(meta, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            File audioFile = LessonStore.getAudioFileForEntry(this, lesson.id, e);
            boolean hasAudio = audioFile != null && audioFile.exists();
            Button playBtn = makeBtn(hasAudio ? "▶ Nghe lại" : "Không có audio",
                    hasAudio ? COLOR_CHIP : Color.parseColor("#F3F4F6"),
                    hasAudio ? COLOR_DARK : COLOR_SUB);
            playBtn.setEnabled(hasAudio);
            playBtn.setOnClickListener(v -> playAudio(audioFile));
            LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(dp(92), dp(28));
            pbLp.rightMargin = dp(4);
            top.addView(playBtn, pbLp);

            Button editBtn = makeBtn("Sửa chữ", COLOR_CHIP, COLOR_TEXT);
            editBtn.setOnClickListener(v -> showEditDialog(e));
            top.addView(editBtn, new LinearLayout.LayoutParams(dp(64), dp(28)));
            card.addView(top);

            TextView hanzi = new TextView(this);
            hanzi.setText(e.text);
            hanzi.setTextColor(COLOR_TEXT);
            hanzi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            hanzi.setTypeface(null, Typeface.BOLD);
            hanzi.setPadding(0, dp(6), 0, dp(2));
            hanzi.setTextIsSelectable(true);
            card.addView(hanzi);

            if (!e.pinyin.isEmpty()) {
                TextView py = new TextView(this);
                py.setText(e.pinyin);
                py.setTextColor(COLOR_PINYIN);
                py.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                py.setPadding(0, 0, 0, dp(3));
                card.addView(py);
            }

            if (!e.translation.isEmpty()) {
                TextView vi = new TextView(this);
                String tag = e.translationSource.isEmpty() ? "" : "[" + e.translationSource + "] ";
                vi.setText(tag + e.translation);
                vi.setTextColor(Color.parseColor("#374151"));
                vi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                card.addView(vi);
            }

            listContainer.addView(card, lp);
        }
    }

    private void showEditDialog(SubtitleEntry entry) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(4));

        TextView lblH = new TextView(this);
        lblH.setText("Chữ Hán (sẽ tự cập nhật Pinyin):");
        lblH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        box.addView(lblH);

        EditText edtHanzi = new EditText(this);
        edtHanzi.setText(entry.text);
        box.addView(edtHanzi);

        TextView lblV = new TextView(this);
        lblV.setText("Nghĩa tiếng Việt:");
        lblV.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        lblV.setPadding(0, dp(8), 0, 0);
        box.addView(lblV);

        EditText edtVi = new EditText(this);
        edtVi.setText(entry.translation);
        box.addView(edtVi);

        new AlertDialog.Builder(this)
                .setTitle("Sửa câu #" + entry.index)
                .setView(box)
                .setPositiveButton("Lưu", (d, w) -> {
                    entry.text = edtHanzi.getText().toString().trim();
                    entry.pinyin = TranslationHelper.toPinyin(entry.text);
                    entry.translation = edtVi.getText().toString().trim();
                    entry.translationSource = "Sửa tay";
                    try {
                        LessonStore.saveLessonJson(this, lesson);
                        renderEntries();
                    } catch (Exception ex) {
                        Toast.makeText(this, "Lỗi lưu: " + SpeechPipeline.safeMessage(ex), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void showExportDialog() {
        String[] opts = {"Xuất phụ đề (.srt)", "Xuất văn bản (.txt)"};
        new AlertDialog.Builder(this)
                .setTitle("Xuất bài học")
                .setItems(opts, (d, which) -> {
                    boolean srt = (which == 0);
                    pendingExport = srt
                            ? SubtitleExporter.buildSrt(lesson.entries, true, true)
                            : SubtitleExporter.buildTxt(lesson.entries, true, true);
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType(srt ? "application/x-subrip" : "text/plain");
                    i.putExtra(Intent.EXTRA_TITLE, lesson.title.replaceAll("[\\\\/:*?\"<>|]", "_") + (srt ? ".srt" : ".txt"));
                    startActivityForResult(i, REQ_EXPORT);
                })
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_EXPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                if (os != null) {
                    os.write(pendingExport.getBytes(StandardCharsets.UTF_8));
                    Toast.makeText(this, "Đã xuất file thành công.", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "Lỗi xuất file: " + SpeechPipeline.safeMessage(e), Toast.LENGTH_LONG).show();
            }
        }
    }

    private void playAudio(File file) {
        if (CaptureService.isRunning) {
            stopService(new Intent(this, CaptureService.class));
        }
        stopAudio();
        try {
            player = new MediaPlayer();
            player.setDataSource(file.getAbsolutePath());
            player.setOnCompletionListener(mp -> stopAudio());
            player.prepare();
            player.start();
        } catch (Exception e) {
            Toast.makeText(this, "Không phát được âm thanh: " + SpeechPipeline.safeMessage(e), Toast.LENGTH_SHORT).show();
            stopAudio();
        }
    }

    private void stopAudio() {
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
            }
            try {
                player.release();
            } catch (Throwable ignored) {
            }
            player = null;
        }
    }

    @Override
    protected void onDestroy() {
        stopAudio();
        super.onDestroy();
    }

    private Button makeBtn(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        b.setTextColor(fg);
        b.setBackground(roundBg(bg, 7, 0));
        b.setPadding(dp(6), 0, dp(6), 0);
        return b;
    }

    private GradientDrawable roundBg(int color, int radiusDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) d.setStroke(dp(1), strokeColor);
        return d;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
