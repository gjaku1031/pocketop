// Pocketop: 데스크탑 맥 배치 (#418, #421). 위 = 메뉴 막대 [시작 메뉴][Pocketop 연결][전역 메뉴] … [트레이][Pocketop 상태·시계], 왼쪽 = 자동으로 숨는 독, 아래 패널은 없앤다.
// Plasma 의 갱신 스크립트다: plasmashell 이 뜰 때 아직 돌지 않은 것만 한 번 돌리고 그 경로를 사용자 plasmashellrc [Updates] performed 에 적는다.
// 그래서 사용자가 손으로 바꾼 패널은 다음 시작에 덮지 않는다. 처음 설정(빈 홈)에서도 기본 배치를 만든 뒤 돈다.
// 배치를 다시 바꿔야 하면 이 파일을 고치지 말고 새 이름(pocketop-mac-layout-2.js …)으로 더한다 (고친 내용은 이미 돈 사람에게 가지 않는다).
// 원본: 저장소 guest/rootfs/usr/local/share/pocketop/desktop-tweaks/updates/ (APK 가 게스트에 맞춘다, ADR-0024).

// 있던 작업 표시줄의 고정 아이콘은 독으로 옮긴다 (팩 기본값 + droiddeck-text-editor.js 의 Kate + 사용자가 고정한 것)
var launchers = [];
panels().forEach(function (panel) {
    ["org.kde.plasma.icontasks", "org.kde.plasma.taskmanager"].forEach(function (type) {
        panel.widgets(type).forEach(function (tasks) {
            tasks.currentConfigGroup = ["General"];
            var l = tasks.readConfig("launchers");
            if (typeof l === "string") l = l.length ? l.split(",") : [];
            (l || []).forEach(function (x) { if (x && launchers.indexOf(x) < 0) launchers.push(x); });
        });
    });
    panel.remove();
});
// 빈 홈에서는 팩의 droiddeck-text-editor.js 가 먼저 돌 수 있다 (Plasma 는 갱신 스크립트를 이름 차례로 돌리지 않는다).
// 그때 작업 표시줄에는 Kate 하나만 적혀 있다 (Plasma 기본 고정 아이콘은 설정에 적히지 않은 기본값이라 readConfig 가 "" 를 준다).
// Kate 말고 남은 것이 없으면 사용자가 고른 것이 없는 것으로 보고 Pocketop 기본 넷을 쓴다.
// 터미널은 ghostty. 예전의 pocketop-toggle terminal 항목(#422)은 앱 토글 단축키와 함께 없앴다 (#199).
var KATE = "applications:org.kde.kate.desktop";
if (launchers.filter(function (x) { return x !== KATE; }).length === 0) {
    launchers = ["applications:google-chrome.desktop", "applications:org.kde.dolphin.desktop",
                 "applications:com.mitchellh.ghostty.desktop", "applications:systemsettings.desktop"];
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

// 위 메뉴 막대: 떠 있지 않고 화면 폭 전체, 늘 보인다. 높이는 모니터 상단 바와 같다 (android TopBarLayout.HEIGHT, #421)
// [시작 메뉴][Pocketop 연결] [전역 메뉴] … [트레이][Pocketop 머신·사용량·카메라·마이크·시계]. 시계는 Pocketop 위젯이 그린다 (#421: KDE 시계 없음)
// 이미 이 스크립트가 돈 홈은 pocketop-mac-layout-2.js 가 같은 배치로 옮긴다
var bar = new Panel("org.kde.panel");
bar.location = "top";
bar.floating = false;
bar.height = 34;
bar.addWidget("org.kde.plasma.kickoff");
var link = bar.addWidget("io.github.gjaku1031.pocketop.bar");   // 연결 칩: 붙은 머신, 누르면 연결 목록 (Pocketop 이 /run/pocketop/pocketop-bar.json 에 씀)
link.currentConfigGroup = ["General"];
link.writeConfig("part", "connect");
bar.addWidget("org.kde.plasma.appmenu");   // 전역 메뉴: Qt·KDE 프로그램의 메뉴가 여기로 (Chrome 은 Wayland 에서 내보내지 않아 제 창에 둔다)
bar.addWidget("org.kde.plasma.panelspacer");
notifyOnly(bar.addWidget("org.kde.plasma.systemtray"));   // 알림만 (#486)
var status = bar.addWidget("io.github.gjaku1031.pocketop.bar");   // 머신 CPU·RAM, Claude 5h·7d, 카메라·마이크, 시계
status.currentConfigGroup = ["General"];
status.writeConfig("part", "status");

// 왼쪽 독: 아이콘만, 가운데, 내용 길이만큼, 자동으로 숨는다 (마우스를 왼쪽 끝에 대면 나온다)
var dock = new Panel("org.kde.panel");
dock.location = "left";
dock.height = Math.round(gridUnit * 3);
dock.alignment = "center";
dock.lengthMode = "fit";
dock.floating = true;
dock.hiding = "autohide";
var tasks = dock.addWidget("org.kde.plasma.icontasks");
tasks.currentConfigGroup = ["General"];
tasks.writeConfig("launchers", launchers);
