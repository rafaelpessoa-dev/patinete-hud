#!/usr/bin/env bash
# Build manual do APK do Patinete HUD (sem Gradle): aapt2 + javac + d8 + apksigner.
set -euo pipefail
cd "$(dirname "$0")"
[ -f "$HOME/workspace/android-tools/env.sh" ] && source "$HOME/workspace/android-tools/env.sh"
: "${ANDROID_HOME:?Defina ANDROID_HOME (Android SDK) e JAVA_HOME (JDK 17+) antes de compilar}"
unset http_proxy https_proxy HTTP_PROXY HTTPS_PROXY ALL_PROXY all_proxy || true

SDK="$ANDROID_HOME"
BT="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-35/android.jar"
OUT=build
rm -rf "$OUT"
mkdir -p "$OUT/res" "$OUT/classes" "$OUT/dex" "$OUT/gen"

# Keystore própria (gerada uma vez; necessária para updates instalarem por cima)
if [ ! -f patinete-hud.keystore ]; then
  PASS=$(head -c 24 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | head -c 24)
  printf '%s' "$PASS" > keystore-senha.txt
  chmod 600 keystore-senha.txt patinete-hud.keystore 2>/dev/null || true
  keytool -genkeypair -v -keystore patinete-hud.keystore -alias patinetehud \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$PASS" -keypass "$PASS" \
    -dname "CN=Patinete HUD, O=Patinete HUD, C=BR" >/dev/null
  chmod 600 patinete-hud.keystore
  echo "Keystore criada (senha em keystore-senha.txt, não compartilhar)."
fi
PASS=$(cat keystore-senha.txt)

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/app-unsigned.apk" -I "$JAR" \
  --manifest AndroidManifest.xml --java "$OUT/gen" -A assets "$OUT/res.zip"

javac -source 17 -target 17 -cp "$JAR" -d "$OUT/classes" \
  $(find src "$OUT/gen" -name '*.java')

"$BT/d8" --lib "$JAR" --min-api 26 --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cd "$OUT"
zip -q app-unsigned.apk -j dex/classes.dex
cd ..
"$BT/zipalign" -f 4 "$OUT/app-unsigned.apk" "$OUT/app-aligned.apk"
"$BT/apksigner" sign --ks patinete-hud.keystore --ks-pass "pass:$PASS" \
  --key-pass "pass:$PASS" --out patinete-hud.apk "$OUT/app-aligned.apk"
"$BT/apksigner" verify --print-certs patinete-hud.apk | head -5
"$BT/aapt2" dump badging patinete-hud.apk | head -8
ls -lh patinete-hud.apk
