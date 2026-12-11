# OpenMausBot Native Android (v2.0.0)

Ứng dụng **Android native 100%** được viết hoàn toàn bằng **Kotlin + Jetpack Compose (Material 3) + SQLite + OkHttp SSE + Terminal PTY/Termux native** — **không WebView, không cần Node server hay máy tính đi kèm**. Cài file `.apk` lên điện thoại Android, nhập API key là có thể chạy đội nhóm AI Agent và cho AI thực thi lệnh shell trực tiếp trên thiết bị.

---

## 1. Tính năng nổi bật (v2.0.0 Native)

- **100% Native Jetpack Compose (Material 3):** Giao diện mượt mà, nhẹ (~8–12 MB), hỗ trợ Dark/Light theme với 4 màn hình chính: **Agents**, **Chat**, **Terminal**, **Settings**.
- **Đa AI Agent & Phòng chat nhóm:** Tạo nhiều trợ lý với vai trò, system prompt, model và quyền shell riêng; hỗ trợ chat 1:1 lẫn phòng chat nhiều AI phối hợp, lưu trữ cục bộ bằng **SQLite**.
- **Gọi thẳng LLM API (SSE Streaming):** Hỗ trợ trực tiếp **Grok (xAI)**, **OpenAI**, **Anthropic (Claude)**, **DeepSeek**, **OpenRouter**, **Ollama** và endpoint tương thích OpenAI tùy chỉnh.
- **Terminal PTY & Termux Bootstrap kiểu AntiGem (không cần root/proot):**
  - Đặt `applicationId = ai.mausbot` (đúng 10 ký tự) + `targetSdk = 28` để tự tải Termux bootstrap và vá trực tiếp từng byte `com.termux` → `ai.mausbot`, chạy thẳng các ELF binary (`bash`, `git`, `python`, `node`...) tốc độ native.
  - Bộ mô phỏng **ANSI/VT100 có màu**, đa tab PTY, thư viện native `libopenmaus_pty.so` (`arm64-v8a`, `armeabi-v7a`, `x86_64`) và thanh phím tắt `ESC`, `TAB`, `CTRL`, `ALT`, `↑`, `↓`, `←`, `→`.
- **AI Shell Execution in-process + Thẻ duyệt lệnh:** AI gọi thẳng `NativeShellExecutor` ngay trong tiến trình app (không cần HTTP server trung gian), hiển thị thẻ **Duyệt / Từ chối** lệnh cùng `stdout/stderr` trực tiếp trong khung chat (hoặc bật chế độ `AUTO` / `OFF` tùy từng Agent).

---

## 2. Yêu cầu hệ thống

- Điện thoại Android **7.0 (API 24)** trở lên (khuyến nghị Android 10–15, hỗ trợ `arm64-v8a`, `armeabi-v7a`, `x86_64`).
- Dung lượng trống ~50 MB cho app (và ~300–500 MB nếu tải thêm gói Termux Bootstrap).

---

## 3. Hướng dẫn cài đặt & sử dụng nhanh

1. Tải file `OpenMausBot-v2.0.0-release.apk` từ trang **Releases** của kho GitHub này.
2. Cài đặt file `.apk` trên máy Android (bật *Cho phép cài từ nguồn này* nếu được hỏi).
3. Mở app và vào tab **Settings**:
   - Chọn nhà cung cấp AI (Grok, OpenAI, Anthropic, DeepSeek, OpenRouter, Ollama...) và nhập **API Key**.
   - Chọn chế độ duyệt lệnh Shell mặc định (`ASK` – hỏi trước khi chạy, `AUTO` – tự chạy, hoặc `OFF`).
4. Vào tab **Terminal**:
   - Dùng ngay shell hệ thống hoặc bấm nút **Cài Termux Bootstrap** (1 chạm) để có đủ môi trường Linux (`bash`, `pkg`, `git`, `python`, `nodejs`...).
5. Vào tab **Agents → Chat**:
   - Chọn một Agent hoặc phòng chat nhóm sẵn có, nhắn yêu cầu cần chạy lệnh/xử lý file và bấm **Duyệt** ngay trên thẻ lệnh trong khung chat.

---

## 4. Quyền Android & Bảo mật

| Quyền | Mục đích |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Gọi thẳng API LLM và tải gói Termux bootstrap. |
| `FOREGROUND_SERVICE` (`specialUse`), `WAKE_LOCK`, `POST_NOTIFICATIONS` | Giữ các phiên Terminal PTY và tác vụ AI chạy nền ổn định. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Tránh bị Android đóng đột ngột khi AI đang chạy lệnh dài. |
| `READ/WRITE_EXTERNAL_STORAGE` (Android ≤ 12) | Truy cập tệp trong bộ nhớ máy khi cần. |
| `${applicationId}.permission.RUN_COMMAND` (`signature`) | Khóa nội bộ: ngăn ứng dụng bên ngoài gọi vào dịch vụ shell. |

- `android:allowBackup="false"` được bật mặc định để không sao lưu API key hay dữ liệu phiên chat lên đám mây ngoài ý muốn.

---

## 5. Hướng dẫn tự Build APK

### Yêu cầu
- **JDK 21** (hoặc JDK 17)
- **Android SDK** (`platforms;android-34`, `build-tools;34.0.0` hoặc `35.0.0`)

### Build cục bộ
```bash
# Build bản Release đã zipalign & ký APK v1/v2/v3
./build_apk.sh --release

# Build bản Debug
./build_apk.sh --debug
```
File `.apk` và `SHA256SUMS.txt` xuất ra tại thư mục `dist/`.

### Tự động build qua GitHub Actions
Workflow `.github/workflows/build-apk.yml` tự động build APK khi push lên `main` và tự tạo **GitHub Release** khi push tag `v*`. Để ký bằng keystore riêng trên CI, thêm các GitHub Secrets: `RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASS`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASS`.
