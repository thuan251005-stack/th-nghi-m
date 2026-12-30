# Doubao HSK Overlay (Android Native - Kotlin)

Ứng dụng Android gốc chạy cửa sổ nổi song song đè lên Doubao để luyện nói tiếng Trung HSK:
- Đọc chữ Hán live từ màn hình Doubao bằng `AccessibilityService` (lọc trùng & debounce).
- Hiển thị **Pinyin offline** (dùng `pinyin4j`, không tốn API).
- Dịch **tiếng Việt** tự nhiên bằng Gemini API (`gemini-2.0-flash`).
- Nhúng nguyên bản `doubao-prompt-bridge.html` trong `app/src/main/assets/index.html` qua WebView, giữ nguyên toàn bộ `localStorage` (`nb`, `mynotes`, `db_mine`) và hỗ trợ copy 1 chạm qua Clipboard bridge.

## Build APK bằng GitHub Actions
1. Tạo repository mới trên GitHub và đẩy toàn bộ thư mục này lên nhánh `main`.
2. Vào tab **Actions** → chọn workflow **Build Android Debug APK** (tự chạy khi push).
3. Chờ hoàn tất (~2–4 phút) → tải artifact **`app-debug-apk`** để lấy `app-debug.apk`.
