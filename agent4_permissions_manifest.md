# Kiểm soát Quyền Android & `AndroidManifest.xml` — OpenMausBot APK

Tài liệu chuẩn hóa quyền Android, cấu hình bảo mật mạng và checklist build/ký APK cho **OpenMausBot Android** (WebView + Terminal PTY/Termux kiểu AntiGem + AI Shell Bridge).

## 1. Môi trường build đã kiểm chứng trên máy

- **OS:** Debian 13 (trixie)
- **JDK:** OpenJDK 21 (`21.0.13.1`) — `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64` (đã cài sẵn `java`, `javac`, `keytool`)
- **Android SDK:** `/workspace/android-sdk`
  - Platforms: `android-34`, `android-36`
  - Build-Tools: `34.0.0`, `35.0.0` (`aapt2`, `zipalign`, `apksigner`)
  - NDK: `25.1.8937393`, `27.0.12077973`
- **Node / pnpm:** Node `v24.22.3`, npm `11.21.1`, pnpm `10.34.5`

## 2. Bảng kiểm soát quyền trong `AndroidManifest.xml`

| Nhóm | Quyền | Bắt buộc? | Mục đích & Lưu ý bảo mật |
|---|---|---|---|
| Mạng | `INTERNET`, `ACCESS_NETWORK_STATE` | Có | WebView kết nối server OpenMausBot nội bộ (`127.0.0.1`) hoặc remote, AI gọi API LLM, Termux `pkg`/`npm` tải gói. |
| Chạy nền | `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `FOREGROUND_SERVICE_DATA_SYNC`, `WAKE_LOCK`, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `POST_NOTIFICATIONS` | Có | Giữ tiến trình Terminal PTY, Node server và AI Shell Bridge sống khi thu nhỏ app (bắt buộc khai báo `foregroundServiceType` trên Android 14/15+). |
| Lưu trữ | `READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`), `WRITE_EXTERNAL_STORAGE` (`maxSdkVersion="32"`), `MANAGE_EXTERNAL_STORAGE` | Có | Cho phép AI và Terminal đọc/ghi thư mục dự án trên `/sdcard` (Android 11+ mở màn hình Settings cấp All Files Access). |
| Bảo vệ Shell nội bộ | Custom `<permission android:name="${applicationId}.permission.RUN_COMMAND" android:protectionLevel="signature" />` | Có | **Quan trọng:** Khóa mọi Intent/Service chạy lệnh shell ở mức `signature`, ngăn app bên thứ ba trên máy gọi lén ShellService. |
| Tùy chọn (khởi động / UX) | `VIBRATE`, `RECEIVE_BOOT_COMPLETED` | Tùy chọn | Phản hồi rung terminal, tự khôi phục dịch vụ nếu người dùng bật. |
| **Không cấp** | `WRITE_SECURE_SETTINGS`, `QUERY_ALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`, `REQUEST_INSTALL_PACKAGES` | Loại bỏ | Chỉ giữ quyền tối thiểu cần cho OpenMausBot + Shell, tránh cảnh báo Play Protect không cần thiết. |

## 3. Mẫu `AndroidManifest.xml` chuẩn (để @Agent 3 / @Grok Bot đối chiếu)

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <!-- Mạng & kết nối local/remote -->
    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

    <!-- Lưu trữ cho workspace & Terminal -->
    <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
    <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" tools:ignore="ScopedStorage" />

    <!-- Giữ Terminal PTY & Node server chạy ổn định dưới nền (Android 13-15) -->
    <uses-permission android:name="android.permission.WAKE_LOCK" />
    <uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.VIBRATE" />

    <!-- Quyền signature nội bộ bảo vệ ShellService (tham khảo AntiGem) -->
    <permission
        android:name="${applicationId}.permission.RUN_COMMAND"
        android:protectionLevel="signature" />
    <uses-permission android:name="${applicationId}.permission.RUN_COMMAND" />

    <application
        android:allowBackup="false"
        android:extractNativeLibs="true"
        android:largeHeap="true"
        android:usesCleartextTraffic="true"
        android:networkSecurityConfig="@xml/network_security_config"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:supportsRtl="true">

        <!-- MainActivity: exported="true", windowSoftInputMode="adjustResize" -->
        <!-- ShellService / TerminalService: exported="false", android:foregroundServiceType="specialUse|dataSync" -->
        <!-- Bắt buộc thêm <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Local AI terminal and shell bridge" /> cho Android 14+ -->
    </application>
</manifest>
```

> **Lưu ý quan trọng về Android 10+ & 15+:**
> 1. `android:extractNativeLibs="true"` (và `packaging { jniLibs { useLegacyPackaging = true } }` trong `app/build.gradle.kts`) giúp Android giải nén thư viện `.so` / binary thực thi từ `lib/arm64-v8a` ra filesystem để `execve()` chạy được trên Android 10+ (W^X / SELinux).
> 2. Mọi `Service` chạy shell (`ShellService`, `TerminalService`, `NodeServerService`) phải đặt `android:exported="false"` và HTTP bridge chỉ bind trên `127.0.0.1` kèm token ngẫu nhiên mỗi phiên.
> 3. Khi đóng gói APK bằng `zipalign -p -f 4` (đã tích hợp sẵn trong `build_apk.sh`), đảm bảo căn chỉnh trang bộ nhớ chuẩn cho Android 14/15.

## 4. Mẫu `res/xml/network_security_config.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <!-- Cho phép HTTP cục bộ tới Node server & AI Shell Bridge trên máy -->
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">127.0.0.1</domain>
        <domain includeSubdomains="false">localhost</domain>
    </domain-config>
    <!-- Cho phép kết nối tới server OpenMausBot LAN/custom nếu người dùng cấu hình -->
    <base-config cleartextTrafficPermitted="true">
        <trust-anchors>
            <certificates src="system" />
        </trust-anchors>
    </base-config>
</network-security-config>
```

## 5. Checklist trước khi phát hành APK

- [ ] `ShellService` và các receiver nội bộ đều `android:exported="false"`.
- [ ] Bridge HTTP chỉ lắng nghe `127.0.0.1` (không mở `0.0.0.0`) và kiểm tra header `X-OpenMausBot-Token`.
- [ ] `targetSdk <= 34` hoặc đã khai báo đủ `foregroundServiceType` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` nếu `targetSdk >= 34`.
- [ ] Kiểm chứng chữ ký bằng `apksigner verify --verbose` (đạt cả v2 và v3).
- [ ] Không commit file `.jks` / mật khẩu keystore lên GitHub (đã loại trừ trong `.gitignore`).
