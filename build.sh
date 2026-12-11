#!/bin/bash
# 构建「手机飞连代理」APK（纯命令行，无需 Gradle / Android Studio）
# 依赖: JDK 17、Android SDK (platforms;android-34, build-tools;34.0.0)
# 用法:
#   ./build.sh             构建 APK → build/phone-proxy.apk
#   ./build.sh --install   构建并用 adb 安装到手机
set -euo pipefail

PROJ="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [ -z "$SDK" ]; then
  echo "请设置 ANDROID_SDK_ROOT 或 ANDROID_HOME 指向 Android SDK。" >&2
  exit 1
fi
BT="$SDK/build-tools/34.0.0"
PLATFORM="$SDK/platforms/android-34/android.jar"
if [ -n "${JAVA_HOME:-}" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

for tool in javac java keytool; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "缺少 $tool，请安装 JDK 17 并配置 JAVA_HOME 或 PATH。" >&2
    exit 1
  fi
done

for f in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$PLATFORM"; do
  if [ ! -e "$f" ]; then
    echo "缺少: $f" >&2
    echo "请安装 JDK 17，并使用 sdkmanager 安装 platforms;android-34 和 build-tools;34.0.0。" >&2
    exit 1
  fi
done

OUT="$PROJ/build"
rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex"

echo "→ aapt2 (图标资源)"
"$BT/aapt2" compile --dir "$PROJ/res" -o "$OUT/resources.zip"
"$BT/aapt2" link -o "$OUT/base.apk" -I "$PLATFORM" \
  --manifest "$PROJ/AndroidManifest.xml" -A "$PROJ/assets" \
  --java "$OUT/generated" "$OUT/resources.zip"

echo "→ javac"
# 显式保留参数名称，兼容新版 javac 与 build-tools 34 的 D8。
javac -parameters -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$PLATFORM" -d "$OUT/classes" \
  $(find "$PROJ/src" "$OUT/generated" -name '*.java')

echo "→ d8 (classes.dex)"
"$BT/d8" --min-api 26 --lib "$PLATFORM" --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

echo "→ 打包 classes.dex"
(cd "$OUT/dex" && zip -q -j "$OUT/base.apk" classes.dex)

echo "→ zipalign"
"$BT/zipalign" -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

KS="${PHONEPROXY_KEYSTORE:-$HOME/.phoneproxy/phoneproxy.keystore}"
if [ ! -f "$KS" ]; then
  echo "→ 生成签名密钥 $KS"
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -alias app \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass android -keypass android \
    -dname "CN=PhoneProxy" >/dev/null 2>&1
fi

echo "→ apksigner"
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/phone-proxy.apk" "$OUT/aligned.apk"

echo "APK → $OUT/phone-proxy.apk"

if [ "${1:-}" = "--install" ]; then
  if [ -x "$SDK/platform-tools/adb" ]; then
    "$SDK/platform-tools/adb" install -r "$OUT/phone-proxy.apk"
  else
    adb install -r "$OUT/phone-proxy.apk"
  fi
fi
