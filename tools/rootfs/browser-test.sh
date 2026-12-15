#!/bin/bash
# 데스크탑의 기본 브라우저 띄우기 시험 (F-156): 저장소의 pocketop-browser 를 컨테이너의 진짜 kstart·xdg-open·KWin 에서 부른다 (plasma-container/browser.sh).
# 브라우저 자리에는 받은 인자를 적는 가짜를 둔다: 보는 것은 kstart 와 xdg-open 이 기본 브라우저를 찾아 띄우고 끝나는지다.
#  - Firefox·Chrome 이 기본일 때, 주소 없이(Alt+1)와 주소를 주고
#  - 프로그램이 없어도 kstart 가 남지 않는다. 앱이 부를 때처럼 TERM 이 막힌 채 잰다 (F-61)
# kstart 가 없는 CI 에서는 desktop-default-test.sh 가 가짜 kstart 로 같은 것을 본다.
# usage: tools/rootfs/browser-test.sh   1분쯤. 처음에는 이미지를 만드느라 몇 분 걸린다
set -uo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
here=$root/tools/rootfs/plasma-container
command -v docker > /dev/null || { echo "FAIL docker 없음"; exit 1; }
base=pocketop-plasma-test:$(sha256sum < "$here/Dockerfile" | cut -c1-12)
docker image inspect "$base" > /dev/null 2>&1 || docker build -q -t "$base" - < "$here/Dockerfile" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
more="FROM $base
RUN apt-get update && apt-get install -y --no-install-recommends xdg-utils procps && rm -rf /var/lib/apt/lists/*"
image=pocketop-browser-test:$(sha256sum <<< "$more" | cut -c1-12)
docker image inspect "$image" > /dev/null 2>&1 || docker build -q -t "$image" - <<< "$more" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
out=$(timeout 300 docker run --rm --cap-add SYS_NICE -v "$root:/repo:ro" "$image" bash /repo/tools/rootfs/plasma-container/browser.sh 2>&1)
fail=0
eq() { # eq <이름> <열쇠> <기대>
  local got; got=$(sed -n "s/^$2=//p" <<< "$out")
  if [[ $got == "$3" ]]; then printf 'ok   %s\n' "$1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$3" "$got"; fail=1; fi
}
url='https://example.com/?a=1&b=2'
eq "이 kstart 는 .desktop 이 붙은 이름에 끝나지 않는다 (이 줄이 틀리면 KDE 가 고친 것이다)" kstart_suffix "stuck"
for b in firefox google-chrome; do
  eq "$b: 주소 없이 띄우고 kstart 가 끝난다" "$b" "$b() done"
  eq "$b: 주소를 주면 그 주소로" "${b}_url" "$b($url) done"
  eq "$b: 데스크탑 밖에서 주소를 줘도" "${b}_outside" "$b($url) done"
done
eq "브라우저가 하나도 없으면 시한 뒤에 끝난다" none "done"
eq "남은 kstart" left 0
(( ! fail )) || tail -30 <<< "$out"
exit $fail
