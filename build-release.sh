#!/usr/bin/env bash
#
# Automated zero-prompt release build script for AntiGem Pet Standalone.
#
# - Automatically verifies/installs missing build prerequisites (JDK, Android SDK
#   command-line tools, platform-tools, build-tools, platform API 36, Gradle wrapper).
# - Always reuses the single persistent keystore (my-upload-key.jks) at the repo root
#   (creates it once if absent, never deletes or overwrites it).
# - Builds, signs, and verifies a single release APK and copies it to the repo root
#   as ./antigem-pet-release.apk (removing any older root *.apk so only ONE signed
#   release APK exists at root).
#
set -euo pipefail

is_termux_android() {
  [[ "$(uname -o 2>/dev/null || true)" == "Android" || -n "${TERMUX_VERSION:-}" || -d "/data/user/0/ai.antigem/files/usr" ]]
}

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if is_termux_android; then
  TOOLS_DIR="${TOOLS_DIR:-$HOME/.shakpets-build-tools}"
else
  TOOLS_DIR="${TOOLS_DIR:-$ROOT_DIR/.build-tools}"
fi
KEYSTORE_FILE="${KEYSTORE_PATH:-$ROOT_DIR/my-upload-key.jks}"
KEY_ALIAS="upload"
# Persistent non-interactive release signing password (can be overridden via env vars).
STORE_PASS="${STORE_PASSWORD:-AntiGemPetReleaseKey2026!}"
KEY_PASS="${KEY_PASSWORD:-$STORE_PASS}"
FINAL_APK_NAME="antigem-pet-release.apk"
FINAL_APK_PATH="$ROOT_DIR/$FINAL_APK_NAME"

log() { printf '[build-release] %s\n' "$*"; }
die() { printf '[build-release] ERROR: %s\n' "$*" >&2; exit 1; }

need_downloader() {
  if command -v curl >/dev/null 2>&1; then
    echo "curl"
  elif command -v wget >/dev/null 2>&1; then
    echo "wget"
  else
    die "Neither curl nor wget is installed to download missing build tools."
  fi
}

download_file() {
  local url="$1"
  local dest="$2"
  mkdir -p "$(dirname "$dest")"
  local dl
  dl="$(need_downloader)"
  log "Downloading $url ..."
  if [[ "$dl" == "curl" ]]; then
    curl -fL --retry 3 --retry-delay 2 -o "$dest" "$url"
  else
    wget -q --tries=3 -O "$dest" "$url"
  fi
}

# 1. Ensure Java (JDK 17+) and keytool are available
ensure_java() {
  if command -v java >/dev/null 2>&1 && command -v keytool >/dev/null 2>&1; then
    return 0
  fi

  if is_termux_android; then
    die "JDK 17+ (java/keytool) not found on Termux/Android. Please install 'openjdk-17' (e.g. pkg install openjdk-17) and re-run."
  fi

  # Check common system JVM paths
  for candidate in /usr/lib/jvm/java-21-* /usr/lib/jvm/java-17-* /usr/lib/jvm/default-java "$TOOLS_DIR"/jdk/jdk-*; do
    if [[ -x "$candidate/bin/java" && -x "$candidate/bin/keytool" ]]; then
      export JAVA_HOME="$candidate"
      export PATH="$JAVA_HOME/bin:$PATH"
      return 0
    fi
  done

  # Auto-download portable Temurin JDK 17 on Linux
  local os arch api_arch tarball url
  os="$(uname -s | tr '[:upper:]' '[:lower:]')"
  arch="$(uname -m)"
  case "$arch" in
    x86_64|amd64) api_arch="x64" ;;
    aarch64|arm64) api_arch="aarch64" ;;
    *) die "Unsupported CPU architecture for automatic JDK download: $arch" ;;
  esac
  [[ "$os" == "linux" ]] || die "Java/keytool not found on $os. Please install JDK 17+."

  log "JDK not found. Automatically downloading Eclipse Temurin JDK 17 ($api_arch)..."
  mkdir -p "$TOOLS_DIR/jdk"
  tarball="$TOOLS_DIR/temurin-jdk17.tar.gz"
  url="https://api.adoptium.net/v3/binary/latest/17/ga/linux/${api_arch}/jdk/hotspot/normal/eclipse"
  download_file "$url" "$tarball"
  tar -xzf "$tarball" -C "$TOOLS_DIR/jdk"
  rm -f "$tarball"

  local extracted
  extracted="$(find "$TOOLS_DIR/jdk" -maxdepth 1 -mindepth 1 -type d | head -n 1)"
  [[ -x "$extracted/bin/java" ]] || die "Failed to extract JDK 17."
  export JAVA_HOME="$extracted"
  export PATH="$JAVA_HOME/bin:$PATH"
  log "Installed portable JDK at $JAVA_HOME"
}

# 2. Ensure Android SDK (platform API 36 / 36.1 and build-tools 36.0.0)
ensure_android_sdk() {
  local sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
  if [[ -z "$sdk" ]]; then
    for candidate in /opt/android/sdk "$HOME/Android/Sdk" "$HOME/android-sdk" "$TOOLS_DIR/android-sdk"; do
      if [[ -d "$candidate" ]]; then
        sdk="$candidate"
        break
      fi
    done
  fi
  if [[ -z "$sdk" ]]; then
    sdk="$TOOLS_DIR/android-sdk"
  fi
  mkdir -p "$sdk"
  export ANDROID_SDK_ROOT="$sdk"
  export ANDROID_HOME="$sdk"

  # Check if required platform (android-36.1 or android-36) and build-tools are present
  local has_platform=0
  if [[ -d "$sdk/platforms/android-36.1" || -d "$sdk/platforms/android-36" ]]; then
    has_platform=1
  fi
  local has_build_tools=0
  if [[ -d "$sdk/build-tools/36.0.0" ]] || ls "$sdk/build-tools"/36.* >/dev/null 2>&1; then
    has_build_tools=1
  fi

  if [[ "$has_platform" -eq 1 && "$has_build_tools" -eq 1 ]]; then
    log "Using existing Android SDK at $sdk"
    return 0
  fi

  # Locate or download command-line tools
  local sdkmanager=""
  for cand in \
    "$sdk/cmdline-tools/latest/bin/sdkmanager" \
    "$sdk/cmdline-tools/bin/sdkmanager" \
    "$sdk/tools/bin/sdkmanager"; do
    if [[ -f "$cand" ]]; then
      chmod +x "$(dirname "$cand")"/* 2>/dev/null || true
      sdkmanager="$cand"
      break
    fi
  done

  if [[ -z "$sdkmanager" ]]; then
    log "Android cmdline-tools not found. Downloading automatically..."
    local os zip_name url tmp_zip
    os="$(uname -s | tr '[:upper:]' '[:lower:]')"
    case "$os" in
      linux) zip_name="commandlinetools-linux-11076708_latest.zip" ;;
      darwin) zip_name="commandlinetools-mac-11076708_latest.zip" ;;
      *) die "Unsupported OS for automatic Android SDK download: $os" ;;
    esac
    url="https://dl.google.com/android/repository/${zip_name}"
    tmp_zip="$TOOLS_DIR/$zip_name"
    download_file "$url" "$tmp_zip"
    mkdir -p "$sdk/cmdline-tools/tmp-extract"
    unzip -q -o "$tmp_zip" -d "$sdk/cmdline-tools/tmp-extract"
    rm -rf "$sdk/cmdline-tools/latest"
    mv "$sdk/cmdline-tools/tmp-extract/cmdline-tools" "$sdk/cmdline-tools/latest"
    rm -rf "$sdk/cmdline-tools/tmp-extract" "$tmp_zip"
    sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
    chmod +x "$sdk/cmdline-tools/latest/bin/"* 2>/dev/null || true
  fi

  log "Accepting Android SDK licenses and installing required SDK components..."
  yes | "$sdkmanager" --sdk_root="$sdk" --licenses >/dev/null 2>&1 || true
  if is_termux_android; then
    "$sdkmanager" --sdk_root="$sdk" "build-tools;36.0.0" "platforms;android-36"
  else
    "$sdkmanager" --sdk_root="$sdk" "platform-tools" "build-tools;36.0.0" "platforms;android-36"
  fi
  # Also attempt minor revision 36.1 if available in the channel
  "$sdkmanager" --sdk_root="$sdk" "platforms;android-36.1" >/dev/null 2>&1 || true
}

# 3. Ensure Gradle wrapper is present and executable
ensure_gradle() {
  if [[ -f "$ROOT_DIR/gradlew" ]]; then
    chmod +x "$ROOT_DIR/gradlew" 2>/dev/null || true
    GRADLE_CMD=(bash "$ROOT_DIR/gradlew")
    return 0
  fi

  if command -v gradle >/dev/null 2>&1; then
    GRADLE_CMD=(gradle)
    return 0
  fi

  # Download Gradle distribution automatically based on gradle-wrapper.properties
  local props="$ROOT_DIR/gradle/wrapper/gradle-wrapper.properties"
  local dist_url="https://services.gradle.org/distributions/gradle-9.1.0-bin.zip"
  if [[ -f "$props" ]]; then
    local parsed
    parsed="$(grep -E '^distributionUrl=' "$props" | head -n 1 | cut -d= -f2- | sed 's/\\:/:/g')"
    [[ -n "$parsed" ]] && dist_url="$parsed"
  fi

  local gradle_home="$TOOLS_DIR/gradle"
  local existing_bin
  existing_bin="$(find "$gradle_home" -maxdepth 3 -name gradle -type f 2>/dev/null | head -n 1 || true)"
  if [[ -n "$existing_bin" && -x "$existing_bin" ]]; then
    GRADLE_CMD="$existing_bin"
    return 0
  fi

  log "Gradle wrapper not found. Downloading Gradle from $dist_url ..."
  local tmp_zip="$TOOLS_DIR/gradle-dist.zip"
  download_file "$dist_url" "$tmp_zip"
  mkdir -p "$gradle_home"
  unzip -q -o "$tmp_zip" -d "$gradle_home"
  rm -f "$tmp_zip"
  existing_bin="$(find "$gradle_home" -maxdepth 3 -name gradle -type f | head -n 1)"
  [[ -n "$existing_bin" ]] || die "Failed to locate gradle binary after extraction."
  chmod +x "$existing_bin"
  GRADLE_CMD=("$existing_bin")
}

# 4. Ensure persistent release keystore exists (never delete or overwrite!)
ensure_keystore() {
  if [[ -f "$KEYSTORE_FILE" ]]; then
    log "Reusing persistent release keystore: $KEYSTORE_FILE"
    return 0
  fi

  log "Creating persistent release keystore at $KEYSTORE_FILE (alias: $KEY_ALIAS)..."
  keytool -genkeypair \
    -noprompt \
    -keystore "$KEYSTORE_FILE" \
    -storetype JKS \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 36500 \
    -storepass "$STORE_PASS" \
    -keypass "$KEY_PASS" \
    -dname "CN=AntiGem Pet Standalone, OU=Mobile, O=AntiGem Pet, L=Unknown, ST=Unknown, C=US"
  log "Created persistent keystore: $KEYSTORE_FILE"
}

# 5. Build signed release APK
build_release_apk() {
  export KEYSTORE_PATH="$KEYSTORE_FILE"
  export STORE_PASSWORD="$STORE_PASS"
  export KEY_PASSWORD="$KEY_PASS"

  local gradle_args=(--no-daemon :app:assembleRelease)
  if is_termux_android; then
    local native_aapt2
    native_aapt2="$(command -v aapt2 || true)"
    if [[ -z "$native_aapt2" ]]; then
      die "Native 'aapt2' not found on Termux/Android. Please install 'aapt2' (e.g. pkg install aapt2) and re-run."
    fi
    log "Using Termux native aapt2: $native_aapt2"
    gradle_args+=("-Pandroid.aapt2FromMavenOverride=$native_aapt2")
  fi

  log "Building signed release APK..."
  (cd "$ROOT_DIR" && "${GRADLE_CMD[@]}" "${gradle_args[@]}")

  local built_apk="$ROOT_DIR/app/build/outputs/apk/release/app-release.apk"
  [[ -f "$built_apk" ]] || die "Expected release APK not found at $built_apk"

  # Remove any stale root *.apk so there is ALWAYS only ONE single release APK at root
  find "$ROOT_DIR" -maxdepth 1 -type f -name '*.apk' -delete

  cp -f "$built_apk" "$FINAL_APK_PATH"
  log "Copied single signed release APK to: $FINAL_APK_PATH"
}

# 6. Verify APK signature
verify_apk() {
  local apksigner_bin=""
  if [[ -n "${ANDROID_SDK_ROOT:-}" && -d "$ANDROID_SDK_ROOT/build-tools" ]]; then
    apksigner_bin="$(find "$ANDROID_SDK_ROOT/build-tools" -maxdepth 2 -name apksigner -type f | sort -V | tail -n 1 || true)"
  fi

  if [[ -n "$apksigner_bin" && -f "$apksigner_bin" ]]; then
    chmod +x "$apksigner_bin" 2>/dev/null || true
    log "Verifying APK signature with $apksigner_bin ..."
    bash "$apksigner_bin" verify --print-certs "$FINAL_APK_PATH"
  elif command -v jarsigner >/dev/null 2>&1; then
    log "Verifying APK signature with jarsigner..."
    jarsigner -verify "$FINAL_APK_PATH"
  else
    log "Signature verifier tool not found; APK was signed by Gradle release signingConfig."
  fi

  local size_hr sha256
  size_hr="$(du -h "$FINAL_APK_PATH" | cut -f1)"
  if command -v sha256sum >/dev/null 2>&1; then
    sha256="$(sha256sum "$FINAL_APK_PATH" | awk '{print $1}')"
  elif command -v shasum >/dev/null 2>&1; then
    sha256="$(shasum -a 256 "$FINAL_APK_PATH" | awk '{print $1}')"
  else
    sha256="(unavailable)"
  fi

  log "SUCCESS: $FINAL_APK_PATH ($size_hr)"
  log "SHA-256: $sha256"
}

main() {
  ensure_java
  ensure_android_sdk
  ensure_gradle
  ensure_keystore
  build_release_apk
  verify_apk
}

main "$@"
