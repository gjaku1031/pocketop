# shellcheck shell=sh
# Pocketop: libc6 업데이트를 Android 용으로 패치하지 못했으면 로그인할 때 알린다 (/usr/local/sbin/pocketop-glibc-patch)
[ -r /var/lib/pocketop/glibc-patch-failed ] && printf '\033[1;31m%s\033[0m\n' "$(cat /var/lib/pocketop/glibc-patch-failed)"
