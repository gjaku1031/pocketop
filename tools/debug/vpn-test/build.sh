#!/bin/bash
# 시험용 VPN 앱을 짓는다. 폰의 VPN 이 다른 앱(과 avf 판의 우분투)에 걸리는지, 계정이 필요한 VPN 앱 없이 보려고 쓴다. 판에는 들어가지 않는다.
# usage: tools/debug/vpn-test/build.sh [낼 APK]     기본 /tmp/vpn-test.apk. ANDROID_HOME 과 JDK 17 이상이 있어야 한다
# 폰에서:
#   adb install -r vpn-test.apk
#   adb shell appops set com.example.vpntest ACTIVATE_VPN allow          허용 창 없이. 안 되면 폰에서 누른다
#   adb shell am start -n com.example.vpntest/.Main                     켠다: 198.51.100.0/24 와 vpn.example.com 만 이 VPN 으로 간다
#     --ez all true        모든 주소를 맡는다 (어디로 걸어도 이 VPN 이 답한다)
#     --ez free6 true      IPv6 를 막지 않고 이 VPN 밖으로 보낸다 (없으면 안드로이드가 막는다)
#     --es skip <앱 이름>   그 앱을 이 VPN 에서 뺀다
#     --ez on false        끈다
#   curl http://198.51.100.7/ · curl http://vpn.example.com/            걸렸으면 "through the test VPN: …", 아니면 시간 초과나 이름을 찾지 못함
#   adb logcat -s VpnTest                                                온 패킷
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=$(realpath -m "${1:-/tmp/vpn-test.apk}")
: "${ANDROID_HOME:?ANDROID_HOME 이 필요하다}"
last() { find "$ANDROID_HOME/$1" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1; }
tools=$(last build-tools); jar=$(last platforms)/android.jar
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
"$tools/aapt2" link -o "$work/a.apk" -I "$jar" --manifest "$here/AndroidManifest.xml" --version-code 1 --version-name 1 --min-sdk-version 30 --target-sdk-version 34
javac -encoding UTF-8 -nowarn -source 11 -target 11 -cp "$jar" -d "$work/classes" "$here"/*.java
mapfile -t classes < <(find "$work/classes" -name '*.class')
"$tools/d8" --min-api 30 --lib "$jar" --output "$work" "${classes[@]}"
(cd "$work" && python3 -I -c 'import zipfile; zipfile.ZipFile("a.apk", "a").write("classes.dex")')
"$tools/zipalign" -f 4 "$work/a.apk" "$work/b.apk"
keytool -genkeypair -keystore "$work/key" -storepass android -alias t -keyalg RSA -validity 10000 -dname CN=test 2> /dev/null
"$tools/apksigner" sign --ks "$work/key" --ks-pass pass:android --out "$out" "$work/b.apk"
echo "$out"
