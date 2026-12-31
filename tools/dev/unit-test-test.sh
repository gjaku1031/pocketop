#!/bin/bash
# unit-test.sh 의 시험: 가짜 ssh(= 그쪽 홈에서 바로 돌림)·scp 와 가짜 gradlew 로, 임시 저장소에서. usage: tools/dev/unit-test-test.sh
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
fail=0
eq() { if [[ $2 == "$3" ]]; then echo "ok   $1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$2" "$3"; fail=1; fi; }
has() { if grep -qF -- "$1" "$tmp/out"; then echo "ok   출력에 '$1'"; else echo "FAIL 출력에 '$1' 없음"; cat "$tmp/out"; fail=1; fi; }

mkdir -p "$tmp/bin" "$tmp/win" "$tmp/linux/actions-runner/_work/_tool/Java_Temurin-Hotspot_jdk/21.0.1/x64"
cat > "$tmp/bin/ssh" <<G
#!/bin/bash
[ -z "\${FAKE_OFF:-}" ] || exit 255
cd "$tmp/win"; read -ra w <<< "\${@: -1}"
[ "\${w[0]}" = wsl ] || exit 0
HOME="$tmp/linux" exec "\${w[@]:6}"   # wsl -d D -u U --
G
# shellcheck disable=SC2016  # 가짜 scp 안에서 풀린다
printf '#!/bin/bash\nshift; cp "${@:1:$#-1}" %q\n' "$tmp/win" > "$tmp/bin/scp"
mkdir -p "$tmp/repo/tools/dev" "$tmp/repo/android"
cp "$here/unit-test.sh" "$here/junit-failures.py" "$tmp/repo/tools/dev/"
# 가짜 gradlew: 인자와 보이는 파일을 찍는다. bad 파일이 있으면 실패한 시험 하나를 남기고 1
cat > "$tmp/repo/android/gradlew" <<'G'
#!/bin/bash
echo "폴더 $PWD"; printf '인자 <%s>\n' "$@"; ls
[ -e bad ] || exit 0
mkdir -p app/build/test-results/testHookDebugUnitTest
echo '<testsuite><testcase classname="a.B" name="c()"><failure message="m">왜 틀렸나</failure></testcase></testsuite>' > app/build/test-results/testHookDebugUnitTest/x.xml
exit 1
G
chmod +x "$tmp/bin"/* "$tmp/repo/android/gradlew"
(cd "$tmp/repo" && git init -q && echo /android/ignored > .gitignore && echo x > android/gone && git add -A \
  && rm android/gone && echo x > android/new && echo x > android/ignored)
echo BUILD_HOST=build-pc > "$tmp/conf"
run() { local r=0; PATH=$tmp/bin:$PATH POCKETOP_BUILD_HOST_FILE=${conf:-$tmp/conf} "$tmp/repo/tools/dev/unit-test.sh" "$@" > "$tmp/out" 2>&1 || r=$?; echo "$r"; }

eq "통과면 0" 0 "$(run --tests '*Foo Bar*')"
has "인자 <*Foo Bar*>"
has "인자 <:app:testHookDebugUnitTest>"
has "폴더 $tmp/linux/localbuild/"
eq "새 파일은 가고, 지운 것·무시하는 것은 안 간다" new "$(grep -xE 'new|gone|ignored' "$tmp/out")"
eq "끝나면 그쪽에 남기는 것 없음" "" "$(find "$tmp/win" "$tmp/linux/localbuild" -name 'pocketop-*')"
eq "--avf 면 avf 판" 0 "$(run --avf --tests '*Foo*')"
has "인자 <:app:testAvfDebugUnitTest>"
has "인자 <*Foo*>"
eq "--avf 는 gradle 에 넘기지 않음" 0 "$(grep -c -- '<--avf>' "$tmp/out" || true)"
touch "$tmp/repo/android/bad"
eq "시험이 실패하면 1" 1 "$(run)"
has "a.B > c()"
has "왜 틀렸나"
eq "빌드 PC 가 꺼져 있으면 1" 1 "$(FAKE_OFF=1 run)"
has "PC 가 꺼졌거나"
eq "꺼져 있으면 gradle 을 부르지 않음" 0 "$(grep -c 인자 "$tmp/out" || true)"
rm "$tmp/repo/android/bad"
eq "설정 파일이 없으면 이 기계에서" 0 "$(conf=$tmp/none run)"
has "폴더 $tmp/repo/android"
exit $fail
