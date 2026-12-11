# Agent 1: Kiến trúc Shell / Terminal từ AntiGem cho OpenMausBot APK

Nguồn tham chiếu đã clone tại: `/workspace/openmausbot-apk/ref-antigem` (repo `antigem/antigem`).

---

## 1. Tổng quan kiến trúc Shell của AntiGem

AntiGem dựng môi trường Linux thực trên Android không cần root và không cần `proot` bằng 4 mảnh ghép chính:

1. **PTY & Terminal Emulator (`termux-terminal-emulator`):** Tách từ submodule `termux/termux-app` (`terminal-emulator/src/main/java` + `jni/Android.mk`), biên dịch thành `libtermux.so` (JNI gọi `forkpty` tạo pseudo-terminal thật) và hiển thị qua `TerminalView` / `TerminalSession`.
2. **Bootstrap Termux + Cơ chế đổi đường dẫn 10 byte (`TermuxRelocation.kt`):** Tải `bootstrap-<arch>.zip` chính chủ từ `termux/termux-packages`, giải nén vào `context.filesDir/usr`, rồi ghi đè chuỗi `com.termux` → `<packageName>` ngay trên binary/script/symlink để chạy tốc độ native.
3. **Trình quản lý phiên & UI (`LocalTerminalManager.kt` + `TerminalExtraKeys.kt`):** Quản lý nhiều tab PTY (hỗ trợ `tmux` giữ tiến trình khi chuyển màn hình), thanh phím ảo 2 hàng (`ESC / - HOME ↑ END PGUP` và `TAB CTRL ALT ← ↓ → PGDN`), pinch-zoom cỡ chữ.
4. **Cầu nối cho AI chạy Shell (`LocalTerminalBridge.kt` + `AndroidLocalBridgeServer.kt`):** Mở HTTP server nội bộ trên `127.0.0.1` cung cấp REST API và MCP endpoint để các AI agent liệt kê phiên, gửi lệnh, đọc output và kill tiến trình.

---

## 2. Hai bí quyết kỹ thuật BẮT BUỘC để chạy Shell/Node.js trên Android

### Bí quyết 1: Đặt `targetSdk = 28` trong `app/build.gradle.kts`
- Từ Android 10 (API 29) trở lên, nếu app khai báo `targetSdk >= 29`, SELinux áp dụng chính sách W^X (`execute_no_trans`) **chặn `execve()`** đối với mọi file nhị phân nằm trong thư mục ghi được (`context.filesDir/usr/bin`).
- AntiGem (giống Termux) giữ **`minSdk = 24`, `targetSdk = 28`** (trong khi vẫn dùng `compileSdk = 34..37`) để chạy trực tiếp `bash`, `node`, `npm`, `python`, `git`, `curl` sau khi giải nén vào `files/usr/bin`.
- **Áp dụng cho OpenMausBot APK (Agent 3 & Agent 4):** Bắt buộc giữ `targetSdk = 28`.

### Bí quyết 2: Chọn `applicationId` dài ĐÚNG 10 ký tự để dùng `TermuxRelocation.kt` (không cần `proot`)
- Mọi gói `.deb` và bootstrap của Termux đều biên dịch cứng đường dẫn `/data/data/com.termux/files/usr` (`com.termux` dài đúng **10 byte ASCII**).
- AntiGem đặt package name là `ai.antigem` (cũng **10 byte**). Nhờ cùng độ dài, `TermuxRelocation.relocateTree()` chỉ cần tìm mọi chuỗi `com.termux` trong file ELF, script, symlink và ghi đè trực tiếp 10 byte mới **không làm dịch chuyển offset bộ nhớ trong file nhị phân**, bỏ qua các file nén có CRC (`.apk`, `.jar`, `.zip`, `.aar`, `.whl`, `.dex`).
- Đồng thời `TermuxRelocation.ensurePackageHooks()` cài sẵn hook `DPkg::Pre-Install-Pkgs` cho `apt`/`dpkg`, nên khi người dùng hoặc AI chạy `pkg install nodejs python git` về sau, gói `.deb` tự động được vá đường dẫn trước khi giải nén.
- **Khuyến nghị ngay cho OpenMausBot APK:**
  - Chọn `applicationId` dài đúng **10 ký tự**, ví dụ: **`ai.mausbot`** (10 ký tự) hoặc **`io.mausbot`** (10 ký tự).
  - Nếu chọn tên dài hơn hoặc ngắn hơn 10 ký tự thì **không thể** dùng `TermuxRelocation`, sẽ phải chạy qua `proot` bind-mount `/data/data/com.termux` (chậm hơn nhiều và dễ lỗi với Node.js/V8).

---

## 3. Tích hợp `termux-terminal-emulator` & Bootstrap Node.js

### A. Cấu trúc Gradle cho `termux-terminal-emulator`
AntiGem tách phần cấu hình Gradle ra khỏi mã nguồn gốc của Termux:
- Submodule: `termux-terminal-emulator` → `https://github.com/termux/termux-app.git`
- Wrapper module: `termux-terminal-emulator-build/build.gradle.kts` trỏ `java.srcDir` tới `terminal-emulator/src/main/java` và `externalNativeBuild.ndkBuild.path` tới `terminal-emulator/src/main/jni/Android.mk`.
- Cờ link quan trọng cho Android 15+ (hỗ trợ trang nhớ 16KB):
  ```kotlin
  arguments += "APP_LDFLAGS=-Wl,--gc-sections -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"
  ```
- ABI cần build: `arm64-v8a` (chính, hầu hết máy Android hiện đại), tuỳ chọn thêm `armeabi-v7a` và `x86_64`.

### B. Quy trình khởi tạo Bootstrap & Node.js lần đầu
1. Kiểm tra kiến trúc máy (`Build.SUPPORTED_ABIS`): map `arm64-v8a` → `aarch64`, `armeabi-v7a` → `arm`, `x86_64` → `x86_64`.
2. Tải `bootstrap-<arch>.zip` từ `https://api.github.com/repos/termux/termux-packages/releases/latest` (hoặc mirror GitHub Release riêng của repo OpenMausBot nếu muốn đóng gói sẵn Node.js).
3. Giải nén vào `filesDir/usr`:
   - Đọc file `SYMLINKS.txt` trong zip để tạo toàn bộ symlink bằng `Os.symlink(target, path)`.
   - `Os.chmod(..., 0755)` cho các file trong `usr/bin`, `usr/libexec`, `usr/lib/apt/methods`.
   - Tạo thư mục `filesDir/home`, `filesDir/usr/tmp`, `filesDir/home/workspace`.
4. Chạy `TermuxRelocation.relocateTree(prefixDir, context.packageName)` và `TermuxRelocation.ensurePackageHooks(context)`.
5. Cài Node.js (để chạy `server/` của OpenMausBot hoặc để AI dùng):
   - Chạy một lệnh bootstrap: `pkg update -y && pkg install -y nodejs-lts git curl` (hoặc `nodejs`).
   - Có thể đặt bước này ở màn hình "Cài đặt môi trường Linux" lần đầu mở app, hiện log tiến độ giống `LocalEnvironmentManager.kt`.

### C. Biến môi trường chuẩn khi tạo phiên Shell / PTY
Lấy chuẩn từ `LocalTerminalManager.kt` (dòng 262–283):
```text
PREFIX = <filesDir>/usr
HOME   = <filesDir>/home
TMPDIR = <filesDir>/usr/tmp
PATH   = <HOME>/.local/bin:<PREFIX>/bin:<PREFIX>/bin/applets:/system/bin:/system/xbin
SHELL  = <PREFIX>/bin/bash   (fallback: /system/bin/sh khi chưa cài bootstrap)
TERM   = xterm-256color
COLORTERM = truecolor
LANG   = en_US.UTF-8
LC_ALL = en_US.UTF-8
TERMUX_VERSION = 0.118.0
TERMUX_MAIN_PACKAGE_NAME = <context.packageName>
ANDROID_DATA = /data
ANDROID_ROOT = /system
```
- **Lưu ý quan trọng:** Nếu bootstrap chưa kịp tải (hoặc máy không có mạng), app vẫn fallback sạch về `/system/bin/sh` để Terminal và AI shell chạy được ngay các lệnh cơ bản trên Android.

---

## 4. Cầu nối cấp quyền Shell cho AI trong OpenMausBot

AntiGem cung cấp 2 tầng thực thi shell cho AI:

### Tầng 1: Local HTTP Bridge trên `127.0.0.1` (khuyên dùng chính cho OpenMausBot)
Trong `AndroidLocalBridgeServer.kt` + `LocalTerminalBridge.kt`, AntiGem mở một HTTP server nội bộ (chỉ lắng nghe `127.0.0.1`, có thể kèm bearer token sinh ngẫu nhiên mỗi lần khởi chạy) với các tool cho AI:

| Endpoint / Tool | Chức năng |
|---|---|
| `GET /api/terminal/sessions` (`terminal_list_sessions`) | Liệt kê các phiên terminal đang chạy (`id`, `title`, `cwd`, `isRunning`, `isExited`). |
| `POST /api/terminal/create` (`terminal_create_session`) | Tạo tab terminal PTY mới tại `working_dir`. |
| `POST /api/terminal/send` (`terminal_send_command`) | Gửi chuỗi lệnh hoặc phím điều khiển (`CTRL+C`, `CTRL+D`, `ENTER`) vào PTY đang mở. |
| `GET /api/terminal/output` (`terminal_read_output`) | Đọc output từ `TerminalSession.emulator.screen.getTranscriptText()`, lọc mã màu ANSI, hỗ trợ `last_command` hoặc `raw`. |
| `POST /api/terminal/kill` (`terminal_kill_process`) | Gửi `SIGINT` / `SIGTERM` / `SIGKILL` cho tiến trình đang chạy trong phiên. |
| `POST /api/terminal/close` (`terminal_close_session`) | Đóng phiên PTY. |

### Tầng 2 (Bổ sung riêng cho OpenMausBot): Direct Non-Interactive Exec Endpoint
Để các AI trong OpenMausBot gọi shell nhanh, sạch và có `exitCode` chính xác (không phải dò prompt trong PTY), **nên thêm 1 endpoint song song**:
- **`POST /api/shell/exec`** nhận `{ "command": "...", "cwd": "...", "timeoutMs": 30000 }`:
  - Chạy trực tiếp `ProcessBuilder(shellBin, "-c", command)` với bộ biến môi trường Termux ở Mục 3C.
  - Trả JSON chuẩn: `{ "stdout": "...", "stderr": "...", "exitCode": 0, "durationMs": 120, "timedOut": false }`.
  - Đồng thời ghi log lệnh + kết quả sang tab Terminal/Log để người dùng nhìn thấy AI đang chạy gì trên máy.
- Kết hợp thêm **WebView JavaScript Interface** (`@JavascriptInterface` tên `AndroidShell`) để frontend OpenMausBot gọi trực tiếp mà không lo lỗi CORS/mixed-content.

### Tầng 3: Quyền hệ thống & An toàn
- **Không cần root / Shizuku ở bản v1:** Mọi lệnh chạy trong sandbox Linux của app (`$HOME`, `$PREFIX`, và bộ nhớ chung `/sdcard` nếu được cấp quyền storage).
- **Chế độ nâng cao (tham khảo sau):** AntiGem có `DeviceShellService.kt` (chạy lệnh qua Shizuku uid 2000 bằng Binder pipe) và `docs/chroot.md` (Ubuntu chroot cho máy đã root). Không cần đưa vào bản đầu để giữ APK gọn nhẹ.
- **Bảo mật cầu nối local:**
  - Chỉ bind `127.0.0.1` (không bind `0.0.0.0`).
  - Sinh `X-Shell-Token` ngẫu nhiên mỗi lần mở app, truyền vào WebView qua injection hoặc header để app khác trên điện thoại không gọi ké được shell.
  - Khuyến nghị có công tắc "Hỏi xác nhận trước khi AI chạy lệnh nguy hiểm" (hoặc chế độ Auto-approve cho AI trong Settings).

---

## 5. Danh sách module & file từ `ref-antigem` nên tái sử dụng

Đường dẫn gốc: `/workspace/openmausbot-apk/ref-antigem/`

| File / Module | Tái sử dụng như thế nào | Người nhận |
|---|---|---|
| `termux-terminal-emulator-build/build.gradle.kts` + submodule `termux-terminal-emulator` | Bọc `libtermux.so` và `TerminalView`/`TerminalSession` vào project Gradle mới. | Agent 3 |
| `app/src/main/java/ai/antigem/data/local/TermuxRelocation.kt` | Copy gần như nguyên vẹn (đổi `RELEASE_PACKAGE` sang `ai.mausbot`). Dùng để vá bootstrap Termux + cài hook `apt/dpkg`. | Agent 3 |
| `app/src/main/java/ai/antigem/data/local/LocalEnvironmentManager.kt` (phần `getPrefixDir`, `resolveBootstrapUrls`, giải nén zip + `SYMLINKS.txt`) | Trích gọn phần tải/giải nén bootstrap (~250 dòng), bỏ toàn bộ phần Claude/OpenCode/Jarvis đặc thù của AntiGem. | Agent 3 |
| `app/src/main/java/ai/antigem/data/local/LocalTerminalManager.kt` (dòng 214–310) | Mẫu chuẩn tạo `TerminalSession` + map biến môi trường Termux + fallback `/system/bin/sh`. | Agent 3 |
| `app/src/main/java/ai/antigem/data/local/LocalTerminalBridge.kt` | Mẫu quản lý danh sách phiên PTY, gửi lệnh, gửi `CTRL+C`, đọc transcript đã lọc ANSI cho AI. | Agent 2 & 3 |
| `app/src/main/java/ai/antigem/data/local/TerminalExtraKeys.kt` | Thanh phím ảo 2 hàng (`ESC`, `CTRL`, `ALT`, mũi tên, `TAB`) để người dùng gõ terminal trên màn hình cảm ứng. | Agent 3 |
| `app/src/main/java/ai/antigem/data/remote/AndroidLocalBridgeServer.kt` (dòng 550–640) | Tham khảo schema 6 tool Terminal (`terminal_*`) cho cầu nối AI. | Agent 2 & 3 |
| `app/build.gradle.kts` (dòng 165–172) | Cấu hình `minSdk = 24`, `targetSdk = 28`, `abiFilters`. | Agent 3 & 4 |
