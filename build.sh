#!/data/data/ai.antigem/files/usr/bin/bash
set -e
cd "$(dirname "$0")"
AJAR=sdk/android.jar
OUT=build
rm -rf "$OUT" gen
mkdir -p "$OUT" gen

echo "[1/6] resources"
aapt2 compile --dir res -o "$OUT/res.zip"
aapt2 link -o "$OUT/base.apk" -I "$AJAR" --manifest AndroidManifest.xml \
    -R "$OUT/res.zip" -A assets --java gen --min-sdk-version 26 --target-sdk-version 34

echo "[2/6] javac"
javac -nowarn -source 8 -target 8 -cp "$AJAR" \
    -d "$OUT/classes" $(find src gen -name '*.java')

echo "[3/6] d8"
mkdir -p "$OUT/dex"
d8 --lib "$AJAR" --min-api 26 --output "$OUT/dex" \
    $(find "$OUT/classes" -name '*.class')

echo "[4/6] package"
python3 - "$OUT" <<'PY'
import os, sys, zipfile, shutil
out = sys.argv[1]
src = os.path.join(out, "base.apk")
dst = os.path.join(out, "unsigned.apk")
shutil.copyfile(src, dst)
with zipfile.ZipFile(dst, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(os.path.join(out, "dex", "classes.dex"), "classes.dex")
    z.write("lib/arm64-v8a/libstockfish.so", "lib/arm64-v8a/libstockfish.so")
print("apk", os.path.getsize(dst))
PY

echo "[5/6] sign"
if [ ! -f key.jks ]; then
  keytool -genkeypair -keystore key.jks -alias bot -keyalg RSA -keysize 2048 \
      -validity 10000 -storepass chessbot -keypass chessbot \
      -dname "CN=ChessBot, O=AntiGem" >/dev/null 2>&1
fi
apksigner sign --ks key.jks --ks-pass pass:chessbot --key-pass pass:chessbot \
    --out ChessBot.apk "$OUT/unsigned.apk"
echo "[6/6] done"
ls -l ChessBot.apk
