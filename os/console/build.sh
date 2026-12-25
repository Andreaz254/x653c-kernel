#!/bin/bash
# Build and sign the console app with the Android SDK tools (no Gradle).
# usage: os/console/build.sh   -> os/console/out/console.apk
# env: SDK, SIGNING (folder with console.p12 and password.txt)
set -eo pipefail
cd "$(dirname "$0")"
SDK=${SDK:-$HOME/AppData/Local/Android/Sdk}
SIGNING=${SIGNING:-../../../x653c-os-signing}
BT=$SDK/build-tools/34.0.0
JAR=$SDK/platforms/android-34/android.jar
EXE=; BAT=; SEP=:
if [ -e "$BT/aapt2.exe" ]; then EXE=.exe; BAT=.bat; SEP=';'; w() { cygpath -m "$1"; }; else w() { echo "$1"; }; fi
V=0.118.0
mkdir -p libs; rm -rf out/work; mkdir -p out/work/{gen,classes,apk}
# Termux terminal libraries (Apache 2.0), pinned
while read -r sum name; do
  f=libs/$name-$V.aar
  [ -s "$f" ] || curl -fsSL -o "$f" "https://jitpack.io/com/termux/termux-app/$name/$V/$name-$V.aar"
  echo "$sum *$f" | sha256sum -c --quiet
  mkdir -p "out/work/$name"; (cd "out/work/$name" && jar xf "../../../$f")
done < libs.sha256
TV=out/work/terminal-view; TE=out/work/terminal-emulator
"$BT/aapt2$EXE" compile --dir res -o out/work/app.zip
"$BT/aapt2$EXE" compile --dir $TV/res -o out/work/view.zip
"$BT/aapt2$EXE" link -o out/work/base.apk -I "$(w "$JAR")" --manifest AndroidManifest.xml \
  -A assets --java out/work/gen --extra-packages com.termux.view --auto-add-overlay \
  -R out/work/view.zip out/work/app.zip
CP="$(w "$JAR")$SEP$TV/classes.jar$SEP$TE/classes.jar"
find src out/work/gen -name '*.java' > out/work/sources
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$(w "$JAR")$SEP$(w "$BT/core-lambda-stubs.jar")" -cp "$CP" -d out/work/classes @out/work/sources 2>&1 | grep -v "^warning\|^Note\|warnings$" || true
[ -e out/work/classes/os/makeli/console/MainActivity.class ]
(cd out/work/classes && jar cf ../app.jar .)
"$BT/d8$BAT" --release --min-api 26 --lib "$(w "$JAR")" --output out/work/apk out/work/app.jar $TV/classes.jar $TE/classes.jar
# armeabi-v7a is the phone; x86_64 is only for the emulator
for a in armeabi-v7a x86_64; do mkdir -p out/work/apk/lib/$a; cp $TE/jni/$a/*.so out/work/apk/lib/$a/; done
cp out/work/base.apk out/work/unsigned.apk
(cd out/work/apk && jar uf ../unsigned.apk classes.dex lib)
"$BT/zipalign$EXE" -f 4 out/work/unsigned.apk out/work/aligned.apk
"$BT/apksigner$BAT" sign --ks "$(w "$SIGNING/console.p12")" --ks-pass "file:$(w "$SIGNING/password.txt")" \
  --out out/console.apk out/work/aligned.apk
"$BT/apksigner$BAT" verify out/console.apk
ls -l out/console.apk
