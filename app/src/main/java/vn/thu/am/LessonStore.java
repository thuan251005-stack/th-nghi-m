package vn.thu.am;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Lưu trữ bài học Chặng 3 trong bộ nhớ riêng của app (getFilesDir()/lessons/<lessonId>/):
 * - lesson.json: tiêu đề, ngày tạo, thời lượng, ghi chú (Chặng 4), danh sách câu (Hán, Pinyin, dịch, tên file audio)
 * - clip_XXXX.wav: file âm thanh cắt riêng cho từng câu để bấm nghe lại / Shadowing / Chính tả.
 */
public class LessonStore {
    public static final class Lesson {
        public String id;
        public String title;
        public long createdAtMs;
        public long durationMs;
        public String notes = "";
        public List<SubtitleEntry> entries = new ArrayList<>();

        public String formattedDate() {
            return new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(new Date(createdAtMs));
        }
    }

    public static File getLessonsRoot(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "lessons");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File getTempClipsDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "session_clips");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static void clearTempClips(Context ctx) {
        File dir = getTempClipsDir(ctx);
        deleteRecursive(dir);
        dir.mkdirs();
    }

    public static File getLessonDir(Context ctx, String lessonId) {
        return new File(getLessonsRoot(ctx), lessonId);
    }

    public static File getAudioFileForEntry(Context ctx, String lessonId, SubtitleEntry e) {
        if (e == null || e.audioFileName == null || e.audioFileName.trim().isEmpty()) return null;
        return new File(getLessonDir(ctx, lessonId), e.audioFileName);
    }

    public static Lesson saveNewLesson(Context ctx, String title, List<SubtitleEntry> sessionEntries) throws Exception {
        String id = "lesson_" + System.currentTimeMillis();
        File lessonDir = getLessonDir(ctx, id);
        if (!lessonDir.mkdirs() && !lessonDir.exists()) {
            throw new IOException("Không tạo được thư mục lưu bài học.");
        }

        Lesson lesson = new Lesson();
        lesson.id = id;
        String cleanTitle = title != null ? title.trim() : "";
        if (cleanTitle.isEmpty()) {
            cleanTitle = "Bài học " + new SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(new Date());
        }
        lesson.title = cleanTitle;
        lesson.createdAtMs = System.currentTimeMillis();
        lesson.notes = "";

        long maxEnd = 0L;
        int idx = 1;
        for (SubtitleEntry src : sessionEntries) {
            SubtitleEntry copy = new SubtitleEntry(
                    idx,
                    src.text,
                    src.pinyin,
                    src.startMs,
                    src.endMs,
                    src.elapsedLabel,
                    src.durationSec,
                    src.processMs
            );
            copy.translation = src.translation;
            copy.translationSource = src.translationSource;

            if (src.audioPath != null && !src.audioPath.isEmpty()) {
                File srcFile = new File(src.audioPath);
                if (srcFile.exists() && srcFile.length() > 44) {
                    String targetName = String.format(Locale.US, "clip_%04d.wav", idx);
                    File dstFile = new File(lessonDir, targetName);
                    if (copyFile(srcFile, dstFile)) {
                        copy.audioFileName = targetName;
                        copy.audioPath = dstFile.getAbsolutePath();
                    }
                }
            }
            if (copy.endMs > maxEnd) maxEnd = copy.endMs;
            lesson.entries.add(copy);
            idx++;
        }
        lesson.durationMs = maxEnd;
        saveLessonJson(ctx, lesson);
        return lesson;
    }

    public static void saveLessonJson(Context ctx, Lesson lesson) throws Exception {
        File lessonDir = getLessonDir(ctx, lesson.id);
        if (!lessonDir.exists()) lessonDir.mkdirs();

        JSONObject root = new JSONObject();
        root.put("id", lesson.id);
        root.put("title", lesson.title);
        root.put("createdAtMs", lesson.createdAtMs);
        root.put("durationMs", lesson.durationMs);
        root.put("notes", lesson.notes != null ? lesson.notes : "");

        JSONArray arr = new JSONArray();
        for (SubtitleEntry e : lesson.entries) {
            JSONObject o = new JSONObject();
            o.put("index", e.index);
            o.put("text", e.text != null ? e.text : "");
            o.put("pinyin", e.pinyin != null ? e.pinyin : "");
            o.put("translation", e.translation != null ? e.translation : "");
            o.put("translationSource", e.translationSource != null ? e.translationSource : "");
            o.put("startMs", e.startMs);
            o.put("endMs", e.endMs);
            o.put("timestamp", e.elapsedLabel != null ? e.elapsedLabel : "00:00");
            o.put("durationSec", e.durationSec);
            o.put("processMs", e.processMs);
            o.put("audioFileName", e.audioFileName != null ? e.audioFileName : "");
            arr.put(o);
        }
        root.put("entries", arr);

        File jsonFile = new File(lessonDir, "lesson.json");
        writeAtomic(jsonFile, root.toString(2));
    }

    public static List<Lesson> listLessons(Context ctx) {
        List<Lesson> list = new ArrayList<>();
        File root = getLessonsRoot(ctx);
        File[] dirs = root.listFiles();
        if (dirs == null) return list;

        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            Lesson l = loadLesson(ctx, d.getName());
            if (l != null) {
                list.add(l);
            }
        }
        Collections.sort(list, (a, b) -> Long.compare(b.createdAtMs, a.createdAtMs));
        return list;
    }

    public static Lesson loadLesson(Context ctx, String lessonId) {
        File dir = getLessonDir(ctx, lessonId);
        File jsonFile = new File(dir, "lesson.json");
        if (!jsonFile.exists()) return null;

        try {
            String raw = readAll(jsonFile);
            JSONObject root = new JSONObject(raw);
            Lesson lesson = new Lesson();
            lesson.id = root.optString("id", lessonId);
            lesson.title = root.optString("title", lessonId);
            lesson.createdAtMs = root.optLong("createdAtMs", jsonFile.lastModified());
            lesson.durationMs = root.optLong("durationMs", 0L);
            lesson.notes = root.optString("notes", "");

            JSONArray arr = root.optJSONArray("entries");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    SubtitleEntry e = new SubtitleEntry(
                            o.optInt("index", i + 1),
                            o.optString("text", ""),
                            o.optString("pinyin", ""),
                            o.optLong("startMs", 0L),
                            o.optLong("endMs", 0L),
                            o.optString("timestamp", "00:00"),
                            (float) o.optDouble("durationSec", 0.0),
                            o.optLong("processMs", 0L)
                    );
                    e.translation = o.optString("translation", "");
                    e.translationSource = o.optString("translationSource", "");
                    e.audioFileName = o.optString("audioFileName", "");
                    if (!e.audioFileName.isEmpty()) {
                        File audioFile = new File(dir, e.audioFileName);
                        if (audioFile.exists()) {
                            e.audioPath = audioFile.getAbsolutePath();
                        }
                    }
                    lesson.entries.add(e);
                }
            }
            return lesson;
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean renameLesson(Context ctx, String lessonId, String newTitle) {
        Lesson l = loadLesson(ctx, lessonId);
        if (l == null) return false;
        String clean = newTitle != null ? newTitle.trim() : "";
        if (clean.isEmpty()) return false;
        l.title = clean;
        try {
            saveLessonJson(ctx, l);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean deleteLesson(Context ctx, String lessonId) {
        File dir = getLessonDir(ctx, lessonId);
        return deleteRecursive(dir);
    }

    private static boolean copyFile(File src, File dst) {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static String readAll(File file) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    private static boolean deleteRecursive(File f) {
        if (f == null || !f.exists()) return true;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteRecursive(c);
                }
            }
        }
        return f.delete();
    }

    private static final String DRAFT_FILE_NAME = "autosave_draft.json";

    private static void saveDraft(Context ctx, List<SubtitleEntry> sessionEntries) {
        try {
            File draftFile = new File(ctx.getFilesDir(), DRAFT_FILE_NAME);
            JSONArray arr = new JSONArray();
            for (SubtitleEntry e : sessionEntries) {
                JSONObject o = new JSONObject();
                o.put("index", e.index);
                o.put("text", e.text != null ? e.text : "");
                o.put("pinyin", e.pinyin != null ? e.pinyin : "");
                o.put("translation", e.translation != null ? e.translation : "");
                o.put("translationSource", e.translationSource != null ? e.translationSource : "");
                o.put("startMs", e.startMs);
                o.put("endMs", e.endMs);
                o.put("timestamp", e.elapsedLabel != null ? e.elapsedLabel : "00:00");
                o.put("durationSec", e.durationSec);
                o.put("processMs", e.processMs);
                o.put("audioPath", e.audioPath != null ? e.audioPath : "");
                arr.put(o);
            }
            writeAtomic(draftFile, arr.toString());
        } catch (Throwable ignored) {
        }
    }

    public static List<SubtitleEntry> loadDraft(Context ctx) {
        List<SubtitleEntry> list = new ArrayList<>();
        File draftFile = new File(ctx.getFilesDir(), DRAFT_FILE_NAME);
        if (!draftFile.exists()) return list;
        try {
            String raw = readAll(draftFile);
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                SubtitleEntry e = new SubtitleEntry(
                        o.optInt("index", i + 1),
                        o.optString("text", ""),
                        o.optString("pinyin", ""),
                        o.optLong("startMs", 0L),
                        o.optLong("endMs", 0L),
                        o.optString("timestamp", "00:00"),
                        (float) o.optDouble("durationSec", 0.0),
                        o.optLong("processMs", 0L)
                );
                e.translation = o.optString("translation", "");
                e.translationSource = o.optString("translationSource", "");
                e.audioPath = o.optString("audioPath", "");
                list.add(e);
            }
        } catch (Throwable ignored) {
        }
        return list;
    }

    /** Mọi thao tác ghi/xóa bản nháp chạy tuần tự trên một luồng. */
    private static final java.util.concurrent.ExecutorService DRAFT_IO =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    public static void saveDraftAsync(Context ctx) {
        final Context app = ctx.getApplicationContext();
        DRAFT_IO.execute(() -> {
            List<SubtitleEntry> snap;
            synchronized (CaptureService.entries) {
                snap = new ArrayList<>(CaptureService.entries);
            }
            if (!snap.isEmpty()) saveDraft(app, snap);
        });
    }

    private static void writeAtomic(File target, String content) throws IOException {
        File tmp = new File(target.getPath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.getFD().sync();
        }
        if (!tmp.renameTo(target)) throw new IOException("Không ghi được " + target.getName());
    }

    public static void clearDraft(Context ctx) {
        final Context app = ctx.getApplicationContext();
        DRAFT_IO.execute(() -> deleteDraft(app));
    }

    private static void deleteDraft(Context ctx) {
        try {
            File draftFile = new File(ctx.getFilesDir(), DRAFT_FILE_NAME);
            if (draftFile.exists()) draftFile.delete();
        } catch (Throwable ignored) {
        }
    }
}
