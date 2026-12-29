package vn.thu.am;

import java.util.List;
import java.util.Locale;

/**
 * Xuất danh sách phụ đề thành file .srt (có mốc giờ chuẩn SubRip) hoặc .txt (văn bản đọc lại).
 */
public class SubtitleExporter {

    public static String buildSrt(List<SubtitleEntry> entries, boolean includePinyin, boolean includeTranslation) {
        StringBuilder sb = new StringBuilder();
        int idx = 1;
        for (SubtitleEntry e : entries) {
            sb.append(idx++).append('\n');
            sb.append(formatSrtTime(e.startMs))
                    .append(" --> ")
                    .append(formatSrtTime(e.endMs))
                    .append('\n');
            sb.append(e.text).append('\n');
            if (includePinyin && e.pinyin != null && !e.pinyin.isEmpty()) {
                sb.append(e.pinyin).append('\n');
            }
            if (includeTranslation && e.translation != null && !e.translation.isEmpty()
                    && !"Lỗi".equals(e.translationSource)) {
                sb.append(e.translation).append('\n');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public static String buildTxt(List<SubtitleEntry> entries, boolean includePinyin, boolean includeTranslation) {
        StringBuilder sb = new StringBuilder();
        for (SubtitleEntry e : entries) {
            sb.append("[").append(e.elapsedLabel).append("] ").append(e.text).append('\n');
            if (includePinyin && e.pinyin != null && !e.pinyin.isEmpty()) {
                sb.append(e.pinyin).append('\n');
            }
            if (includeTranslation && e.translation != null && !e.translation.isEmpty()
                    && !"Lỗi".equals(e.translationSource)) {
                sb.append(e.translation).append('\n');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public static String formatSrtTime(long elapsedMs) {
        long ms = Math.max(0L, elapsedMs);
        long hours = ms / 3600000L;
        long minutes = (ms % 3600000L) / 60000L;
        long seconds = (ms % 60000L) / 1000L;
        long millis = ms % 1000L;
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", hours, minutes, seconds, millis);
    }
}
