package vn.thu.am;

/**
 * Một câu phụ đề (Chặng 2–4): chữ Hán, Pinyin có dấu, bản dịch Việt, mốc giờ xuất SRT và file WAV từng câu.
 */
public class SubtitleEntry {
    public final int index;
    public String text;
    public String pinyin;
    public final long startMs;
    public final long endMs;
    public final String elapsedLabel; // mốc thời gian hiển thị (00:00)
    public final float durationSec;
    public final long processMs;

    public volatile String translation;
    public volatile String translationSource; // "", "Edge", "MLKit", "Gemini", "Sửa tay", "Lỗi"
    public volatile boolean geminiBusy;

    // Chặng 3: đường dẫn file WAV tạm trong phiên thu và tên file đã lưu trong bài học
    public String audioPath = "";
    public String audioFileName = "";

    public SubtitleEntry(int index, String text, String pinyin,
                         long startMs, long endMs, String elapsedLabel,
                         float durationSec, long processMs) {
        this.index = index;
        this.text = text != null ? text : "";
        this.pinyin = pinyin != null ? pinyin : "";
        this.startMs = Math.max(0L, startMs);
        this.endMs = Math.max(this.startMs + 200L, endMs);
        this.elapsedLabel = elapsedLabel != null ? elapsedLabel : "00:00";
        this.durationSec = durationSec;
        this.processMs = processMs;
        this.translation = "";
        this.translationSource = "";
        this.geminiBusy = false;
    }
}
