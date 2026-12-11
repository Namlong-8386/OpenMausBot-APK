# OpenMausBot Android (v3.0.0 — 100% Giao diện & Mã nguồn gốc + Terminal PTY)

Ứng dụng Android đóng gói **100% mã nguồn, ảnh, icon, mascot và giao diện gốc của OpenMausBot**, tự động khởi chạy **server OpenMausBot thật ngay trên điện thoại** (không cần máy tính ngoài) bằng **Termux Bootstrap + Node.js native** (kiến trúc AntiGem), kết hợp **Terminal PTY ANSI native** và cầu nối **AI Shell Bridge** cho mọi AI Agent thực thi lệnh shell trực tiếp trên Android.

---

## 1. Kiến trúc & Tính năng chính (v3.0.0)

- **100% Giao diện, Ảnh & Tính năng gốc OpenMausBot:**
  - Dùng nguyên bản icon (`app-icon-512.png`), mascot (`mausbot-steel`) và bundle frontend + server chính thức từ OpenMausBot.
  - Đầy đủ mọi tính năng gốc: đa Agent, phòng chat nhóm, nhiều luồng chat (multi-thread), Memory, Tasks, Skills, Routines, đính kèm ảnh/file native, skin Midnight/Daylight.
- **Tự chạy Server OpenMausBot trên điện thoại (không cần PC):**
  - Lần đầu mở app tự giải nén bundle gốc, tải Termux Bootstrap + vá trực tiếp từng byte `com.termux` → `ai.mausbot` (`applicationId` đúng 10 ký tự + `targetSdk = 28`, không cần root hay `proot`), tự cài Node.js và khởi chạy server tại `http://127.0.0.1:8799`.
- **Terminal PTY ANSI Native + AI Shell Bridge:**
  - Cầu nối loopback nội bộ `http://127.0.0.1:18799` (bảo vệ bằng token theo phiên) gắn với MCP server `android-shell-mcp` giúp mọi AI trong OpenMausBot gọi trực tiếp lệnh shell, PTY và thao tác file trên Android.
  - Màn hình **Terminal PTY** thuần Kotlin/Compose hỗ trợ màu ANSI/VT100 (16/256/TrueColor), đa tab PTY trên thư viện native `libopenmaus_pty.so` (`arm64-v8a`, `armeabi-v7a`, `x86_64`) và thanh phím tắt `ESC/TAB/CTRL/ALT/↑↓←→`.

---

## 2. Yêu cầu hệ thống

- Điện thoại Android **7.0 (API 24)** trở lên (khuyến nghị Android 10–15, kiến trúc `arm64-v8a`).
- Dung lượng trống tối thiểu **500 MB** để giải nén Termux Bootstrap + Node.js và dữ liệu OpenMausBot.

---

## 3. Hướng dẫn cài đặt & sử dụng

1. Tải file `OpenMausBot-v3.0.0-release.apk` từ mục **Releases** trên GitHub.
2. Cài đặt file `.apk` trên máy Android (bật *Cho phép cài từ nguồn này* nếu được hỏi).
3. Mở ứng dụng lần đầu:
   - Cấp quyền **Thông báo** và **Bỏ qua tối ưu hóa pin** để server cục bộ và Terminal chạy nền ổn định.
   - Đợi màn hình khởi động hoàn tất quá trình tải Termux Bootstrap, cài Node.js và bật server cục bộ `127.0.0.1:8799` (chỉ cần chờ ở lần đầu tiên).
4. Sử dụng toàn bộ giao diện **OpenMausBot bản gốc** ngay trên điện thoại và chuyển nhanh sang tab **Terminal** bất cứ lúc nào để gõ lệnh Linux trực tiếp hoặc xem tiến trình AI đang chạy.

---

## 4. Quyền Android & Bảo mật

| Quyền | Mục đích |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Kết nối API LLM, tải gói Termux/Node.js và giao tiếp loopback `127.0.0.1`. |
| `FOREGROUND_SERVICE` (`specialUse`), `WAKE_LOCK`, `POST_NOTIFICATIONS` | Giữ server OpenMausBot cục bộ, Terminal PTY và AI Shell Bridge hoạt động ổn định dưới nền. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Ngăn Android tắt đột ngột server hoặc lệnh shell đang chạy. |
| `READ_MEDIA_IMAGES`, `READ/WRITE_EXTERNAL_STORAGE` | Chọn ảnh/tệp đính kèm trong khung chat và thao tác workspace. |
| `${applicationId}.permission.RUN_COMMAND` (`signature`) | Khóa nội bộ: chỉ chính ứng dụng mới được gọi `ShellService`. |

- `android:allowBackup="false"` và `android:extractNativeLibs="true"` được bật mặc định; mọi HTTP bridge nội bộ chỉ bind trên `127.0.0.1` kèm token bảo vệ.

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
