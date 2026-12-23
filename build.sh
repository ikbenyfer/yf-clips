#!/bin/bash
# Builds YF-Clips.apk with the Android tools that came with Unity. No Gradle or downloads needed.
set -e
cd "$(dirname "$0")"
A="/c/Program Files/Unity/Hub/Editor/6000.3.30f1/Editor/Data/PlaybackEngines/AndroidPlayer"
T="$A/SDK/build-tools/36.0.0"; J="$A/OpenJDK/bin"; P="$(cygpath -m "$A/SDK/platforms/android-34/android.jar")"
export JAVA_HOME="$(cygpath -w "$A/OpenJDK")"
rm -rf build; mkdir -p build/{classes,test,dex}
# The core tests run alongside the build; a failing test still fails the build.
( "$J/javac" -encoding UTF-8 -d build/test src/com/yf/clips/{SampleRing,Combo,AdbKey,Spake2,TopPlan,Highlight}.java test/CoreTest.java
  "$J/java" -cp build/test com.yf.clips.CoreTest ) > build/test.log 2>&1 & TESTS=$!
"$T/aapt2" compile --dir res -o build/res.zip
"$T/aapt2" link -o build/base.apk -I "$P" --manifest AndroidManifest.xml --java build/gen \
  --min-sdk-version 32 --target-sdk-version 34 --version-code "${VERSION:-1}" --version-name "1.0.${VERSION:-1}" build/res.zip
"$J/javac" -encoding UTF-8 -Xlint:-options -Xlint:-deprecation -source 11 -target 11 -classpath "$P" -d build/classes $(find src build/gen -name '*.java')
"$J/jar" cf build/classes.jar -C build/classes .
"$J/java" -cp "$(cygpath -m "$T/lib/d8.jar")" com.android.tools.r8.D8 --release --min-api 32 --lib "$P" --output build/dex build/classes.jar
cp build/base.apk build/raw.apk
"$J/jar" uf build/raw.apk -C build/dex classes.dex
# Not through aapt2 -A: on Windows that writes backslashes into the names, which Android cannot find.
"$J/jar" uf build/raw.apk lib assets
"$T/zipalign" -f 4 build/raw.apk build/aligned.apk
wait $TESTS || { cat build/test.log; echo "TESTS FAILED"; exit 1; }
echo "$(grep -c "^ok" build/test.log) tests ok"
# Keep this key: updates only install over the old version with the same one.
[ -f yfclips.keystore ] || "$J/keytool" -genkeypair -keystore yfclips.keystore -storepass android -keypass android -alias yf \
  -dname "CN=YF Clips" -keyalg RSA -keysize 2048 -validity 10000
"$J/java" -jar "$(cygpath -m "$T/lib/apksigner.jar")" sign --ks yfclips.keystore --ks-pass pass:android --out YF-Clips.apk build/aligned.apk
"$J/java" -jar "$(cygpath -m "$T/lib/apksigner.jar")" verify --print-certs YF-Clips.apk | head -1
"$T/aapt2" dump badging YF-Clips.apk | grep -E "^package|launchable"
ls -l YF-Clips.apk
