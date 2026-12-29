package vn.thu.am;

/**
 * Một câu phụ đề Chặng 2: chữ Hán, Pinyin có dấu, bản dịch Việt (ML Kit / Gemini) và mốc giờ xuất SRT.
 */
public class SubtitleEntry {
    public final int index;
    public final String text;
    public final String pinyin;
    public final long startMs;
    public final long endMs;
    public final String elapsedLabel; // mốc thời gian hiển thị (00:00)
    public final float durationSec;
    public final long processMs;

    public volatile String translation;
    public volatile String translationSource; // "", "MLKit", "Gemini", "Lỗi"
    public volatile boolean geminiBusy;

    public SubtitleEntry(int index, String text, String pinyin,
                         long startMs, long endMs, String elapsedLabel,
                         float durationSec, long processMs) {
        this.index = index;
        this.text = text;
        this.pinyin = pinyin != null ? pinyin : "";
        this.startMs = Math.max(0L, startMs);
        this.endMs = Math.max(this.startMs + 200L, endMs);
        this.elapsedLabel = elapsedLabel;
        this.durationSec = durationSec;
        this.processMs = processMs;
        this.translation = "";
        this.translationSource = "";
        this.geminiBusy = false;
    }
}
