#!/bin/sh
# 构建 EtaLight Xposed 模块
# 关键：Xposed API 只做编译期桩，绝不打进 APK，否则模块类加载会命中自带的假接口
set -e
SDK=/opt/android-sdk
BT=$SDK/build-tools/36.0.0
AJ=$SDK/platforms/android-37.0/android.jar
AAPT2=/opt/aapt2-wrapper
ZIPALIGN=/usr/bin/zipalign
APKSIGNER=/usr/bin/apksigner
cd /workspace/lightenhance

rm -rf build
mkdir -p build/stub build/classes build/dex

echo "[1/5] 编译 Xposed API 桩（仅作 classpath）"
javac -source 8 -target 8 -nowarn -classpath "$AJ" -d build/stub \
    $(find stub -name '*.java')

echo "[2/5] 编译模块本体"
javac -source 8 -target 8 -nowarn -classpath "$AJ:build/stub" -d build/classes \
    $(find src -name '*.java')

echo "[3/5] d8（只打包模块自己的类）"
$BT/d8 --lib "$AJ" --min-api 29 --release \
    --output build/dex $(find build/classes -name '*.class')

echo "[4/5] aapt2 link + 打包"
$AAPT2 link -o build/base.apk --manifest AndroidManifest.xml -I "$AJ" \
    --min-sdk-version 29 --target-sdk-version 29
zip -q -0 -j build/base.apk build/dex/classes.dex
zip -q -r build/base.apk assets
$ZIPALIGN -f 4 build/base.apk build/aligned.apk

echo "[5/5] 签名"
if [ ! -f ks.jks ]; then
    keytool -genkeypair -keystore ks.jks -alias k -storepass android -keypass android \
        -dname "CN=EtaLight" -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
$APKSIGNER sign --ks ks.jks --ks-pass pass:android --key-pass pass:android \
    --out build/etalight.apk build/aligned.apk
echo "OK: /workspace/lightenhance/build/etalight.apk  dex=$(stat -c %s build/dex/classes.dex) bytes"
