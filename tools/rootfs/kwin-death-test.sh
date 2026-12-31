#!/bin/bash
# KWin 이 죽은 데스크탑 시험 (#114): 저장소의 pocketop-desktop·pocketop-kwin 을 컨테이너의 진짜 Plasma 로 띄우고 KWin 을 죽인다 (plasma-container/kwin-death.sh).
#  - 쓰는 중에 죽든 뜨는 도중에 죽든 데스크탑의 맨 위 프로세스가 끝난다: 앱(gui/DesktopOwner)은 그것으로 죽은 줄 안다
#  - 치우고 다시 띄우면 뜬다. 열려 있던 프로그램은 닫힌다 (모니터 안내가 그렇게 말한다)
#  - KWin 이 죽을 때 멈춰 있던 프로그램은 스스로 끝나지 않는다: 앱이 고르는 규칙(gui/DesktopLeftovers)이 그것만 잡고 터미널의 일은 두는지 본다
#  - 멈춘 KWin 은 소켓이 열려 있어도 답하지 않는다: 앱이 '떴다' 로 보지 않는다 (GuiService.answers)
#  - 죽은 지 1초 안에 끝난다: 그래야 모니터가 안내 없이 검게 남지 않는다. 폰처럼 SIGTERM 이 막힌 채 띄워서 잰다
#  - 로그아웃과 끄기는 죽은 것으로 보지 않는다
#  - KWin 이 GPU 를 얻지 못하면 데스크탑을 한 번만 끝낸다 (F-154)
# 컨테이너는 게스트와 같은 우분투 26.04 이고, wine-script-test.sh 처럼 사용자 네임스페이스 + chroot 다 (CI runner 에는 docker 가 없다).
# 처음 한 번은 우분투 base 와 Plasma 를 받아 ~/.cache/pocketop-kwin-test/<이 파일의 해시>/ 에 둔다 (몇 분). 시험은 1분쯤.
# 사용자 네임스페이스를 막아 둔 기계에서는 docker 로, plasma-container/Dockerfile 의 이미지에서 돈다.
# usage: tools/rootfs/kwin-death-test.sh   (게스트 로그까지 보려면 SHOW=1)
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); repo=$(cd "$here/../.." && pwd)
inside=(env SHOW="${SHOW:-}" bash /repo/tools/rootfs/plasma-container/kwin-death.sh)
in_docker() {
  command -v docker > /dev/null || { echo "FAIL 사용자 네임스페이스도 docker 도 쓸 수 없음"; exit 1; }
  local file=$here/plasma-container/Dockerfile image
  image=pocketop-plasma-test:$(sha256sum < "$file" | cut -c1-12)
  if ! docker image inspect "$image" > /dev/null 2>&1; then
    echo "… docker 이미지 $image 만드는 중 (ubuntu:26.04 + Plasma, 몇 분)"
    docker build -q -t "$image" - < "$file" > /dev/null || { echo "FAIL docker 이미지 만들기"; exit 1; }
  fi
  # SYS_NICE: 컨테이너의 kwin_wayland 파일에 그 권한이 붙어 있어 없으면 실행되지 않는다
  out=$(timeout -k 10 400 docker run --rm --cap-add SYS_NICE -v "$repo:/repo:ro" "$image" "${inside[@]}" 2>&1) || true
}
in_userns() {
  local arch sha base env f
  # 우분투 base 의 고정값은 tools/guest-bin/cross-setup.sh 와 같다
  case $(uname -m) in
    x86_64) arch=amd64 sha=a496a960472ce474a59590b8987d3a1135d3cbef1991f3b1abe8cacfea8bf85a ;;
    aarch64) arch=arm64 sha=5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd ;;
    *) echo "FAIL 모르는 아키텍처 $(uname -m)"; exit 1 ;;
  esac
  base=$HOME/.cache/pocketop-kwin-test
  env=$base/$(sha256sum "$0" | cut -c1-12)
  mkdir -p "$base"
  exec 9> "$base/lock"; flock 9   # runner 둘이 동시에 처음 부를 때
  if [ ! -e "$env/ok" ]; then
    echo "… 시험용 우분투와 Plasma 를 받는다 → $env (처음 한 번, 몇 분)"
    rm -rf "$env"
    find "$base" -mindepth 2 -maxdepth 2 -name ok -mtime +14 -printf '%h\0' | xargs -0r rm -rf   # 2주 동안 안 쓴 옛것
    mkdir -p "$env/root"
    f=ubuntu-base-26.04.1-base-$arch.tar.gz
    curl -fsSL --retry 3 -o "$env/$f" "https://cdimage.ubuntu.com/ubuntu-base/releases/26.04/release/$f"
    echo "$sha  $env/$f" | sha256sum -c --quiet -
    tar -xzf "$env/$f" -C "$env/root" --no-same-owner --exclude='dev/*'; rm "$env/$f"
    mkdir -p "$env/root/repo"
    # 깔지 않고 파일만 푼다: 이 안에는 계정이 root 하나뿐이라 dbus·polkit 의 설치 스크립트가 주인을 바꾸지 못하고 실패한다.
    # drkonqi 는 게스트에 깔려 있고, KWin 이 죽을 때의 꼴이 이것이 있느냐에 달렸다 (F-61)
    # shellcheck disable=SC2016  # 컨테이너 안의 셸에서 풀린다
    "$here/../guest-bin/cross-run.sh" "$env/root" - bash -c '
      set -e
      { apt-get -o APT::Sandbox::User=root update
        apt-get -o APT::Sandbox::User=root install -y --no-install-recommends --download-only plasma-workspace plasma-desktop drkonqi dbus-bin procps python3
        for d in /var/cache/apt/archives/*.deb; do dpkg-deb --fsys-tarfile "$d" | tar -x -C / --no-same-owner --keep-directory-symlink; done
        ldconfig; apt-get clean
      } > /setup.log 2>&1 || { tail -20 /setup.log >&2; exit 1; }'
    touch "$env/ok"
  fi
  touch "$env/ok"
  flock -u 9
  work=$(mktemp -d "${TMPDIR:-/tmp}/pocketop-kwin-test.XXXXXX"); trap 'rm -rf "$work"' EXIT   # work 는 trap 이 쓰므로 local 이 아니다
  cp -a "$env/root" "$work/root"
  # 시간이 넘으면 unshare 를 죽인다: 안의 것도 함께 끝난다 (--kill-child). unshare --fork 는 TERM 을 무시하므로 KILL 까지 (-k)
  out=$(timeout -k 10 400 "$here/../guest-bin/cross-run.sh" "$work/root" "$repo" "${inside[@]}" 2>&1) || true
}
if unshare --user --map-root-user true 2> /dev/null; then in_userns; else in_docker; fi
[ -z "${SHOW:-}" ] || printf '%s\n' "$out"
fail=0
eq() { # eq <이름> <열쇠> <기대>
  local got; got=$(sed -n "s/^$2=//p" <<< "$out")
  if [[ $got == "$3" ]]; then printf 'ok   %s\n' "$1"; else printf 'FAIL %s\n  기대: %q\n  실제: %q\n' "$1" "$3" "$got"; fail=1; fi
}
within() { # within <이름> <열쇠> <ms>: 걸린 시간이 그 안인지
  local got; got=$(sed -n "s/^$2=//p" <<< "$out")
  if [[ $got =~ ^[0-9]+$ ]] && (( got <= $3 )); then printf 'ok   %s (%sms)\n' "$1" "$got"; else printf 'FAIL %s\n  기대: %sms 안\n  실제: %q\n' "$1" "$3" "$got"; fail=1; fi
}
eq "데스크탑이 떠서 답한다" up yes
eq "프로그램 하나를 연다" app_before yes
eq "KWin 은 코어 덤프를 남기지 않는다: 덤프하는 동안은 죽은 줄 모른다" core_limit 1
eq "쓰는 중에 KWin 이 SEGV: 데스크탑이 끝난다 (143 = pocketop-kwin 이 끝냄)" crash_end 143
within "죽은 지 1초 안에 끝난다: 앱은 그때 안내를 띄운다" crash_end_ms 1000
eq "열려 있던 프로그램은 닫힌다" app_after no
eq "화면에 이어진 Qt 프로그램 둘만 고른다: 터미널에서 뒤로 돌린 일은 아니다" screen_rule "yes yes no "
eq "멈춰 있던 프로그램은 스스로 끝나지 않는다" hung_left yes
eq "앱의 규칙으로 치우면 남지 않는다" hung_after no
eq "터미널에서 뒤로 돌린 일은 새 데스크탑이 떠도 그대로다" job_after yes
eq "치우고 다시 띄우면 뜬다" again yes
eq "멈춘 KWin 은 답하지 않는다" stopped no
eq "KWin 이 KILL: 데스크탑이 끝난다" kill_end 143
within "그것도 1초 안에" kill_end_ms 1000
eq "뜨는 도중에 KWin 이 KILL: 데스크탑이 끝난다" early_end 143
within "그것도 1초 안에" early_end_ms 1000
eq "로그아웃: 데스크탑이 스스로 끝난다" logout_end 0
within "로그아웃이 세션의 5초 기다림에 걸리지 않는다" logout_end_ms 4000
eq "로그아웃을 KWin 의 죽음으로 보지 않는다" logout_log 0
eq "끄기(SIGTERM): 맨 위가 바로 끝난다" quit_end 143
within "앱의 끄기가 3초 기다림에 걸리지 않는다" quit_end_ms 1000
eq "끄기를 KWin 의 죽음으로 보지 않는다" quit_log 0
eq "KWin 이 GPU 를 얻지 못함: 데스크탑이 끝난다 (앱이 다시 띄운다)" nogpu_end 143
eq "그 까닭을 로그에 남긴다" nogpu_log 1
eq "다시 띄워도 얻지 못하면 그대로 둔다: 돌고 돌지 않는다" nogpu_again kept
(( ! fail )) || printf '%s\n' "$out" | tail -30
exit $fail
