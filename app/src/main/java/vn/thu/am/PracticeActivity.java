package vn.thu.am;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.Manifest;
import android.content.pm.PackageManager;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.media.PlaybackParams;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Chặng 4: Chế độ luyện tập kiểu HanziiTube (tự tạm dừng thu âm khi mở màn hình này):
 * 1. Shadowing (nghe - nhại lại, tốc độ 1.0x / 0.75x, bật/tắt Hán/Pinyin/Việt)
 * 2. Chính tả (nghe câu -> gõ chữ Hán -> chấm % khớp từng ký tự)
 * 3. Điền từ (tự ẩn 1 cụm chữ trong câu -> chọn/gõ đáp án)
 * 4. Quiz (trắc nghiệm Hán -> nghĩa Việt từ chính bài học)
 * 5. Sổ ghi chú (lưu ghi chú theo bài học + nút thêm nhanh câu đang học)
 * 6. Trợ lý AI Gemini (giải thích ngữ pháp, từ mới HSK, ví dụ tương tự)
 */
public class PracticeActivity extends Activity {
    public static final String EXTRA_LESSON_ID = "lesson_id";

    private static final int COLOR_BG = Color.parseColor("#F6F7F4");
    private static final int COLOR_CARD = Color.parseColor("#FFFFFF");
    private static final int COLOR_BORDER = Color.parseColor("#E3E6E0");
    private static final int COLOR_PRIMARY = Color.parseColor("#B92D1D");
    private static final int COLOR_DARK = Color.parseColor("#1E2E2B");
    private static final int COLOR_CHIP = Color.parseColor("#EDF0EB");
    private static final int COLOR_TEXT = Color.parseColor("#111827");
    private static final int COLOR_SUB = Color.parseColor("#5B6460");
    private static final int COLOR_PINYIN = Color.parseColor("#0F766E");
    private static final int COLOR_OK = Color.parseColor("#15803D");
    private static final int COLOR_ERR = Color.parseColor("#B91C1C");

    private enum Mode {
        SHADOWING("Shadowing"),
        DICTATION("Chính tả"),
        FILL_BLANK("Điền từ"),
        QUIZ("Quiz"),
        NOTES("Ghi chú"),
        AI("Trợ lý AI");

        final String label;
        Mode(String label) { this.label = label; }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private LessonStore.Lesson lesson;
    private Mode currentMode = Mode.SHADOWING;
    private int currentIdx = 0;

    private boolean showHanzi = true;
    private boolean showPinyin = true;
    private boolean showVi = true;
    private float speed = 1.0f;
    private int quizScore = 0;
    private int quizTotal = 0;

    private static final int REQ_SHADOW_MIC = 301;
    private MediaPlayer player;
    private MediaRecorder recorder;
    private boolean isRecording = false;
    private File lastRecFile;
    private LinearLayout modeBar;
    private LinearLayout contentContainer;
    private TextView progressView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashHandler.install(this);

        // Tự tạm dừng thu âm khi vào chế độ luyện tập (theo chi-thi-gemini.md)
        if (CaptureService.isRunning) {
            stopService(new Intent(this, CaptureService.class));
            Toast.makeText(this, "Đã tạm dừng thu âm để luyện tập.", Toast.LENGTH_SHORT).show();
        }

        String lessonId = getIntent().getStringExtra(EXTRA_LESSON_ID);
        lesson = lessonId != null ? LessonStore.loadLesson(this, lessonId) : null;
        if (lesson == null || lesson.entries.isEmpty()) {
            Toast.makeText(this, "Bài học trống hoặc không tồn tại.", Toast.LENGTH_SHORT).show();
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
        Button backBtn = makeBtn("← Quay lại", COLOR_CHIP, COLOR_TEXT);
        backBtn.setOnClickListener(v -> finish());
        header.addView(backBtn, new LinearLayout.LayoutParams(dp(90), dp(34)));

        TextView title = new TextView(this);
        title.setText(lesson.title);
        title.setTextColor(COLOR_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(null, Typeface.BOLD);
        title.setSingleLine(true);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = dp(8);
        header.addView(title, tLp);

        progressView = new TextView(this);
        progressView.setTextColor(COLOR_SUB);
        progressView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        header.addView(progressView);
        root.addView(header);

        // Mode tabs (scrollable horizontally)
        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        modeBar.setPadding(0, dp(8), 0, dp(8));
        tabScroll.addView(modeBar);
        root.addView(tabScroll);

        // Content
        ScrollView bodyScroll = new ScrollView(this);
        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        bodyScroll.addView(contentContainer);
        root.addView(bodyScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Prev / Play / Next bar
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(0, dp(8), 0, 0);

        Button prevBtn = makeBtn("← Câu trước", COLOR_CHIP, COLOR_TEXT);
        prevBtn.setOnClickListener(v -> move(-1));
        Button playBtn = makeBtn("▶ Nghe câu", COLOR_DARK, Color.WHITE);
        playBtn.setOnClickListener(v -> playCurrent());
        Button nextBtn = makeBtn("Câu sau →", COLOR_PRIMARY, Color.WHITE);
        nextBtn.setOnClickListener(v -> move(1));

        addWeighted(nav, prevBtn, 1f, 6);
        addWeighted(nav, playBtn, 1.1f, 6);
        addWeighted(nav, nextBtn, 1f, 0);
        root.addView(nav);

        setContentView(root);
        renderModeBar();
        renderContent();
    }

    private void move(int delta) {
        stopRecording();
        stopAudio();
        int next = currentIdx + delta;
        if (next < 0) next = 0;
        if (next >= lesson.entries.size()) next = lesson.entries.size() - 1;
        currentIdx = next;
        lastRecFile = null;
        renderContent();
    }

    private void renderModeBar() {
        modeBar.removeAllViews();
        for (Mode m : Mode.values()) {
            boolean active = (m == currentMode);
            Button b = makeBtn(m.label, active ? COLOR_DARK : COLOR_CHIP, active ? Color.WHITE : COLOR_TEXT);
            b.setOnClickListener(v -> {
                stopRecording();
                stopAudio();
                currentMode = m;
                renderModeBar();
                renderContent();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
            lp.rightMargin = dp(6);
            b.setPadding(dp(12), 0, dp(12), 0);
            modeBar.addView(b, lp);
        }
    }

    private void renderContent() {
        SubtitleEntry e = lesson.entries.get(currentIdx);
        progressView.setText("Câu " + (currentIdx + 1) + "/" + lesson.entries.size());
        contentContainer.removeAllViews();

        switch (currentMode) {
            case SHADOWING:
                renderShadowing(e);
                break;
            case DICTATION:
                renderDictation(e);
                break;
            case FILL_BLANK:
                renderFillBlank(e);
                break;
            case QUIZ:
                renderQuiz(e);
                break;
            case NOTES:
                renderNotes(e);
                break;
            case AI:
                renderAiAssistant(e);
                break;
        }
    }

    private void renderShadowing(SubtitleEntry e) {
        LinearLayout card = makeCard();
        // Toggles row
        LinearLayout toggles = new LinearLayout(this);
        toggles.setOrientation(LinearLayout.HORIZONTAL);
        Button tH = makeBtn(showHanzi ? "Ẩn Hán" : "Hiện Hán", COLOR_CHIP, COLOR_TEXT);
        tH.setOnClickListener(v -> { showHanzi = !showHanzi; renderContent(); });
        Button tP = makeBtn(showPinyin ? "Ẩn Pinyin" : "Hiện Pinyin", COLOR_CHIP, COLOR_TEXT);
        tP.setOnClickListener(v -> { showPinyin = !showPinyin; renderContent(); });
        Button tV = makeBtn(showVi ? "Ẩn Việt" : "Hiện Việt", COLOR_CHIP, COLOR_TEXT);
        tV.setOnClickListener(v -> { showVi = !showVi; renderContent(); });
        Button tS = makeBtn(speed == 1.0f ? "1.0x" : "0.75x", COLOR_DARK, Color.WHITE);
        tS.setOnClickListener(v -> { speed = (speed == 1.0f) ? 0.75f : 1.0f; renderContent(); });

        addWeighted(toggles, tH, 1f, 4);
        addWeighted(toggles, tP, 1.1f, 4);
        addWeighted(toggles, tV, 1f, 4);
        addWeighted(toggles, tS, 0.8f, 0);
        card.addView(toggles);

        if (showHanzi) {
            TextView hz = new TextView(this);
            hz.setText(e.text);
            hz.setTextColor(COLOR_TEXT);
            hz.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            hz.setTypeface(null, Typeface.BOLD);
            hz.setPadding(0, dp(16), 0, dp(6));
            hz.setTextIsSelectable(true);
            card.addView(hz);
        }
        if (showPinyin && !e.pinyin.isEmpty()) {
            TextView py = new TextView(this);
            py.setText(e.pinyin);
            py.setTextColor(COLOR_PINYIN);
            py.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            py.setPadding(0, dp(4), 0, dp(6));
            card.addView(py);
        }
        if (showVi && !e.translation.isEmpty()) {
            TextView vi = new TextView(this);
            vi.setText(e.translation);
            vi.setTextColor(COLOR_SUB);
            vi.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            vi.setPadding(0, dp(4), 0, dp(8));
            card.addView(vi);
        }

        // Ghi âm giọng người học và nghe lại để so sánh (chỉ thị Chặng 4)
        LinearLayout recRow = new LinearLayout(this);
        recRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams recLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        recLp.topMargin = dp(8);
        recLp.bottomMargin = dp(8);

        Button recBtn = makeBtn(isRecording ? "■ Dừng ghi" : "● Ghi âm giọng",
                isRecording ? COLOR_ERR : COLOR_PRIMARY, Color.WHITE);
        recBtn.setOnClickListener(v -> {
            if (isRecording) {
                stopRecording();
                renderContent();
            } else {
                startRecording();
            }
        });

        boolean hasRec = lastRecFile != null && lastRecFile.exists() && lastRecFile.length() > 100;
        Button playRecBtn = makeBtn("▶ Nghe giọng bạn",
                hasRec ? COLOR_DARK : COLOR_CHIP,
                hasRec ? Color.WHITE : COLOR_SUB);
        playRecBtn.setEnabled(hasRec && !isRecording);
        playRecBtn.setOnClickListener(v -> playFile(lastRecFile, 1.0f));

        addWeighted(recRow, recBtn, 1f, 6);
        addWeighted(recRow, playRecBtn, 1f, 0);
        card.addView(recRow, recLp);
        TextView[] score = new TextView[1];
        action(card, "Chấm phát âm (Gemini)", () -> scorePronunciation(e, score[0]));
        score[0] = line(card, "");
        action(card, loop ? "🔁 Lặp câu: Bật" : "🔁 Lặp câu: Tắt", () -> {
            loop = !loop;
            stopAudio();
            renderContent();
        });

        Button noteBtn = makeBtn("+ Lưu câu này vào Ghi chú", COLOR_CHIP, COLOR_DARK);
        noteBtn.setOnClickListener(v -> appendNoteFromEntry(e));
        card.addView(noteBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)));

        contentContainer.addView(card);
    }

    private void renderDictation(SubtitleEntry e) {
        LinearLayout card = makeCard();
        TextView hint = new TextView(this);
        hint.setText("Nghe câu (bấm \"Nghe câu\" bên dưới) rồi gõ lại chữ Hán bạn nghe được:");
        hint.setTextColor(COLOR_SUB);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        card.addView(hint);

        EditText input = new EditText(this);
        input.setHint("Gõ chữ Hán…");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        card.addView(input);
        addTiles(card, e, input);

        TextView resultView = new TextView(this);
        resultView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        resultView.setPadding(0, dp(8), 0, dp(8));

        Button checkBtn = makeBtn("Kiểm tra", COLOR_PRIMARY, Color.WHITE);
        checkBtn.setOnClickListener(v -> {
            String target = normalizeForCompare(e.text);
            String typed = normalizeForCompare(input.getText().toString());
            if (target.isEmpty()) return;
            int matches = countCharMatches(target, typed);
            int pct = Math.round((matches * 100f) / Math.max(target.length(), typed.length()));
            StringBuilder sb = new StringBuilder();
            sb.append("Độ chính xác: ").append(pct).append("%\n");
            sb.append("Đáp án: ").append(e.text).append("\n");
            if (!e.pinyin.isEmpty()) sb.append("Pinyin: ").append(e.pinyin).append("\n");
            if (!e.translation.isEmpty()) sb.append("Nghĩa: ").append(e.translation);
            resultView.setText(sb.toString());
            resultView.setTextColor(pct >= 80 ? COLOR_OK : COLOR_ERR);
        });
        card.addView(checkBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)));
        card.addView(resultView);

        contentContainer.addView(card);
    }

    /** Nhiều ô trống (khoảng 4 chữ một ô, tối đa 8), tự gõ, có gợi ý. */
    private void renderFillBlank(SubtitleEntry e) {
        LinearLayout card = makeCard();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[\\u4e00-\\u9fff]{1,2}").matcher(e.text);
        List<int[]> spots = new ArrayList<>();
        while (m.find()) spots.add(new int[]{m.start(), m.end()});
        if (spots.isEmpty()) {
            line(card, "Câu này không có chữ Hán để điền.");
            contentContainer.addView(card);
            return;
        }
        int want = Math.min(Math.min(8, (e.text.length() + 3) / 4), spots.size());
        Collections.shuffle(spots, new Random(e.text.hashCode()));
        List<int[]> chosen = new ArrayList<>(spots.subList(0, want));
        Collections.sort(chosen, (x, y) -> x[0] - y[0]);
        StringBuilder masked = new StringBuilder(e.text);
        for (int i = chosen.size() - 1; i >= 0; i--) {
            masked.replace(chosen.get(i)[0], chosen.get(i)[1], " (" + (i + 1) + ")____ ");
        }
        line(card, masked.toString());
        List<EditText> inputs = new ArrayList<>();
        List<String> answers = new ArrayList<>();
        for (int i = 0; i < chosen.size(); i++) {
            answers.add(e.text.substring(chosen.get(i)[0], chosen.get(i)[1]));
            EditText in = new EditText(this);
            in.setHint("Ô " + (i + 1));
            card.addView(in);
            inputs.add(in);
        }
        TextView[] result = new TextView[1];
        action(card, "✓ Kiểm tra", () -> {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < answers.size(); i++) {
                boolean ok = inputs.get(i).getText().toString().trim().equals(answers.get(i));
                sb.append("Ô ").append(i + 1).append(ok ? ": ✓  " : ": ✗  ");
            }
            result[0].setText(sb + "\nCâu đầy đủ: " + e.text);
        });
        action(card, "💡 Gợi ý 1 chữ", () -> {
            for (int i = 0; i < answers.size(); i++) {
                if (!inputs.get(i).getText().toString().trim().equals(answers.get(i))) {
                    inputs.get(i).setText(answers.get(i).substring(0, 1));
                    break;
                }
            }
        });
        action(card, "Pinyin", () -> result[0].setText(e.pinyin));
        action(card, "Bản dịch", () -> result[0].setText(e.translation));
        result[0] = line(card, "");
        contentContainer.addView(card);
    }

    private void renderQuiz(SubtitleEntry e) {
        LinearLayout card = makeCard();
        TextView scoreTv = new TextView(this);
        scoreTv.setText("Điểm: " + quizScore + "/" + quizTotal);
        scoreTv.setTextColor(COLOR_SUB);
        scoreTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        card.addView(scoreTv);

        TextView q = new TextView(this);
        q.setText(e.text);
        q.setTextColor(COLOR_TEXT);
        q.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        q.setTypeface(null, Typeface.BOLD);
        q.setPadding(0, dp(10), 0, dp(4));
        card.addView(q);

        if (!e.pinyin.isEmpty()) {
            TextView py = new TextView(this);
            py.setText(e.pinyin);
            py.setTextColor(COLOR_PINYIN);
            py.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            py.setPadding(0, 0, 0, dp(10));
            card.addView(py);
        }

        String correct = e.translation.isEmpty() ? "(chưa có bản dịch)" : e.translation;
        List<String> options = new ArrayList<>();
        options.add(correct);
        for (SubtitleEntry other : lesson.entries) {
            if (options.size() >= 4) break;
            if (!other.translation.isEmpty() && !options.contains(other.translation)) {
                options.add(other.translation);
            }
        }
        Collections.shuffle(options, random);

        TextView feedback = new TextView(this);
        feedback.setPadding(0, dp(8), 0, 0);
        feedback.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);

        final boolean[] answered = {false};
        for (String opt : options) {
            Button ob = makeBtn(opt, COLOR_CHIP, COLOR_TEXT);
            ob.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            ob.setPadding(dp(12), dp(6), dp(12), dp(6));
            ob.setOnClickListener(v -> {
                if (answered[0]) return;
                answered[0] = true;
                quizTotal++;
                if (opt.equals(correct)) {
                    quizScore++;
                    feedback.setText("✓ Đúng rồi!");
                    feedback.setTextColor(COLOR_OK);
                } else {
                    feedback.setText("✗ Sai rồi. Đáp án đúng: " + correct);
                    feedback.setTextColor(COLOR_ERR);
                }
                scoreTv.setText("Điểm: " + quizScore + "/" + quizTotal);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            card.addView(ob, lp);
        }
        card.addView(feedback);
        contentContainer.addView(card);
    }

    private void renderNotes(SubtitleEntry e) {
        LinearLayout card = makeCard();
        TextView lbl = new TextView(this);
        lbl.setText("Sổ ghi chú cho bài \"" + lesson.title + "\":");
        lbl.setTextColor(COLOR_TEXT);
        lbl.setTypeface(null, Typeface.BOLD);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        card.addView(lbl);

        EditText noteEdt = new EditText(this);
        noteEdt.setText(lesson.notes != null ? lesson.notes : "");
        noteEdt.setHint("Ghi từ mới, cấu trúc ngữ pháp…");
        noteEdt.setMinLines(8);
        noteEdt.setGravity(Gravity.TOP | Gravity.START);
        noteEdt.setBackground(roundBg(Color.parseColor("#FAFAF8"), 8, COLOR_BORDER));
        noteEdt.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nLp.topMargin = dp(8);
        nLp.bottomMargin = dp(8);
        card.addView(noteEdt, nLp);

        Button addCur = makeBtn("+ Chèn câu hiện tại (#" + e.index + ")", COLOR_CHIP, COLOR_DARK);
        addCur.setOnClickListener(v -> {
            String cur = noteEdt.getText().toString();
            String add = e.text + " (" + e.pinyin + "): " + e.translation;
            noteEdt.setText(cur.isEmpty() ? add : cur + "\n" + add);
        });
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        acLp.bottomMargin = dp(6);
        card.addView(addCur, acLp);

        Button saveBtn = makeBtn("Lưu ghi chú", COLOR_PRIMARY, Color.WHITE);
        saveBtn.setOnClickListener(v -> {
            lesson.notes = noteEdt.getText().toString();
            try {
                LessonStore.saveLessonJson(this, lesson);
                Toast.makeText(this, "Đã lưu ghi chú.", Toast.LENGTH_SHORT).show();
            } catch (Exception ex) {
                Toast.makeText(this, "Lỗi lưu: " + SpeechPipeline.safeMessage(ex), Toast.LENGTH_LONG).show();
            }
        });
        card.addView(saveBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)));
        contentContainer.addView(card);
    }

    private LinearLayout aiBox;
    private final org.json.JSONArray chat = new org.json.JSONArray();
    private boolean loop = false;

    private TextView line(LinearLayout box, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(COLOR_TEXT);
        t.setTextIsSelectable(true);
        t.setPadding(0, dp(6), 0, dp(6));
        box.addView(t);
        return t;
    }

    private void action(LinearLayout box, String label, Runnable run) {
        Button b = makeBtn(label, COLOR_CHIP, COLOR_DARK);
        b.setOnClickListener(v -> run.run());
        box.addView(b);
    }

    /** Giữ nguyên khung AI khi chuyển tab/câu để không mất kết quả và lịch sử chat. */
    private void renderAiAssistant(SubtitleEntry e) {
        if (aiBox == null) {
            aiBox = makeCard();
            EditText input = new EditText(this);
            input.setHint("Câu hỏi hoặc bài viết tiếng Trung…");
            LinearLayout out = new LinearLayout(this);
            out.setOrientation(LinearLayout.VERTICAL);
            action(aiBox, "Tóm tắt", () -> runAi("Tóm tắt bài học bằng tiếng Việt: 3-4 câu tổng quan, 4-6 ý chính, trình độ HSK ước lượng. Văn bản thuần.", null, out));
            action(aiBox, "Từ vựng", () -> runAi("Chọn 12 từ/cụm từ tiếng Trung hữu ích nhất (bỏ tên riêng, từ quá cơ bản): chữ Hán, pinyin có dấu, nghĩa Việt, câu ví dụ kèm nghĩa. Văn bản thuần.", null, out));
            action(aiBox, "Quiz AI", () -> runAi("Tạo đúng 6 câu trắc nghiệm tiếng Việt về nội dung, từ và ngữ pháp trong bài. Trả về mảng JSON, mỗi phần tử: question, options (4 chuỗi), answer (chỉ số 0-3), explanation.", null, out));
            action(aiBox, "Giải thích câu đang học (ngữ pháp, từ mới, ví dụ)", () -> {
                SubtitleEntry now = lesson.entries.get(currentIdx);
                runAi("Giải thích ngữ pháp, từ mới HSK và cho ví dụ cho câu này, bằng tiếng Việt, văn bản thuần: " + now.text, null, out);
            });
            aiBox.addView(input);
            action(aiBox, "Gửi câu hỏi", () -> {
                String q = input.getText().toString().trim();
                if (!q.isEmpty()) runAi("Trả lời câu hỏi của người học bằng tiếng Việt, ngắn gọn, ví dụ tiếng Trung kèm pinyin. Văn bản thuần.", q, out);
            });
            action(aiBox, "Chấm bài viết", () -> {
                String q = input.getText().toString().trim();
                if (!q.isEmpty()) runAi("Người học nộp bài viết tiếng Trung. Nhận xét bằng tiếng Việt: lỗi kèm cách sửa, bản viết lại tự nhiên hơn có pinyin, một điểm tốt và một gợi ý. Văn bản thuần.", q, out);
            });
            aiBox.addView(out);
        }
        contentContainer.addView(aiBox);
    }

    private void runAi(String task, String userText, LinearLayout out) {
        StringBuilder script = new StringBuilder();
        for (SubtitleEntry x : lesson.entries) {
            script.append(x.text).append(" | ").append(x.translation).append('\n');
            if (script.length() > 38000) break;
        }
        out.removeAllViews();
        TextView wait = line(out, "AI đang xử lý…");
        boolean quiz = task.contains("mảng JSON");
        try {
            org.json.JSONObject mine = GeminiApi.turn("user", new org.json.JSONObject().put("text", userText != null ? userText : "Thực hiện yêu cầu."));
            org.json.JSONArray contents = new org.json.JSONArray();
            if (userText != null) for (int i = Math.max(0, chat.length() - 12); i < chat.length(); i++) contents.put(chat.get(i));
            contents.put(mine);
            GeminiApi.call(this, "Bạn là trợ lý học tiếng Trung cho người Việt. " + task + "\n\nLỜI THOẠI:\n" + script, contents, quiz, (text, ok) -> {
                wait.setText(ok && quiz ? "" : text);
                if (!ok) return;
                try {
                    if (userText != null) {
                        chat.put(mine);
                        chat.put(GeminiApi.turn("model", new org.json.JSONObject().put("text", text)));
                    }
                    if (quiz) showAiQuiz(new org.json.JSONArray(text), out);
                } catch (org.json.JSONException ex) {
                    wait.setText("Gemini trả dữ liệu không đọc được, hãy thử lại.");
                }
            });
        } catch (org.json.JSONException ex) {
            wait.setText("Không tạo được yêu cầu.");
        }
    }

    private void showAiQuiz(org.json.JSONArray items, LinearLayout out) throws org.json.JSONException {
        for (int i = 0; i < items.length(); i++) {
            org.json.JSONObject q = items.getJSONObject(i);
            org.json.JSONArray opts = q.getJSONArray("options");
            int answer = q.getInt("answer");
            String why = q.optString("explanation");
            line(out, (i + 1) + ". " + q.getString("question"));
            LinearLayout group = new LinearLayout(this);
            group.setOrientation(LinearLayout.VERTICAL);
            out.addView(group);
            TextView result = line(out, "");
            for (int j = 0; j < opts.length(); j++) {
                final boolean right = j == answer;
                action(group, opts.getString(j), () -> result.setText((right ? "✓ Đúng. " : "✗ Sai. Đáp án: " + opts.optString(answer) + ". ") + why));
            }
        }
    }

    private void scorePronunciation(SubtitleEntry e, TextView out) {
        if (isRecording || lastRecFile == null || lastRecFile.length() < 700 || lastRecFile.length() > 5_000_000) {
            out.setText("Hãy ghi âm câu này (2–12 giây) trước.");
            return;
        }
        out.setText("Đang chấm…");
        try {
            byte[] audio = java.nio.file.Files.readAllBytes(lastRecFile.toPath());
            org.json.JSONObject part = new org.json.JSONObject().put("inlineData", new org.json.JSONObject()
                    .put("mimeType", "audio/mp4")
                    .put("data", android.util.Base64.encodeToString(audio, android.util.Base64.NO_WRAP)));
            String system = "Bạn là giáo viên ngữ âm tiếng Trung. Nghe trực tiếp âm thanh, không dùng câu mẫu để điền phần không nghe được. Câu mẫu: " + e.text
                    + ". Pinyin: " + e.pinyin + ". Trả lời tiếng Việt, văn bản thuần: lời nghe được; điểm /100 cho tổng, thanh mẫu, vận mẫu, thanh điệu, trôi chảy; "
                    + "tối đa 3 lỗi rõ ràng kèm mẹo sửa. Nếu nhiễu hoặc không nghe rõ thì không chấm điểm, yêu cầu ghi lại. Điểm chỉ là ước lượng.";
            GeminiApi.call(this, system, new org.json.JSONArray().put(GeminiApi.turn("user", part)), false, (text, ok) -> out.setText(text));
        } catch (Exception ex) {
            out.setText("Không đọc được bản ghi.");
        }
    }

    /** Ghép chữ: chữ trong câu trộn với vài chữ gây nhiễu từ bài. */
    private void addTiles(LinearLayout card, SubtitleEntry e, EditText input) {
        List<String> tiles = new ArrayList<>();
        for (char c : normalizeForCompare(e.text).toCharArray()) tiles.add(String.valueOf(c));
        for (SubtitleEntry x : lesson.entries) {
            String o = normalizeForCompare(x.text);
            if (x != e && !o.isEmpty() && tiles.size() < normalizeForCompare(e.text).length() + 5) {
                tiles.add(o.substring(0, 1));
            }
        }
        Collections.shuffle(tiles, random);
        LinearLayout row = null;
        for (int i = 0; i < tiles.size(); i++) {
            if (i % 6 == 0) {
                row = new LinearLayout(this);
                card.addView(row);
            }
            String ch = tiles.get(i);
            Button b = makeBtn(ch, COLOR_CHIP, COLOR_TEXT);
            b.setOnClickListener(v -> {
                input.append(ch);
                v.setEnabled(false);
                v.setAlpha(0.3f);
            });
            row.addView(b, new LinearLayout.LayoutParams(0, dp(44), 1f));
        }
        action(card, "Xóa, ghép lại", this::renderContent);
    }

    private void appendNoteFromEntry(SubtitleEntry e) {
        String add = e.text + " (" + e.pinyin + "): " + e.translation;
        lesson.notes = (lesson.notes == null || lesson.notes.isEmpty()) ? add : lesson.notes + "\n" + add;
        try {
            LessonStore.saveLessonJson(this, lesson);
            Toast.makeText(this, "Đã lưu vào sổ ghi chú.", Toast.LENGTH_SHORT).show();
        } catch (Exception ex) {
            Toast.makeText(this, "Lỗi lưu ghi chú.", Toast.LENGTH_SHORT).show();
        }
    }

    private void playCurrent() {
        SubtitleEntry e = lesson.entries.get(currentIdx);
        File file = LessonStore.getAudioFileForEntry(this, lesson.id, e);
        if (file == null || !file.exists()) {
            Toast.makeText(this, "Câu này chưa có file âm thanh.", Toast.LENGTH_SHORT).show();
            return;
        }
        playFile(file, speed);
    }

    private void playFile(File file, float playSpeed) {
        stopRecording();
        stopAudio();
        try {
            player = new MediaPlayer();
            player.setDataSource(file.getAbsolutePath());
            player.setOnCompletionListener(mp -> stopAudio());
            player.prepare();
            player.setLooping(loop && !file.equals(lastRecFile));
            if (Math.abs(playSpeed - 1.0f) > 0.01f) {
                try {
                    PlaybackParams params = new PlaybackParams();
                    params.setSpeed(playSpeed);
                    player.setPlaybackParams(params);
                } catch (Throwable ignored) {
                }
            }
            player.start();
        } catch (Exception ex) {
            Toast.makeText(this, "Không phát được âm thanh.", Toast.LENGTH_SHORT).show();
            stopAudio();
        }
    }

    private void startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_SHADOW_MIC);
            return;
        }
        stopAudio();
        stopRecording();
        try {
            lastRecFile = new File(getCacheDir(), "shadowing_rec.m4a");
            if (lastRecFile.exists()) lastRecFile.delete();
            recorder = new MediaRecorder();
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setAudioSamplingRate(16000);
            recorder.setAudioEncodingBitRate(64000);
            recorder.setOutputFile(lastRecFile.getAbsolutePath());
            recorder.prepare();
            recorder.start();
            isRecording = true;
            renderContent();
        } catch (Exception ex) {
            Toast.makeText(this, "Không ghi âm được: " + SpeechPipeline.safeMessage(ex), Toast.LENGTH_SHORT).show();
            stopRecording();
        }
    }

    private void stopRecording() {
        if (recorder != null) {
            try {
                recorder.stop();
            } catch (Throwable ignored) {
            }
            try {
                recorder.release();
            } catch (Throwable ignored) {
            }
            recorder = null;
        }
        isRecording = false;
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_SHADOW_MIC && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            startRecording();
        } else if (req == REQ_SHADOW_MIC) {
            Toast.makeText(this, "Cần quyền micro để ghi âm giọng đọc.", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopAudio() {
        if (player != null) {
            try { player.stop(); } catch (Throwable ignored) {}
            try { player.release(); } catch (Throwable ignored) {}
            player = null;
        }
    }

    private static String normalizeForCompare(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\s，。！？、,.!?;:：；“”\"'（）()]", "");
    }

    /** Số ký tự khớp theo thứ tự (LCS): thiếu hoặc thừa một chữ không làm lệch phần sau. */
    private static int countCharMatches(String target, String typed) {
        int[] row = new int[typed.length() + 1];
        for (int i = 1; i <= target.length(); i++) {
            int diag = 0;
            for (int j = 1; j <= typed.length(); j++) {
                int up = row[j];
                row[j] = target.charAt(i - 1) == typed.charAt(j - 1) ? diag + 1 : Math.max(up, row[j - 1]);
                diag = up;
            }
        }
        return row[typed.length()];
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundBg(COLOR_CARD, 12, COLOR_BORDER));
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        return card;
    }

    private void addWeighted(LinearLayout row, Button b, float w, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), w);
        lp.rightMargin = dp(rightDp);
        row.addView(b, lp);
    }

    private Button makeBtn(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTextColor(fg);
        b.setBackground(roundBg(bg, 8, 0));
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

    @Override
    protected void onDestroy() {
        stopRecording();
        stopAudio();
        super.onDestroy();
    }
}
