package vn.thu.am;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Chặng 3: Danh sách bài học đã lưu (mở lại, đổi tên, xóa, mở thẳng chế độ luyện tập Chặng 4).
 */
public class LessonListActivity extends Activity {
    private static final int COLOR_BG = Color.parseColor("#F6F7F4");
    private static final int COLOR_CARD = Color.parseColor("#FFFFFF");
    private static final int COLOR_BORDER = Color.parseColor("#E3E6E0");
    private static final int COLOR_PRIMARY = Color.parseColor("#B92D1D");
    private static final int COLOR_DARK = Color.parseColor("#1E2E2B");
    private static final int COLOR_CHIP = Color.parseColor("#EDF0EB");
    private static final int COLOR_TEXT = Color.parseColor("#111827");
    private static final int COLOR_SUB = Color.parseColor("#5B6460");

    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashHandler.install(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BG);
        root.setPadding(dp(12), dp(12), dp(12), dp(12));

        // Thanh tiêu đề
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));

        Button backBtn = makeBtn("← Quay lại", COLOR_CHIP, COLOR_TEXT);
        backBtn.setOnClickListener(v -> finish());
        header.addView(backBtn, new LinearLayout.LayoutParams(dp(96), dp(36)));

        TextView title = new TextView(this);
        title.setText("Bài học đã lưu");
        title.setTextColor(COLOR_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = dp(10);
        header.addView(title, tLp);
        root.addView(header);

        ScrollView scroll = new ScrollView(this);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer);
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private String filter = null;

    private void tool(String label, Runnable run) {
        Button b = makeBtn(label, COLOR_CHIP, COLOR_TEXT);
        b.setOnClickListener(v -> run.run());
        listContainer.addView(b);
    }

    private void reload() {
        listContainer.removeAllViews();
        tool("📒 Sổ ghi chú", () -> Extras.notebook(this));
        tool("☁ Tải bài từ web", () -> Extras.cloud(this, this::reload));
        tool("Đang xem: " + (filter == null ? "Tất cả" : filter.equals("fav") ? "♥ Yêu thích" : "Danh sách học") + " (bấm để đổi)", () -> {
            filter = filter == null ? "fav" : filter.equals("fav") ? "list" : null;
            reload();
        });
        List<LessonStore.Lesson> lessons = LessonStore.listLessons(this);
        if (lessons.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Chưa có bài học nào.\nHãy thu một bài HSK ở màn hình chính rồi bấm \"Lưu bài\".");
            empty.setTextColor(COLOR_SUB);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(20), dp(48), dp(20), dp(48));
            listContainer.addView(empty);
            return;
        }

        for (LessonStore.Lesson lesson : lessons) {
            if (filter != null && !Extras.has(this, filter, lesson.id)) continue;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundBg(COLOR_CARD, 10, COLOR_BORDER));
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);

            TextView title = new TextView(this);
            title.setText(lesson.title);
            title.setTextColor(COLOR_TEXT);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            title.setTypeface(null, Typeface.BOLD);
            card.addView(title);

            TextView meta = new TextView(this);
            meta.setText(lesson.formattedDate()
                    + " · " + lesson.entries.size() + " câu"
                    + " · " + SpeechPipeline.formatElapsed(lesson.durationMs));
            meta.setTextColor(COLOR_SUB);
            meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            meta.setPadding(0, dp(2), 0, dp(8));
            card.addView(meta);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);

            Button openBtn = makeBtn("Mở bài", COLOR_DARK, Color.WHITE);
            openBtn.setOnClickListener(v -> {
                Intent i = new Intent(this, LessonDetailActivity.class);
                i.putExtra(LessonDetailActivity.EXTRA_LESSON_ID, lesson.id);
                startActivity(i);
            });

            Button practiceBtn = makeBtn("Luyện tập", COLOR_PRIMARY, Color.WHITE);
            practiceBtn.setOnClickListener(v -> {
                Intent i = new Intent(this, PracticeActivity.class);
                i.putExtra(PracticeActivity.EXTRA_LESSON_ID, lesson.id);
                startActivity(i);
            });

            Button renameBtn = makeBtn("Đổi tên", COLOR_CHIP, COLOR_TEXT);
            renameBtn.setOnClickListener(v -> showRenameDialog(lesson));

            Button deleteBtn = makeBtn("Xóa", COLOR_CHIP, Color.parseColor("#B91C1C"));
            deleteBtn.setOnClickListener(v -> showDeleteDialog(lesson));

            addBtnWithMargin(actions, openBtn, 1f, 4);
            addBtnWithMargin(actions, practiceBtn, 1.1f, 4);
            addBtnWithMargin(actions, renameBtn, 0.9f, 4);
            addBtnWithMargin(actions, deleteBtn, 0.7f, 0);
            card.addView(actions);
            LinearLayout marks = new LinearLayout(this);
            for (String set : new String[]{"fav", "list"}) {
                boolean on = Extras.has(this, set, lesson.id);
                Button m = makeBtn(set.equals("fav") ? (on ? "♥ Đã thích" : "♡ Yêu thích") : (on ? "✓ Trong DS học" : "+ DS học"), COLOR_CHIP, COLOR_TEXT);
                m.setOnClickListener(v -> {
                    Extras.toggle(this, set, lesson.id);
                    reload();
                });
                marks.addView(m);
            }
            card.addView(marks);

            listContainer.addView(card, lp);
        }
    }

    private void showRenameDialog(LessonStore.Lesson lesson) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(lesson.title);
        input.setSelection(lesson.title.length());

        new AlertDialog.Builder(this)
                .setTitle("Đổi tên bài học")
                .setView(input)
                .setPositiveButton("Lưu", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (LessonStore.renameLesson(this, lesson.id, name)) {
                        reload();
                    } else {
                        Toast.makeText(this, "Tên bài không hợp lệ.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void showDeleteDialog(LessonStore.Lesson lesson) {
        new AlertDialog.Builder(this)
                .setTitle("Xóa bài học?")
                .setMessage("Xóa \"" + lesson.title + "\" và toàn bộ file âm thanh đã lưu?")
                .setPositiveButton("Xóa", (d, w) -> {
                    LessonStore.deleteLesson(this, lesson.id);
                    reload();
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void addBtnWithMargin(LinearLayout row, Button btn, float weight, int rightMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), weight);
        lp.rightMargin = dp(rightMarginDp);
        row.addView(btn, lp);
    }

    private Button makeBtn(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setTextColor(fg);
        b.setBackground(roundBg(bg, 8, 0));
        b.setPadding(dp(4), 0, dp(4), 0);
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
