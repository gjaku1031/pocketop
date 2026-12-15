// Pocketop: 위 메뉴 막대를 모니터 상단 바 모양으로 (#421). pocketop-mac-layout.js(#418)가 이미 돈 홈을 새 배치로 옮긴다:
//   [시작 메뉴][Pocketop 연결][전역 메뉴] … [트레이][Pocketop 머신·사용량·카메라·마이크·시계], KDE 시계는 뺀다, 높이 34 (android TopBarLayout.HEIGHT).
// - Pocketop 위젯이 없는 위 막대(사용자가 지움)는 그대로 둔다: Pocketop 칩을 다시 넣지 않고 KDE 시계도 남긴다.
// - 있던 위젯은 같은 종류가 여럿이어도 모두, 있던 차례(AppletOrder)대로, 설정(Configuration 아래 전부)·전역 단축키와 함께 다시 단다.
//   다만 시스템 트레이는 설정을 옮기지 않는다: 그 설정은 옛 패널과 함께 지워지는 트레이 안 컨테이너를 가리킨다 (트레이는 기본값으로 새로).
// - 높이는 #418 기본값(gridUnit × 1.6)일 때만 34 로 바꾼다 (사용자가 바꾼 높이는 둔다).
// - 새 패널을 먼저 다 만든 뒤 옛 패널을 지운다 (중간에 멈춰도 위 막대가 없는 홈이 되지 않게).
//   위젯을 하나씩 떼면(remove) 처음 뜰 때 그 패널이 화면에 나오지 않고(Plasma 6.6.7 컨테이너에서 확인), 줄 세우는 API 도 없어(addWidget 은 끝에 단다) 패널을 새로 만든다.
// - 돌기 전 설정은 pocketop-desktop 이 ~/.config/plasma-org.kde.plasma.desktop-appletsrc.before-mac-layout-2 로 남긴다.
// 처음 설정(빈 홈)에서는 pocketop-mac-layout.js 가 이미 새 배치를 만든다: Pocketop 위젯에 part 가 적혀 있으면 할 일이 없다.
// Plasma 갱신 스크립트라 사용자마다 한 번만 돈다. 원본: 저장소 guest/rootfs/usr/local/share/pocketop/desktop-tweaks/updates/
var POCKETOP = "io.github.gjaku1031.pocketop.bar";
var KICKOFF = "org.kde.plasma.kickoff";
var CLOCK = "org.kde.plasma.digitalclock";
var TRAY = "org.kde.plasma.systemtray";

/** 위젯 설정을 무리째 옮긴다 (group = 지금 무리 경로, [] 은 Configuration) */
function copyConfig(from, to, group) {
    from.currentConfigGroup = group;
    to.currentConfigGroup = group;
    from.configKeys.forEach(function (k) { to.writeConfig(k, from.readConfig(k)); });
    from.configGroups.forEach(function (g) { copyConfig(from, to, group.concat([g])); });
}

/** 패널 위젯들을 보이는 차례로 (AppletOrder 에 없는 것은 뒤에 원래 차례로) */
function ordered(panel) {
    var ws = panel.widgets();
    panel.currentConfigGroup = ["General"];
    var order = String(panel.readConfig("AppletOrder") || "").split(";").filter(function (s) { return s; });
    function rank(w) { var i = order.indexOf(String(w.id)); return i < 0 ? order.length + ws.indexOf(w) : i; }
    return ws.slice().sort(function (a, b) { return rank(a) - rank(b); });
}

function addPocketop(bar, part) {
    var w = bar.addWidget(POCKETOP);
    w.currentConfigGroup = ["General"];
    w.writeConfig("part", part);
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

panels().forEach(function (old) {
    if (old.location !== "top") return;
    var pocketops = old.widgets(POCKETOP);
    if (pocketops.length === 0) return;   // 사용자가 Pocketop 위젯을 지웠다: 손대지 않는다 (KDE 시계도 남긴다)
    if (pocketops.some(function (w) { w.currentConfigGroup = ["General"]; return !!w.readConfig("part"); })) return;   // 이미 새 배치
    var ws = ordered(old);
    var bar = new Panel("org.kde.panel");
    bar.location = "top";
    bar.floating = old.floating;
    bar.hiding = old.hiding;
    bar.alignment = old.alignment;
    bar.lengthMode = old.lengthMode;
    bar.height = old.height === Math.round(gridUnit * 1.6) ? 34 : old.height;
    var connect = false;
    if (!ws.some(function (w) { return w.type === KICKOFF; })) { addPocketop(bar, "connect"); connect = true; }
    ws.forEach(function (w) {
        if (w.type === POCKETOP || w.type === CLOCK) return;   // Pocketop 칩 둘은 정한 자리에, KDE 시계는 Pocketop 시계가 대신한다
        var n = bar.addWidget(w.type);
        if (w.type !== TRAY) copyConfig(w, n, []);
        else notifyOnly(n);   // 알림만 (#486)
        if (w.globalShortcut) n.globalShortcut = w.globalShortcut;
        if (w.type === KICKOFF && !connect) { addPocketop(bar, "connect"); connect = true; }
    });
    addPocketop(bar, "status");
    old.remove();
});
