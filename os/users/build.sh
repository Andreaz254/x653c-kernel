#!/bin/bash
# Build and sign the two-users module (for LSPosed). -> os/users/out/users.apk
# env: SDK, SIGNING (folder with console.p12 and password.txt), as os/console/build.sh
set -eo pipefail
cd "$(dirname "$0")"
SDK=${SDK:-$HOME/AppData/Local/Android/Sdk}; SIGNING=${SIGNING:-../../../x653c-os-signing}
BT=$SDK/build-tools/34.0.0; JAR=$SDK/platforms/android-34/android.jar
EXE=; BAT=; SEP=:
if [ -e "$BT/aapt2.exe" ]; then EXE=.exe; BAT=.bat; SEP=';'; w() { cygpath -m "$1"; }; else w() { echo "$1"; }; fi
rm -rf out/work; mkdir -p out/work/{stubs,classes,apk}
"$BT/aapt2$EXE" compile --dir res -o out/work/res.zip
"$BT/aapt2$EXE" link -o out/work/unsigned.apk -I "$(w "$JAR")" --manifest AndroidManifest.xml -A assets out/work/res.zip
B="$(w "$JAR")$SEP$(w "$BT/core-lambda-stubs.jar")"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$B" -d out/work/stubs $(find stubs -name '*.java')
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$B" -cp out/work/stubs -d out/work/classes $(find src -name '*.java')
(cd out/work/classes && jar cf ../app.jar .)
"$BT/d8$BAT" --release --min-api 28 --lib "$(w "$JAR")" --classpath out/work/stubs --output out/work/apk out/work/app.jar
(cd out/work/apk && jar uf ../unsigned.apk classes.dex)
"$BT/zipalign$EXE" -f 4 out/work/unsigned.apk out/work/aligned.apk
"$BT/apksigner$BAT" sign --ks "$(w "$SIGNING/console.p12")" --ks-pass "file:$(w "$SIGNING/password.txt")" --out out/users.apk out/work/aligned.apk
"$BT/aapt2$EXE" dump badging out/users.apk | head -3
