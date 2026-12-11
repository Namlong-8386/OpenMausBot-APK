#!/usr/bin/env bash
set -euo pipefail

# ==============================================================================
# OpenMausBot Android APK Build & Sign Script
# Hỗ trợ: build debug/release, tùy chọn build web OpenMausBot, zipalign,
# tự tạo dev keystore (nếu chưa có) và ký/kiểm chứng APK bằng apksigner.
# ==============================================================================

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ANDROID_DIR="${ANDROID_DIR:-$ROOT_DIR/android-app}"
WEB_SRC_DIR="${WEB_SRC_DIR:-/workspace/OpenMausBot}"
OUT_DIR="${OUT_DIR:-$ROOT_DIR/dist}"
SIGNING_DIR="${SIGNING_DIR:-$ROOT_DIR/signing}"

BUILD_TYPE="release"
BUILD_WEB=0
SKIP_VERIFY=0
CLEAN_BUILD=0

# Signing defaults (ưu tiên biến môi trường cho CI/CD)
KEYSTORE_PATH="${OPENMAUSBOT_KEYSTORE:-$SIGNING_DIR/openmausbot-release.jks}"
KEYSTORE_PASS="${OPENMAUSBOT_KEYSTORE_PASS:-openmausbot123}"
KEY_ALIAS="${OPENMAUSBOT_KEY_ALIAS:-openmausbot}"
KEY_PASS="${OPENMAUSBOT_KEY_PASS:-$KEYSTORE_PASS}"

usage() {
  cat <<USAGE
Cách dùng: $0 [tùy chọn]
  --release        Build bản Release đã căn chỉnh & ký APK (mặc định)
  --debug          Build bản Debug APK
  --build-web      Build lại frontend OpenMausBot (vite build) và chép vào assets/web
  --clean          Chạy ./gradlew clean trước khi build
  --out <dir>      Thư mục xuất file APK (mặc định: $OUT_DIR)
  --skip-verify    Bỏ qua bước apksigner verify
  -h, --help       Hiển thị hướng dẫn này

Biến môi trường ký APK (tùy chọn):
  OPENMAUSBOT_KEYSTORE, OPENMAUSBOT_KEYSTORE_PASS,
  OPENMAUSBOT_KEY_ALIAS, OPENMAUSBOT_KEY_PASS
USAGE
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --release) BUILD_TYPE="release"; shift ;;
    --debug) BUILD_TYPE="debug"; shift ;;
    --build-web) BUILD_WEB=1; shift ;;
    --clean) CLEAN_BUILD=1; shift ;;
    --out) OUT_DIR="$2"; shift 2 ;;
    --skip-verify) SKIP_VERIFY=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "[LỖI] Tham số không hợp lệ: $1" >&2; usage; exit 1 ;;
  esac
done

log() { echo -e "\033[1;36m[build_apk]\033[0m $*"; }
err() { echo -e "\033[1;31m[LỖI]\033[0m $*" >&2; exit 1; }

# 1. Thiết lập JAVA_HOME
if [[ -z "${JAVA_HOME:-}" ]]; then
  for cand in \
    /usr/lib/jvm/java-21-openjdk-amd64 \
    /usr/lib/jvm/java-17-openjdk-amd64 \
    /usr/lib/jvm/default-java; do
    if [[ -x "$cand/bin/java" ]]; then
      export JAVA_HOME="$cand"
      break
    fi
  done
fi
command -v java >/dev/null 2>&1 || err "Không tìm thấy Java (JDK 17/21). Hãy cài openjdk-21-jdk-headless."
log "Java: $(java -version 2>&1 | head -n 1)"

# 2. Thiết lập ANDROID_HOME / ANDROID_SDK_ROOT
if [[ -z "${ANDROID_HOME:-}" ]]; then
  for cand in /workspace/android-sdk "$HOME/Android/Sdk" /usr/local/lib/android/sdk; do
    if [[ -d "$cand" ]]; then
      export ANDROID_HOME="$cand"
      break
    fi
  done
fi
[[ -n "${ANDROID_HOME:-}" && -d "$ANDROID_HOME" ]] || err "Không tìm thấy Android SDK (ANDROID_HOME)."
export ANDROID_SDK_ROOT="$ANDROID_HOME"
log "Android SDK: $ANDROID_HOME"

# Tìm build-tools mới nhất có apksigner & zipalign
BUILD_TOOLS_DIR="$(ls -1d "$ANDROID_HOME"/build-tools/* 2>/dev/null | sort -V | tail -n 1 || true)"
[[ -n "$BUILD_TOOLS_DIR" && -x "$BUILD_TOOLS_DIR/apksigner" ]] || err "Không tìm thấy build-tools/apksigner trong $ANDROID_HOME."
ZIPALIGN="$BUILD_TOOLS_DIR/zipalign"
APKSIGNER="$BUILD_TOOLS_DIR/apksigner"
log "Build-Tools: $(basename "$BUILD_TOOLS_DIR")"

# Kiểm tra thư mục android-app
[[ -d "$ANDROID_DIR" ]] || err "Chưa tìm thấy dự án Android tại $ANDROID_DIR."

# 3. Tùy chọn build web OpenMausBot và copy vào assets/web
if [[ "$BUILD_WEB" -eq 1 ]]; then
  [[ -d "$WEB_SRC_DIR" ]] || err "Không tìm thấy mã nguồn web tại $WEB_SRC_DIR."
  log "Đang build web frontend từ $WEB_SRC_DIR..."
  (
    cd "$WEB_SRC_DIR"
    if command -v pnpm >/dev/null 2>&1; then
      pnpm exec vite build
    else
      npx vite build
    fi
  )
  ASSETS_WEB="$ANDROID_DIR/app/src/main/assets/web"
  mkdir -p "$ASSETS_WEB"
  rm -rf "${ASSETS_WEB:?}/"*
  if [[ -d "$WEB_SRC_DIR/dist" ]]; then
    cp -r "$WEB_SRC_DIR/dist/"* "$ASSETS_WEB/"
    log "Đã sao chép bundle web vào $ASSETS_WEB"
  else
    err "Không tìm thấy thư mục dist/ sau khi chạy vite build."
  fi
fi

# 4. Đảm bảo local.properties trỏ đúng sdk.dir
if [[ ! -f "$ANDROID_DIR/local.properties" ]] || ! grep -q '^sdk.dir=' "$ANDROID_DIR/local.properties"; then
  echo "sdk.dir=$ANDROID_HOME" > "$ANDROID_DIR/local.properties"
  log "Đã tạo $ANDROID_DIR/local.properties"
fi

# 5. Đảm bảo có keystore cho bản release
if [[ "$BUILD_TYPE" == "release" && ! -f "$KEYSTORE_PATH" ]]; then
  mkdir -p "$(dirname "$KEYSTORE_PATH")"
  log "Chưa có keystore, đang tạo keystore tự ký tại $KEYSTORE_PATH..."
  keytool -genkeypair -v \
    -keystore "$KEYSTORE_PATH" \
    -storetype PKCS12 \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -alias "$KEY_ALIAS" \
    -storepass "$KEYSTORE_PASS" \
    -keypass "$KEY_PASS" \
    -dname "CN=OpenMausBot Android, OU=Mobile, O=OpenMausBot, L=HCM, ST=HCM, C=VN" \
    >/dev/null 2>&1
fi

# 6. Chạy Gradle build
GRADLE_CMD="./gradlew"
if [[ -x "$ANDROID_DIR/gradlew" ]]; then
  chmod +x "$ANDROID_DIR/gradlew"
elif command -v gradle >/dev/null 2>&1; then
  GRADLE_CMD="gradle"
else
  err "Không tìm thấy $ANDROID_DIR/gradlew hoặc lệnh gradle."
fi

TASK="assembleRelease"
[[ "$BUILD_TYPE" == "debug" ]] && TASK="assembleDebug"

log "Đang chạy Gradle task: $TASK ..."
(
  cd "$ANDROID_DIR"
  if [[ "$CLEAN_BUILD" -eq 1 ]]; then
    "$GRADLE_CMD" clean "$TASK" --no-daemon --stacktrace
  else
    "$GRADLE_CMD" "$TASK" --no-daemon --stacktrace
  fi
)

# 7. Tìm file APK đầu ra
APK_SEARCH_DIR="$ANDROID_DIR/app/build/outputs/apk/$BUILD_TYPE"
RAW_APK="$(find "$APK_SEARCH_DIR" -maxdepth 2 -name '*.apk' | head -n 1 || true)"
[[ -n "$RAW_APK" && -f "$RAW_APK" ]] || err "Không tìm thấy file APK trong $APK_SEARCH_DIR."
log "APK gốc từ Gradle: $RAW_APK"

mkdir -p "$OUT_DIR"
VERSION_NAME="$(grep -Eo 'versionName\s*=?\s*"[^"]+"' "$ANDROID_DIR/app/build.gradle.kts" "$ANDROID_DIR/app/build.gradle" 2>/dev/null | head -n 1 | sed -E 's/.*"([^"]+)".*/\1/' || true)"
VERSION_NAME="${VERSION_NAME:-1.0.0}"
FINAL_APK="$OUT_DIR/OpenMausBot-v${VERSION_NAME}-${BUILD_TYPE}.apk"

if [[ "$BUILD_TYPE" == "release" ]]; then
  ALIGNED_APK="$OUT_DIR/.aligned-tmp.apk"
  log "Đang zipalign (4-byte, page-aligned -p)..."
  "$ZIPALIGN" -p -f 4 "$RAW_APK" "$ALIGNED_APK"

  log "Đang ký APK bằng apksigner (v1 + v2 + v3)..."
  "$APKSIGNER" sign \
    --ks "$KEYSTORE_PATH" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$KEYSTORE_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --v1-signing-enabled true \
    --v2-signing-enabled true \
    --v3-signing-enabled true \
    --out "$FINAL_APK" \
    "$ALIGNED_APK"
  rm -f "$ALIGNED_APK" "${FINAL_APK}.idsig"
else
  cp -f "$RAW_APK" "$FINAL_APK"
fi

# 8. Kiểm chứng chữ ký & xuất SHA256
if [[ "$SKIP_VERIFY" -eq 0 ]]; then
  log "Đang kiểm chứng chữ ký APK..."
  "$APKSIGNER" verify --print-certs "$FINAL_APK"
fi

(
  cd "$OUT_DIR"
  sha256sum "$(basename "$FINAL_APK")" > SHA256SUMS.txt
)

APK_SIZE="$(du -h "$FINAL_APK" | awk '{print $1}')"
log "HOÀN TẤT! File APK: $FINAL_APK ($APK_SIZE)"
log "SHA256: $(cat "$OUT_DIR/SHA256SUMS.txt")"
