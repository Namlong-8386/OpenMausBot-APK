# OpenMausBot Android (APK + AI Shell/Terminal)

Phiên bản Android đóng gói **OpenMausBot** thành ứng dụng `.apk` chạy trực tiếp trên điện thoại, tích hợp **Terminal & môi trường Shell thực thụ** (tham khảo kiến trúc `termux-terminal-emulator` / PTY từ [AntiGem](https://github.com/antigem/antigem)) để cả **người dùng** và **các AI Agent trong OpenMausBot** đều có thể thực thi lệnh shell ngay trên Android.

---

## 1. Tính năng chính

- **Giao diện OpenMausBot trên Mobile (WebView):** Chạy mượt giao diện web của OpenMausBot với hỗ trợ kết nối **Server cục bộ (Local Node/Termux)** hoặc **Server OpenMausBot từ xa (Remote/LAN)**.
- **Terminal PTY tích hợp kiểu AntiGem:** Cửa sổ dòng lệnh thực thụ trên Android, hỗ trợ chạy lệnh Linux/Shell, cài gói công cụ và theo dõi trực tiếp đầu ra.
- **AI Shell Bridge an toàn:** Cầu nối HTTP/JS nội bộ (`127.0.0.1` + token theo phiên) cho phép các AI Agent trong OpenMausBot gọi trực tiếp shell trên thiết bị Android mà không mở cổng ra mạng ngoài.
- **Chạy nền ổn định:** Sử dụng `ForegroundService` (`specialUse`/`dataSync`) và `WakeLock` để giữ phiên Terminal và tiến trình AI không bị Android ngắt khi thu nhỏ ứng dụng.

---

## 2. Yêu cầu hệ thống

- Thiết bị Android **9.0 (API 28)** trở lên (khuyến nghị Android 11–15, kiến trúc `arm64-v8a`).
- Bộ nhớ trống tối thiểu **500 MB** (nếu cài thêm môi trường Node.js / gói Termux).

---

## 3. Hướng dẫn cài đặt APK

1. Tải file `OpenMausBot-v*-release.apk` mới nhất từ mục **Releases** của kho GitHub này (hoặc từ tab **Actions → Artifacts**).
2. Mở file `.apk` trên điện thoại. Nếu Android hỏi quyền cài ứng dụng từ nguồn ngoài, chọn **Cài đặt → Cho phép từ nguồn này**.
3. Sau khi mở app lần đầu, cấp các quyền cần thiết để Terminal & AI Shell chạy trơn tru:
   - **Thông báo (Notifications):** Để hiển thị thanh trạng thái dịch vụ chạy nền.
   - **Truy cập tất cả tệp (All Files Access):** Để AI và Terminal đọc/ghi mã nguồn trong bộ nhớ máy (`/sdcard`).
   - **Bỏ qua tối ưu hóa pin (Ignore Battery Optimizations):** Tránh bị hệ điều hành tắt đột ngột khi AI đang chạy lệnh dài.

---

## 4. Hướng dẫn sử dụng nhanh

1. **Tab OpenMausBot:**
   - Chọn chế độ **Local** (dùng server nội bộ trên máy) hoặc nhập địa chỉ **Remote Server** (ví dụ `http://192.168.1.x:3000`) để kết nối OpenMausBot sẵn có.
   - Khi chat với AI Agent, yêu cầu AI chạy lệnh shell (ví dụ kiểm tra hệ thống, thao tác file, chạy script) — lệnh sẽ đi qua **AI Shell Bridge** vào môi trường shell trên máy.
2. **Tab Terminal:**
   - Dùng trực tiếp như một terminal Linux trên điện thoại để gõ lệnh, kiểm tra thư mục làm việc hoặc xem log server.

---

## 5. Quyền Android & Bảo mật

| Quyền | Mục đích |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | Kết nối API AI, server OpenMausBot cục bộ/từ xa và tải gói terminal. |
| `MANAGE_EXTERNAL_STORAGE` / Storage | Đọc/ghi workspace và tệp dự án trên bộ nhớ máy. |
| `FOREGROUND_SERVICE` (`specialUse`, `dataSync`), `WAKE_LOCK`, `POST_NOTIFICATIONS` | Giữ Terminal PTY và AI Shell Bridge hoạt động ổn định dưới nền. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Ngăn Android đóng tiến trình shell khi tắt màn hình. |
| `${applicationId}.permission.RUN_COMMAND` (`signature`) | Khóa nội bộ: chỉ chính ứng dụng OpenMausBot mới được gọi `ShellService`. |

- **Lưu ý bảo mật:** Bridge nội bộ chỉ lắng nghe trên `127.0.0.1` kèm token bảo vệ. Hãy cẩn trọng khi cấp quyền chạy lệnh shell tự động cho AI trên dữ liệu quan trọng.

---

## 6. Hướng dẫn tự Build APK (dành cho nhà phát triển)

### Yêu cầu môi trường build
- **JDK 21** (hoặc JDK 17)
- **Android SDK** (Platform 34/36 + Build-Tools 34.0.0 / 35.0.0)
- **Node.js 24+** & **pnpm** (nếu muốn build lại web frontend OpenMausBot)

### Build bằng script có sẵn

```bash
# Build bản Release (tự động zipalign + ký bằng apksigner + tạo SHA256SUMS.txt)
./build_apk.sh --release

# Build lại cả web frontend OpenMausBot rồi đóng gói APK
./build_apk.sh --release --build-web

# Build bản Debug
./build_apk.sh --debug
```

File APK thành phẩm và mã kiểm tra `SHA256SUMS.txt` sẽ nằm trong thư mục `dist/`.

### Tự động build trên GitHub Actions

Workflow tại `.github/workflows/build-apk.yml` sẽ tự động build APK khi push lên nhánh `main` hoặc khi chạy tay bằng **Run workflow**. Khi tạo tag dạng `v1.0.0`, GitHub Actions sẽ tự động tạo **GitHub Release** đính kèm file `.apk` và `SHA256SUMS.txt`.

Để ký bản Release bằng keystore riêng của bạn trên GitHub Actions, thêm các Secrets sau trong **Settings → Secrets and variables → Actions**:
- `RELEASE_KEYSTORE_BASE64`: Nội dung file `.jks` mã hóa base64 (`base64 -w 0 openmausbot-release.jks`)
- `RELEASE_KEYSTORE_PASS`: Mật khẩu keystore
- `RELEASE_KEY_ALIAS`: Tên alias (ví dụ `openmausbot`)
- `RELEASE_KEY_PASS`: Mật khẩu key

*(Nếu chưa cấu hình Secrets, workflow sẽ tự động tạo keystore phát triển tạm thời để quá trình build vẫn hoàn tất.)*
