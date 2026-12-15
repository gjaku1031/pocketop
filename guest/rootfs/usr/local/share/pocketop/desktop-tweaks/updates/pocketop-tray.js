// Pocketop: 시스템 트레이가 없는 홈에 트레이를 다시 단다 (#449).
// 데스크탑 알림(org.freedesktop.Notifications)은 plasmashell 이 트레이 안의 알림 위젯을 띄울 때 맡는다. 트레이가 없으면 주인이 없어
// notify-send·Chrome 등의 알림이 뜨지 않고, 보내는 쪽은 D-Bus 활성화(plasma_waitforname)를 25초 기다리다 실패한다.
// 12-07 폰 홈은 위 메뉴 막대에 트레이가 없었다 (#418·#421 배치를 거친 홈: [시작 메뉴][Pocketop 연결][전역 메뉴] … [Pocketop 상태]).
// - 어느 패널에든 트레이가 있으면 아무것도 하지 않는다.
// - 없으면 Pocketop 위젯이 있는 위 막대 하나에 트레이를 Pocketop 상태 칩(part=status) 바로 앞에 단다 (#421 배치와 같은 자리).
//   addWidget 은 끝에 달므로 패널의 AppletOrder 로 자리를 정한다 (plasmashell 이 다음에 패널을 그릴 때 이 차례를 따른다).
// - Pocketop 위젯을 지운 위 막대(사용자가 바꾼 홈)는 손대지 않는다.
// Plasma 갱신 스크립트라 사용자마다 한 번만 돈다 (plasmashellrc [Updates] performed). 원본: 저장소 guest/rootfs/usr/local/share/pocketop/desktop-tweaks/updates/
var POCKETOP = "io.github.gjaku1031.pocketop.bar";
var TRAY = "org.kde.plasma.systemtray";

/** 패널 위젯 id 들을 보이는 차례로 (AppletOrder 에 없는 것은 뒤에 원래 차례로). pocketop-mac-layout-2.js 의 ordered 와 같은 규칙 */
function orderedIds(panel) {
    var ws = panel.widgets();
    panel.currentConfigGroup = ["General"];
    var order = String(panel.readConfig("AppletOrder") || "").split(";").filter(function (s) { return s; });
    function rank(w) { var i = order.indexOf(String(w.id)); return i < 0 ? order.length + ws.indexOf(w) : i; }
    return ws.slice().sort(function (a, b) { return rank(a) - rank(b); }).map(function (w) { return String(w.id); });
}

function partOf(w) {
    w.currentConfigGroup = ["General"];
    return String(w.readConfig("part") || "");
}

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

var hasTray = panels().some(function (p) { return p.widgets(TRAY).length > 0; });
var bars = panels().filter(function (p) { return p.location === "top" && p.widgets(POCKETOP).length > 0; });
if (!hasTray && bars.length > 0) {
    var bar = bars[0];
    var before = orderedIds(bar);   // 트레이를 달기 전의 차례
    var tray = bar.addWidget(TRAY);
    notifyOnly(tray);   // 알림만 (#486)
    var status = bar.widgets(POCKETOP).filter(function (w) { return partOf(w) === "status"; })[0];
    var at = status ? before.indexOf(String(status.id)) : -1;
    if (at < 0) at = before.length;   // 상태 칩이 없으면 끝에
    before.splice(at, 0, String(tray.id));
    bar.currentConfigGroup = ["General"];
    bar.writeConfig("AppletOrder", before.join(";"));
}
