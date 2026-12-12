#!/bin/bash
# 입력을 셸에서 읽는 길(ADR-0037)의 실기 시험 도구를 짓는다. 배포물이 아니다.
# usage: tools/lab/input-bg/build.sh   → out/uidev (가상 키보드·마우스, 이 기계에서 정적 바이너리로)
#                                        out/adbkeeper.apk (무선 디버깅 지킴이) · out/inputprobe.jar (앱 대신 입력 문에 붙는 상대)
# 지킴이와 상대는 빌드 PC 에서 Gradle 없이 SDK 도구만으로 짓는다. 빌드 PC 는 tools/dev/unit-test.sh 와 같은 설정(~/.config/pocketop/build-host)이다.
# 상대는 앱의 소스(DoorAuth·InputDoor·InputWire)를 그대로 같이 컴파일한다: 문과 바이트 형식이 앱과 같다. 쓰는 법은 probe 의 InputProbe.java 머리.
# shellcheck disable=SC2029  # ssh 명령의 값은 일부러 이쪽에서 채운다
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
app=$here/../../../android/app/src/main/java/io/github/gjaku1031/pocketop
mkdir -p "$here/out"
if [ -e "$here/uidev.c" ]; then gcc -static -O2 -Wall -o "$here/out/uidev" "$here/uidev.c"; fi
BUILD_HOST='' BUILD_DISTRO=Ubuntu-24.04 BUILD_USER=runner
# shellcheck source=/dev/null
. "${POCKETOP_BUILD_HOST_FILE:-$HOME/.config/pocketop/build-host}"
in_wsl() { ssh -o ConnectTimeout=15 "$BUILD_HOST" "wsl -d $BUILD_DISTRO -u $BUILD_USER -- $*" < /dev/null; }
id=adbkeeper-$(date +%s)-$$
tmp=$(mktemp -d); trap 'rm -rf "$tmp"; in_wsl "rm -f $id.tgz $id.sh $id.apk $id.jar" > /dev/null 2>&1 || true' EXIT
mkdir -p "$tmp/src/keeper" "$tmp/src/probe"
cp -r "$here/keeper/AndroidManifest.xml" "$here/keeper/src" "$tmp/src/keeper/"
cp -r "$here/probe/src" "$tmp/src/probe/"
cp "$app/connectrace/DoorAuth.java" "$app/shellinput/InputDoor.java" "$app/shellinput/InputWire.java" "$tmp/src/probe/src/"
tar -C "$tmp/src" -czf "$tmp/$id.tgz" keeper probe
cat > "$tmp/$id.sh" <<EOS
#!/bin/bash
set -euo pipefail
win=\$PWD; d=\$(mktemp -d); trap 'rm -rf "\$d"' EXIT
tar -xzf "\$win/$id.tgz" -C "\$d"; cd "\$d"
JAVA_HOME=\$(ls -d ~/actions-runner*/_work/_tool/Java_Temurin-Hotspot_jdk/21*/x64 | sort -V | tail -1)
export JAVA_HOME PATH=\$JAVA_HOME/bin:\$PATH
sdk=/opt/android-sdk; bt=\$sdk/build-tools/37.0.0; jar=\$sdk/platforms/android-37.0/android.jar
# 지킴이 APK
cd keeper
\$bt/aapt2 link -o base.apk --manifest AndroidManifest.xml -I \$jar --min-sdk-version 30 --target-sdk-version 33 --version-code 1 --version-name lab --debug-mode
mkdir classes
\$JAVA_HOME/bin/javac -Xlint:-options -source 17 -target 17 -cp \$jar -d classes \$(find src -name '*.java')
\$JAVA_HOME/bin/java -cp \$bt/lib/d8.jar com.android.tools.r8.D8 --lib \$jar --min-api 30 --output . \$(find classes -name '*.class')
zip -q -j base.apk classes.dex
\$bt/zipalign -f 4 base.apk aligned.apk
\$bt/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --out "\$win/$id.apk" aligned.apk
# 상대: app_process 가 읽는 jar (classes.dex 하나)
cd ../probe
mkdir classes dex
\$JAVA_HOME/bin/javac -Xlint:-options -source 17 -target 17 -cp \$jar -d classes \$(find src -name '*.java')
\$JAVA_HOME/bin/java -cp \$bt/lib/d8.jar com.android.tools.r8.D8 --lib \$jar --min-api 30 --output dex \$(find classes -name '*.class')
zip -q -j "\$win/$id.jar" dex/classes.dex
echo built
EOS
scp -q "$tmp/$id.tgz" "$tmp/$id.sh" "$BUILD_HOST:"
in_wsl "bash $id.sh" 2>&1 | tr -d '\0'
scp -q "$BUILD_HOST:$id.apk" "$here/out/adbkeeper.apk"
scp -q "$BUILD_HOST:$id.jar" "$here/out/inputprobe.jar"
ls -la "$here/out"
