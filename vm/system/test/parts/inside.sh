#!/bin/bash
# parts.sh 의 컨테이너 안에서 root 로 돈다: inside.sh before|update|taken
set -uo pipefail
state=$1 vm=/pocketop/vm failed=0
export LC_ALL=C.UTF-8
ok() { if [ "$1" = 0 ]; then echo "ok   $state/$2"; else echo "FAIL $state/$2 | ${3:-}"; failed=1; fi; }
# check <이름> <명령…>
check() { local out r=0 name=$1; shift; out=$("$@" 2>&1) || r=$?; ok $r "$name" "${out:0:600}"; }
as_ubuntu() { setpriv --reuid=1000 --regid=1000 --init-groups env -i HOME=/home/ubuntu USER=ubuntu PATH=/usr/local/bin:/usr/bin:/bin LANG=ko_KR.UTF-8 XDG_RUNTIME_DIR=/run/user/1000 \
    DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/1000/bus XDG_CURRENT_DESKTOP=KDE KDE_SESSION_VERSION=6 KDE_FULL_SESSION=true LIBGL_ALWAYS_SOFTWARE=1 "$@"; }
until [ -S /run/user/1000/bus ]; do sleep 0.2; done

# 화면 없는 진짜 KWin. 포털의 뒷단과 클립보드가 쓴다
kwin() {
    pkill -x kwin_wayland && sleep 1
    rm -f /run/user/1000/wayland-t*
    as_ubuntu QT_QPA_PLATFORM=offscreen kwin_wayland --virtual --no-lockscreen --socket wayland-t > /tmp/kwin.log 2>&1 &
    for _ in $(seq 100); do [ ! -S /run/user/1000/wayland-t ] || break; sleep 0.1; done
}
portal_pid() { as_ubuntu systemctl --user show -P MainPID xdg-desktop-portal.service; }
# GTK4 가 입력기를 고르려고 묻는 값 (F-212)
portal_answers() { as_ubuntu timeout 20 busctl --user call org.freedesktop.portal.Desktop /org/freedesktop/portal/desktop org.freedesktop.portal.Settings ReadOne ss org.gnome.desktop.interface gtk-im-module; }

# ---- 켤 때 initrd 가 하는 것 (init 의 place_files 와 payload, units) ----
boot() {
    mkdir -p /run/pocketop/{packages,bin} /run/systemd/system
    cp -R $vm/system/payload/. /run/pocketop/
    cp $vm/system/packages/system.list /run/pocketop/packages/
    sed '$a\' $vm/system/packages/desktop.list $vm/session/*/packages/desktop.list > /run/pocketop/packages/desktop.list
    echo "DOWNLOAD_MB=1 DISK_MB=1 CLOCK_MIN=2020-01-01" > /run/pocketop/source
    printf '#!/bin/sh\necho "$@" >> /root/told\n' > /run/pocketop/bin/pocketop-relay; chmod +x /run/pocketop/bin/pocketop-relay
    cp -R $vm/system/units/user@.service.d /run/systemd/system/
    cp -R $vm/system/disk /disk
    # 그 함수를 그대로 쓴다. S 와 STATE 는 거기의 이름이다
    # shellcheck disable=SC2034
    (S='' STATE=/var/lib/pocketop; eval "$(sed -n '/^place_files() {/,/^}/p' $vm/system/init)"; place_files)
}
case $state in
    before) cp -R $vm/system/disk/usr/share/polkit-1/rules.d/. /usr/share/polkit-1/rules.d/ ;;   # 규칙은 전부터 있었다
    taken)
        apt-get update -qq && apt-get install -y -qq --no-install-recommends wl-clipboard unzip unrar-free language-pack-gnome-ko qt6-image-formats-plugins xdg-desktop-portal-gtk > /dev/null 2>&1
        mkdir -p /etc/xdg/plasma-workspace/env /etc/systemd/system/user@.service.d
        echo 'fs.inotify.max_user_watches = 1' > /usr/lib/sysctl.d/10-pocketop.conf
        echo 'fs.inotify.max_user_watches = 524288' > /etc/sysctl.d/40-max-user-watches.conf   # 인터넷의 안내가 흔히 쓰는 이름
        echo '<fontconfig/>' > /etc/fonts/conf.d/59-pocketop.conf
        echo 'export SSH_ASKPASS=/usr/bin/ksshaskpass' > /etc/xdg/plasma-workspace/env/pocketop-askpass.sh
        printf '[Service]\nLimitRTPRIO=95\nLimitNICE=-19\n' > /etc/systemd/system/user@.service.d/pocketop-rt.conf
        # 그 뒤로 한 번 껐다 켰다
        systemctl daemon-reload; systemctl restart user@1000.service; until [ -S /run/user/1000/bus ]; do sleep 0.2; done ;;
esac
# 갱신한 뒤의 데스크탑처럼, 깔기보다 먼저 떠 있는 포털
# 환경이 먼저다: KWin 이 뜨자마자 포털을 부르고, 그때 화면을 모르는 뒷단은 죽는다
as_ubuntu systemctl --user set-environment XDG_CURRENT_DESKTOP=KDE WAYLAND_DISPLAY=wayland-t QT_QPA_PLATFORM=wayland
kwin
as_ubuntu systemctl --user start xdg-desktop-portal.service
portal=$(portal_pid)
check portal-is-up [ "$portal" != 0 ]
if [ "$state" = before ]; then check portal-answers-gtk portal_answers; fi
if [ "$state" != before ]; then
    boot
    check installer bash /run/pocketop/bin/pocketop-install desktop
    check installer-says-done grep -q 'state=done' /root/told
    check second-time-does-nothing bash -c ': > /root/told; bash /run/pocketop/bin/pocketop-install desktop && [ "$(wc -l < /root/told)" = 1 ]'
    # 뒷단이 새로 깔린 때만 다시 띄운다. 그대로면 도는 화면 공유가 끊기지 않게 둔다
    if [ "$state" = update ]; then check portal-restarted [ "$(portal_pid)" != "$portal" ]; else check portal-left-alone [ "$(portal_pid)" = "$portal" ]; fi
    check portal-answers-gtk portal_answers
    for f in usr/lib/sysctl.d/10-pocketop.conf etc/fonts/conf.d/59-pocketop.conf; do check "placed-${f##*/}" cmp /$f $vm/system/disk/$f; done
    # 사용자의 systemd 는 다음에 켤 때 새 한도를 얻는다
    systemctl daemon-reload; systemctl restart user@1000.service; until [ -S /run/user/1000/bus ]; do sleep 0.2; done
fi

# ---- 압축 ----
as_ubuntu mkdir -p /tmp/t; cd /tmp/t || exit 1
as_ubuntu python3 -I $vm/system/test/parts/samples.py
check tar-bz2 as_ubuntu tar -xjf s.tar.bz2 -O hello.txt
check unzip as_ubuntu unzip -p s.zip
for v in 4 5; do check ark-rar$v as_ubuntu QT_QPA_PLATFORM=offscreen bash -c "mkdir rar$v && timeout 30 ark --batch --destination rar$v s$v.rar; grep -q hello rar$v/hello.txt"; done

# ---- 그림: Gwenview 가 그린 화면에 그림의 노란색이 있는지 ----
yellow() {
    as_ubuntu QT_QPA_PLATFORM=xcb xvfb-run -a -s "-screen 0 900x640x24" bash -c 'openbox & gwenview "$1" & for i in $(seq 20); do sleep 1; import -window root shot.png
        [ "$(convert shot.png -fuzz 3% -fill black +opaque "#ffcc00" -fill white -opaque "#ffcc00" -format "%[fx:int(mean*w*h)]" info:)" -lt 2000 ] || exit 0; done; exit 1' _ "$1"
}
check gwenview-png yellow s.png
check gwenview-webp yellow s.webp
check gwenview-tiff yellow s.tiff

# ---- 한국어 ----
says() { [ "$(LC_ALL=ko_KR.UTF-8 LANGUAGE=ko gettext "$1" "$2")" != "$2" ]; }
check korean-gtk3 says gtk30 _Cancel
check korean-gtk4 says gtk40 _Cancel
check korean-qt [ -s /usr/share/qt6/translations/qtbase_ko.qm ]
[ "$state" = before ] || check only-our-languages [ ! -e /usr/share/qt6/translations/qtbase_de.qm ]

# ---- 글꼴 ----
check monospace-has-bold bash -c 'fc-match monospace:bold | grep "Noto Sans Mono.*Bold"'
if [ "$state" != before ]; then
    check monospace-korean bash -c 'fc-match monospace:lang=ko family | grep "CJK KR"'
    check monospace-of-the-person bash -c 'mkdir -p /root/.config/fontconfig; echo "<fontconfig><alias><family>monospace</family><prefer><family>Hack</family></prefer></alias></fontconfig>" > /root/.config/fontconfig/fonts.conf; HOME=/root fc-match monospace | grep Hack'
fi

# ---- 관리자 권한: 화면의 세션에서 도는 ubuntu ----
session() { systemd-run -q --wait --pipe -p User=ubuntu -p PAMName=login -E XDG_SEAT=seat0 -E XDG_SESSION_TYPE=wayland -E XDG_SESSION_CLASS=user "$@"; }
check pkexec bash -c "$(declare -f session); [ \"\$(session sh -c 'sleep 1; pkexec id -u')\" = 0 ]"

# ---- 클립보드: 진짜 KWin 에서 nvim 이 넣고 꺼낸다 ----
kwin
# nvim 이 넣은 것을 쥔 wl-copy 는 nvim 과 함께 끝나므로 nvim 안에서 wl-paste 로 본다. 1초는 KWin 이 주인을 바꾸는 사이다
check nvim-clipboard as_ubuntu WAYLAND_DISPLAY=wayland-t timeout 20 nvim --headless -u NONE \
    "+call setline(1, '한글 hello')" '+normal! "+yy' '+sleep 1' "+if trim(system('wl-paste -n')) !=# '한글 hello' | cquit | endif" \
    "+call system('wl-copy', 'from outside')" '+sleep 1' "+if getreg('+') !~# 'from outside' | cquit | endif" '+qa!'

# ---- 커널의 값: 모든 파일을 차례로 읽었을 때 마지막에 남는 것. 걸지는 않는다 (컨테이너에서 걸면 이 기계의 것이 바뀐다) ----
last() { [ "$(systemd-analyze cat-config sysctl.d | sed -n "s/^-\\?$1 *= *//p" | tail -1)" = "$2" ]; }
# 사람이 더 크게 적어 둔 것은 그대로 남는다 (taken)
if [ "$state" = taken ]; then check watches-of-the-person last fs.inotify.max_user_watches 524288; else check watches last fs.inotify.max_user_watches 65536; fi
for v in hardlinks=1 symlinks=1 fifos=1 regular=2; do check "protected-${v%=*}" last "fs.protected_${v%=*}" "${v#*=}"; done

# ---- ssh 가 창으로 묻는 것 ----
# shellcheck source=/dev/null
check ssh-askpass bash -c '. /run/pocketop/session.conf && [ -x "$SSH_ASKPASS" ]'

# ---- 소리: 데이터를 나르는 스레드가 모두 실시간인지 ----
sound() {
    local p t n=0
    for p in $(pgrep -x 'pipewire|wireplumber|pipewire-pulse'); do
        for t in /proc/"$p"/task/*; do [[ $(< "$t/comm") == data-loop* ]] || continue
            chrt -p "${t##*/}" | grep -q SCHED_FIFO || { echo "$(< /proc/"$p"/comm): $(chrt -p "${t##*/}" | head -1)"; return 1; }; n=$((n + 1)); done
    done
    [ $n -ge 3 ] || { echo "스레드가 $n 개뿐이다"; return 1; }
}
sleep 3
check sound-is-realtime sound
check no-rtkit-errors bash -c '! journalctl -b --no-pager _PID=$(pgrep -x pipewire | head -1) | grep mod.rt'

if [ "$state" != before ]; then
    check nothing-broken bash -c '[ -z "$(dpkg --audit)" ] && apt-get check'
fi
exit $failed
