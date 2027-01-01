#!/bin/sh
# 手动编译（无 Gradle daemon 时）：aapt2 → javac → d8 → zipalign → apksigner
# 依赖：JDK 17、Android SDK platform 34 / build-tools 34.0.0、app/libs 下 Shizuku jar
set -e
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-$HOME/workspace/tools/jdk17}"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="${ANDROID_SDK:-$HOME/workspace/tools/android-sdk}"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KEYSTORE="${DEBUG_KEYSTORE:-$HOME/workspace/tools/debug.keystore}"
OUT="build/manual"
VERSION_CODE=7
VERSION_NAME="1.6.0"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

"$BT/aapt2" compile --dir app/src/main/res -o "$OUT/compiled.zip"
# aapt2 要求 manifest 带 package 属性（AGP 用 namespace 代替），生成临时副本注入
sed 's|<manifest xmlns:android="http://schemas.android.com/apk/res/android">|<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.fgsy472.panicuninstall">|' \
    app/src/main/AndroidManifest.xml > "$OUT/AndroidManifest.xml"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$ANDROID_JAR" \
    --manifest "$OUT/AndroidManifest.xml" \
    --custom-package com.fgsy472.panicuninstall \
    --min-sdk-version 26 --target-sdk-version 34 \
    --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
    --java "$OUT/gen" "$OUT/compiled.zip"

CP="$ANDROID_JAR"
for jar in app/libs/*.jar; do CP="$CP:$jar"; done
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 \
    -cp "$CP" -d "$OUT/classes" @"$OUT/sources.txt"

# shellcheck disable=SC2046
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output "$OUT/dex" \
    $(find "$OUT/classes" -name '*.class') app/libs/*.jar

cd "$OUT/dex" && zip -q ../unsigned.apk classes.dex && cd ../../..
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --out release/PanicUninstall.apk "$OUT/aligned.apk"
echo "Built release/PanicUninstall.apk"
