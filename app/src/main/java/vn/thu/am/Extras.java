package vn.thu.am;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Sổ ghi chú chung, yêu thích / danh sách học, tải bài từ HanziiTube (main.py). */
public class Extras {
    private static final String[] CATS = {"Từ vựng", "Ngữ pháp", "Mẫu câu", "Khác"};

    public static boolean has(Context c, String set, String id) {
        return c.getSharedPreferences("extras", 0).getStringSet(set, new HashSet<>()).contains(id);
    }

    public static void toggle(Context c, String set, String id) {
        Set<String> s = new HashSet<>(c.getSharedPreferences("extras", 0).getStringSet(set, new HashSet<>()));
        if (!s.remove(id)) s.add(id);
        c.getSharedPreferences("extras", 0).edit().putStringSet(set, s).apply();
    }

    private static Button button(Activity a, LinearLayout box, String label, Runnable run) {
        Button b = new Button(a);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(v -> run.run());
        box.addView(b);
        return b;
    }

    private static LinearLayout column(Activity a) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(36, 16, 36, 16);
        return l;
    }

    private static EditText field(Activity a, LinearLayout box, String hint, String value) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setText(value);
        box.addView(e);
        return e;
    }

    private static JSONArray notes(Context c) {
        try {
            return new JSONArray(c.getSharedPreferences("extras", 0).getString("notes", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static void notebook(Activity a) {
        LinearLayout box = column(a);
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        AlertDialog d = new AlertDialog.Builder(a).setTitle("Sổ ghi chú").setView(scroll).setNegativeButton("Đóng", null).create();
        button(a, box, "+ Ghi chú mới", () -> { d.dismiss(); edit(a, -1); });
        JSONArray all = notes(a);
        for (int i = all.length() - 1; i >= 0; i--) {
            JSONObject n = all.optJSONObject(i);
            final int at = i;
            button(a, box, "[" + CATS[n.optInt("cat")] + "] " + n.optString("title"), () -> { d.dismiss(); edit(a, at); });
        }
        d.show();
    }

    private static void edit(Activity a, int at) {
        JSONArray all = notes(a);
        JSONObject old = at >= 0 ? all.optJSONObject(at) : new JSONObject();
        LinearLayout box = column(a);
        Spinner cat = new Spinner(a);
        cat.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, CATS));
        cat.setSelection(old.optInt("cat"));
        box.addView(cat);
        EditText title = field(a, box, "Tiêu đề / từ mới", old.optString("title"));
        EditText body = field(a, box, "Giải nghĩa, ví dụ", old.optString("body"));
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Ghi chú").setView(box)
                .setPositiveButton("Lưu", (d, w) -> {
                    try {
                        JSONObject n = new JSONObject().put("cat", cat.getSelectedItemPosition())
                                .put("title", title.getText().toString()).put("body", body.getText().toString());
                        if (at >= 0) all.put(at, n); else all.put(n);
                        store(a, all);
                    } catch (Exception ignored) {
                    }
                    notebook(a);
                })
                .setNegativeButton("Hủy", null);
        if (at >= 0) b.setNeutralButton("Xóa", (d, w) -> { all.remove(at); store(a, all); notebook(a); });
        b.show();
    }

    private static void store(Context c, JSONArray all) {
        c.getSharedPreferences("extras", 0).edit().putString("notes", all.toString()).apply();
    }

    public static void cloud(Activity a, Runnable reload) {
        LinearLayout box = column(a);
        EditText url = field(a, box, "https://ten-app.onrender.com", a.getSharedPreferences("extras", 0).getString("url", ""));
        EditText pass = field(a, box, "Mật khẩu HanziiTube (không lưu)", "");
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(a).setTitle("Tải bài từ web").setView(box)
                .setPositiveButton("Tải", (d, w) -> {
                    String base = url.getText().toString().trim().replaceAll("/+$", "");
                    String pw = pass.getText().toString();
                    if (!base.startsWith("https://")) {
                        Toast.makeText(a, "Địa chỉ phải bắt đầu bằng https://", Toast.LENGTH_LONG).show();
                        return;
                    }
                    a.getSharedPreferences("extras", 0).edit().putString("url", base).apply();
                    Toast.makeText(a, "Đang tải…", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        String msg;
                        try {
                            msg = "Đã tải " + download(a, base, pw) + " bài.";
                        } catch (Exception e) {
                            msg = "Lỗi tải: " + SpeechPipeline.safeMessage(e);
                        }
                        final String m = msg;
                        a.runOnUiThread(() -> { Toast.makeText(a, m, Toast.LENGTH_LONG).show(); reload.run(); });
                    }).start();
                })
                .setNegativeButton("Hủy", null).show();
    }

    private static HttpURLConnection open(String url, String cookie) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(70000);
        c.setReadTimeout(70000);
        if (cookie != null) c.setRequestProperty("Cookie", cookie);
        return c;
    }

    private static JSONObject read(HttpURLConnection c) throws Exception {
        if (c.getResponseCode() != 200) throw new IOException("Máy chủ trả HTTP " + c.getResponseCode());
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream is = c.getInputStream()) {
            byte[] b = new byte[8192];
            for (int n; (n = is.read(b)) > 0; ) buf.write(b, 0, n);
        }
        return new JSONObject(buf.toString("UTF-8"));
    }

    private static int download(Context ctx, String base, String password) throws Exception {
        HttpURLConnection login = open(base + "/api/login", null);
        login.setDoOutput(true);
        login.setRequestProperty("Content-Type", "application/json");
        try (OutputStream os = login.getOutputStream()) {
            os.write(new JSONObject().put("password", password).toString().getBytes(StandardCharsets.UTF_8));
        }
        read(login);
        String cookie = login.getHeaderField("Set-Cookie");
        if (cookie != null) cookie = cookie.split(";")[0];
        JSONArray list = read(open(base + "/api/lessons", cookie)).getJSONArray("lessons");
        int added = 0;
        for (int i = 0; i < list.length(); i++) {
            String source = list.getJSONObject(i).getString("sourceId");
            String lang = list.getJSONObject(i).getString("language");
            String id = "web_" + source + "_" + lang;
            // Không ghi đè bài đã có (giữ ghi chú và chữ đã sửa trên máy)
            if (!lang.startsWith("zh") || !source.matches("[A-Za-z0-9_-]+") || LessonStore.loadLesson(ctx, id) != null) continue;
            JSONObject data = read(open(base + "/api/lessons/" + source + "/" + lang, cookie)).getJSONObject("data");
            JSONArray cues = data.getJSONArray("captions");
            LessonStore.Lesson l = new LessonStore.Lesson();
            l.id = id;
            l.title = "Web · " + source;
            l.createdAtMs = System.currentTimeMillis();
            for (int j = 0; j < cues.length(); j++) {
                JSONObject q = cues.getJSONObject(j);
                long start = (long) (q.optDouble("startTime", 0) * 1000);
                long end = (long) (q.optDouble("endTime", 0) * 1000);
                String text = q.optString("text");
                String py = q.optString("pinyin");
                SubtitleEntry e = new SubtitleEntry(j + 1, text, py.isEmpty() ? TranslationHelper.toPinyin(text) : py,
                        start, end, SpeechPipeline.formatElapsed(start), (end - start) / 1000f, 0);
                e.translation = q.optString("translatedText");
                l.entries.add(e);
                l.durationMs = Math.max(l.durationMs, end);
            }
            LessonStore.saveLessonJson(ctx, l);
            added++;
        }
        return added;
    }
}
