#!/bin/bash
# 데스크탑의 KWin 띄우기. 원본: 저장소 guest/assets/linux/pocketop-kwin.sh (앱이 켤 때마다 덮어씀)
# usage: pocketop-kwin <데스크탑 맨 위 pid> <kwin_wayland 인자…>   (pocketop-desktop 이 만든 kwin_wayland 가 부른다)
# kwin_wayland_wrapper 는 KWin 이 죽으면 열 번까지 혼자 다시 띄운다. 그러면 세션의 맨 위가 살아 있어 앱은 죽은 줄 모르고,
# 다시 뜬 KWin 에는 클립보드 다리와 Chrome 이 없다. 그래서 한 데스크탑에서 두 번째로 불리면 KWin 이 죽은 것으로 보고
# 데스크탑을 끝낸다: 다시 띄울지는 앱(gui/DesktopOwner)이 정한다
top=$1; shift
mark=$XDG_RUNTIME_DIR/pocketop-kwin-started   # pocketop-desktop 이 시작할 때 지운다
if [ -e "$mark" ]; then
  echo "[pocketop] KWin 이 끝나 데스크탑을 끝냄"
  kill "$top"
  exit 0   # 0 이면 래퍼도 다시 띄우지 않고 끝난다
fi
: > "$mark"
# KWin 이 죽으면 KCrash 가 충돌 보고 창(drkonqi)을 띄우고 그 창이 닫힐 때까지 KWin 을 붙잡는다. 창을 그릴 데스크탑은 이미 없어 영영 끝나지 않고,
# 래퍼는 죽은 줄도 모른다. 이 값이 있으면 KCrash 가 끼어들지 않는다
export KDE_DEBUG=1
# KWin 의 코어 덤프를 남기지 않는다: 커널이 덤프를 프로그램에 넘기는 곳(systemd-coredump 등)에서는 다 넘길 때까지 KWin 이 끝나지 않아
# 데스크탑이 끝나는 것이 0.4~1초 늦고 그동안 모니터가 검다 (F-61). 그런 곳은 0 을 보지 않고 1 만 건너뛴다. exec 뒤의 KWin 이 물려받는다
prlimit --pid $$ --core=1:1 2> /dev/null
# GPU 를 바랐는데 얻지 못한 KWin 은 끝나지 않고 소프트웨어 그리기로 물러나, GPU 로 그리는 위 막대·바탕화면·터미널이 안 보이는 검은 화면이 된다 (F-154).
# 그때는 데스크탑을 한 번 다시 띄운다. 이어서 또 얻지 못하면 그대로 둔다: GPU 가 안 되는 폰에서 돌고 돌지 않게. 한 번 얻으면 처음부터 다시 센다
retried=$XDG_RUNTIME_DIR/pocketop-kwin-gpu-retried
kwin_says() { timeout 2 dbus-send --session --print-reply=literal --dest=org.kde.KWin /Compositor org.freedesktop.DBus.Properties.Get string:org.kde.kwin.Compositing "string:$1" 2> /dev/null; }
check_gpu() {
  # active 가 먼저다: 그리기를 정하기 전의 KWin 에 종류를 물으면 KWin 이 죽는다
  for _ in $(seq 60); do case $(kwin_says active) in *true*) break ;; esac; sleep 0.5; done
  case $(kwin_says compositingType) in
    *gl*) rm -f "$retried" ;;
    *qpainter*)
      if [ -e "$retried" ]; then echo "[pocketop] KWin 이 이번에도 GPU 를 얻지 못함: 그대로 둠"
      else : > "$retried"; echo "[pocketop] KWin 이 GPU 를 얻지 못해 데스크탑을 다시 띄움"; kill "$top"; fi ;;
  esac
}
if [ "${KWIN_COMPOSE:-}" = O2 ]; then
  [ ! -e "$retried" ] || echo "[pocketop] 앞 데스크탑의 KWin 이 GPU 를 얻지 못해 다시 띄운 것"
  (check_gpu &)   # 괄호: KWin 의 자식으로 남지 않게
fi
# 폰 출력(KWin 의 둘째 출력)은 꺼 둔 채 시작한다. 켜는 것은 앱이다 (pocketop-phone-output on)
if [ "${POCKETOP_PHONE_OUTPUT:-0}" = 1 ]; then (/usr/local/bin/pocketop-phone-output boot &); fi
exec /usr/bin/kwin_wayland "$@"
