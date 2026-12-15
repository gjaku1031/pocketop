// Pocketop: 위 막대 트레이에 알림만 남긴다 (#486). 이미 트레이가 있는 홈(#418·#421·#449 를 거친 홈)에 한 번 돈다.
// 트레이는 알림 서버(org.freedesktop.Notifications)를 맡는 알림 위젯 때문에 둔다 (F-48, 빼면 notify-send 가 25초 막힌다).
// 클립보드('복사')·밝기 등 KDE 기본 트레이 항목은 위 막대에 보이지 않게 끈다 (사용자 12-09).
// 클립보드 기능(Klipper: 기록, 창을 닫은 뒤 붙여넣기)은 살린다: Pocketop 위젯의 PocketopClipboard.qml 이 트레이 밖에서 띄운다.
// - Pocketop 위젯이 있는 위 막대의 트레이만 바꾼다. Pocketop 위젯을 지운 위 막대(사용자가 바꾼 홈)는 손대지 않는다.
// - 덮어쓰기 전 패널 설정은 pocketop-desktop 이 ~/.config/plasma-org.kde.plasma.desktop-appletsrc.before-tray-notify 로 남긴다.
// - 트레이를 새로 다는 스크립트(pocketop-mac-layout.js, -2.js, pocketop-tray.js)도 단 트레이에 같은 일을 한다:
//   Plasma 는 갱신 스크립트를 이름 차례로 돌리지 않아 빈 홈에서는 이 스크립트가 그것들보다 먼저 돌 수 있다.
// Plasma 갱신 스크립트라 사용자마다 한 번만 돈다 (plasmashellrc [Updates] performed). 원본: 저장소 guest/rootfs/usr/local/share/pocketop/desktop-tweaks/updates/
var POCKETOP = "io.github.gjaku1031.pocketop.bar";
var TRAY = "org.kde.plasma.systemtray";

/**
 * 트레이에 알림만 (#486). 네 스크립트에 같은 함수가 있다: loadTemplate(NoDisplay 레이아웃 템플릿)으로 한 벌만 둘 수도 있지만,
 * 짧은 함수라 넷에 옮겨 적고 같은지는 mac-desktop-test 가 본다 (템플릿 꾸러미를 따로 까는 것보다 싸다).
 * - extraItems: 켜 둘 트레이 위젯. 알림 하나. 클립보드 기능(Klipper)은 Pocketop 위젯의 PocketopClipboard.qml 이 따로 띄운다.
 * - knownItems: 트레이는 여기에 없는 기본 항목을 새로 생긴 것으로 보고 다시 켠다: 설치된 위젯을 다 적어 둔다
 *   (나중에 까는 패키지의 기본 트레이 위젯은 그래도 켜진다, docs/DEBUGGING.md "데스크탑 맥 배치").
 * - shownItems: 알림 종을 늘 보이게. 알림이 없을 때 알림 위젯은 숨김 칸으로 가는데, 그러면 종 대신 펼침 화살표가 늘 남는다
 *   (Plasma 6.6.7 컨테이너에서 확인: 알림 위젯만으로는 숨길 수 없다).
 * - iconSpacing -1: 트레이 칸 폭 = 아이콘(22) + smallSpacing(4) × iconSpacing. 기본(2)이면 종 글리프(14)와 Pocketop 칩 사이가 14px,
 *   -1 이면 6px = 칩끼리 간격 TopBarLayout.CHIP_GAP (사용자 12-09, 컨테이너 스크린샷으로 잼: tools/rootfs/plasma-container-test.sh).
 *   설정 창에 없는 값이라 사용자가 트레이 설정에서 간격을 고르면 그 값으로 바뀐다.
 */
function notifyOnly(tray) {
    var NOTIFY = "org.kde.plasma.notifications";
    tray.currentConfigGroup = ["General"];
    tray.writeConfig("extraItems", [NOTIFY]);
    tray.writeConfig("knownItems", knownWidgetTypes);
    tray.writeConfig("shownItems", [NOTIFY]);
    tray.writeConfig("hiddenItems", []);
    tray.writeConfig("iconSpacing", -1);
}

panels().forEach(function (p) {
    if (p.location !== "top" || p.widgets(POCKETOP).length === 0) return;
    p.widgets(TRAY).forEach(notifyOnly);
});
