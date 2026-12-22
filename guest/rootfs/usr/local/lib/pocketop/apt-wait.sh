# shellcheck shell=bash disable=SC2034  # WAIT 는 부르는 스크립트가 쓴다
# 다른 apt(사람이 터미널에서 돌리는 것 등)가 끝나기를 기다린다. sbin 의 설치·지우기 스크립트가 불러 쓴다: 부르는 쪽에 say 가 있어야 한다.
# pocketop-guest-setup 이 GNU coreutils 를 깔기 전에도 부르므로 bash 내장과 perl(perl-base 는 우분투에 늘 있다)만 쓴다.

# apt-get install·purge·upgrade 에 주는 옵션. 사람이 치는 apt 는 기다리게 하지 않으려고 apt.conf.d 에 두지 않는다
WAIT=(-o DPkg::Lock::Timeout=60)

# apt_free <초> <잠금 파일>...: 모두 풀려 있으면 0, 그 시간이 지나도 잡혀 있으면 1. 잠금을 잡지 않고 묻기만 한다 (apt·dpkg 의 잠금은 fcntl 이다)
apt_free() {
  perl -MFcntl -e '
    my $end = time + shift;
    for my $file (@ARGV) {
        open(my $h, "<", $file) or next;
        while (1) {
            my $lock = pack("s s x4 q q i x4", F_WRLCK, 0, 0, 0, 0);
            fcntl($h, F_GETLK, $lock) or last;
            last if unpack("s", $lock) == F_UNLCK;
            exit 1 if time >= $end;
            sleep 1;
        }
    }' "$@"
}

# 60초까지 기다린다. dpkg·apt-mark 와, 목록의 잠금을 쓰는 apt-get update·clean 에는 기다리는 옵션이 없어 그것들을 부르기 전에 부른다.
# 끝까지 풀리지 않으면 뒤의 apt-get 은 또 기다리지 않고 바로 실패한다 (기다림을 모두 합쳐 1분)
wait_apt() {
  local locks=(/var/lib/dpkg/lock-frontend /var/lib/dpkg/lock /var/lib/apt/lists/lock)
  apt_free 0 "${locks[@]}" && return
  say "다른 apt가 끝나기를 기다리는 중 (최대 1분)" "Waiting for another apt to finish (up to 1 minute)"
  apt_free 60 "${locks[@]}" || WAIT=(-o DPkg::Lock::Timeout=0)
}
