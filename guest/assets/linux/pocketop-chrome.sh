#!/bin/bash
# Pocketop 의 Chrome 실행 (Chrome 을 깐 사람에게만). 원본: 저장소 guest/assets/linux/pocketop-chrome.sh — 앱이 켤 때마다 덮어쓰니 여기서 고치지 말고 ~/.config/pocketop/ 를 쓰세요
# GPU: 우분투 Mesa zink(OpenGL) → DD-Turnip(Vulkan, KGSL) → dmabuf → 중첩 KWin(wayland-1) → Pocketop 컴포지터(Turnip)
# 드라이버: 2단계가 넣은 DD-Turnip 의 ICD 가 있으면 그것 (/usr/local/lib/dd-turnip, 판은 GuestManifest.TURNIP), 없으면 패키지 것
ICD=/usr/local/share/vulkan/icd.d/ddturnip1_icd.json; [ -f $ICD ] || ICD=/usr/share/vulkan/icd.d/freedreno_icd.json
export VK_ICD_FILENAMES=$ICD
export MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true MESA_DISK_CACHE_DATABASE=1
# KGSL 가짜 렌더 노드용 보조 (drmGetVersion·dmabuf 핸들)
[ -e /usr/local/lib/libpocketopgpu.so ] && export LD_PRELOAD="$LD_PRELOAD:/usr/local/lib/libpocketopgpu.so"
# 데스크탑이 뜬 뒤 폰의 시간대가 바뀌었을 수 있다 (#61)
# shellcheck source=/dev/null
[ -r /usr/local/lib/pocketop/timezone.sh ] && . /usr/local/lib/pocketop/timezone.sh
# 메모리 절약 정책 (#312): Chrome 을 쓰는 게스트에만 둔다 (#25)
POLICY=/etc/opt/chrome/policies/managed
cmp -s /usr/local/share/pocketop/chrome-policy.json $POLICY/pocketop-memory.json || { mkdir -p $POLICY && cp /usr/local/share/pocketop/chrome-policy.json $POLICY/pocketop-memory.json; } 2>/dev/null
# 화면 글은 앱의 언어로 (#12): 앱이 POCKETOP_LANG 을 넘기고, 없으면 LANG
case ${POCKETOP_LANG:-${LANG:-}} in ko*) L=ko ;; *) L=en-US ;; esac
FLAGS=(--ozone-platform=wayland --no-sandbox --test-type --no-first-run --no-default-browser-check
       --password-store=basic --start-maximized --lang="$L" --enable-wayland-ime --wayland-text-input-version=3)
GPU=(--ignore-gpu-blocklist --enable-gpu-rasterization --use-gl=angle --use-angle=gl)
[ -e ~/.config/pocketop/no-gpu ] && GPU=(--disable-gpu)
# 데스크탑 안전 모드(desktop-software)면 GPU 를 끈다
[ -e ~/.config/pocketop/desktop-software ] && GPU=(--disable-gpu)
EXTRA=$(cat ~/.config/pocketop/chrome-flags 2>/dev/null)
# chrome-flags 는 공백으로 나뉜 여러 플래그라 일부러 따옴표 없이 펼친다
# shellcheck disable=SC2086
exec /opt/google/chrome/google-chrome "${FLAGS[@]}" "${GPU[@]}" $EXTRA "$@"
