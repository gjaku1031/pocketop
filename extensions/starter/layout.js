// 맥 스타일 배치: 위 = 메뉴 막대 [시작 메뉴][칩] [앱의 메뉴] … [알림][칩], 왼쪽 = 저절로 숨는 독. 다른 막대는 없앤다.
// bin/starter 가 plasmashell 의 evaluateScript 로 한 번 돌린다. 앞에 var AUTOHIDE, HEIGHT, TERMINAL 을 붙인다. 끝에 찍는 한 낱말이 결과다.
// 위 막대에 이미 Pocketop 위젯이 있으면(앱의 옛 손질을 쓰던 데스크탑, 직접 만든 막대, 맥 스타일 스타터에서 갈아탄 데스크탑) 손대지 않는다.
// 앞에 var UNPLACE = true 를 붙이면 거꾸로 이 배치를 걷고 KDE 의 처음 모양처럼 아래 막대 하나를 놓는다 (설정 layout 을 껐다): 독에 고정한 아이콘은 그리로 옮긴다.
var CHIPS = "io.github.gjaku1031.pocketop.bar";
var UNCHOSEN = ["preferred://browser", "preferred://filemanager", "applications:systemsettings.desktop",
                "applications:org.kde.discover.desktop", "applications:org.kde.kate.desktop"];
var NOTIFY = "org.kde.plasma.notifications";

function chips(panel, part) {
    var w = panel.addWidget(CHIPS);
    if (!w) throw new Error("no chips widget");
    w.currentConfigGroup = ["General"];
    w.writeConfig("part", part);
}

/** 막대들의 작업 표시줄에 고정된 아이콘 (보이는 차례로, 겹치지 않게) */
function pinned(panel) {
    var out = [];
    ["org.kde.plasma.icontasks", "org.kde.plasma.taskmanager"].forEach(function (type) {
        panel.widgets(type).forEach(function (tasks) {
            tasks.currentConfigGroup = ["General"];
            var l = tasks.readConfig("launchers");
            if (typeof l === "string") l = l.length ? l.split(",") : [];
            (l || []).forEach(function (x) { if (x && out.indexOf(x) < 0) out.push(x); });
        });
    });
    return out;
}

function place() {
    var old = panels();
    if (old.some(function (p) { return p.location === "top" && p.widgets(CHIPS).length > 0; })) return "kept";

    var launchers = [];
    old.forEach(function (p) { pinned(p).forEach(function (x) { if (launchers.indexOf(x) < 0) launchers.push(x); }); });
    // 사용자가 고른 것이 하나도 없으면 맥처럼 넷: KDE 는 기본 고정 아이콘도 처음 뜰 때 설정에 적고, 데스크탑 팩은 Kate 를 더해 둔다
    if (launchers.every(function (x) { return UNCHOSEN.indexOf(x) >= 0; }))
        launchers = ["preferred://browser", "preferred://filemanager", TERMINAL, "applications:systemsettings.desktop"];

    var bar = new Panel("org.kde.panel");
    bar.location = "top";
    bar.floating = false;
    bar.height = HEIGHT;
    bar.addWidget("org.kde.plasma.kickoff");
    chips(bar, "connect");
    bar.addWidget("org.kde.plasma.appmenu");
    bar.addWidget("org.kde.plasma.panelspacer");
    // 트레이에는 알림만: 알림 서버(org.freedesktop.Notifications)를 이 위젯이 맡아 뺄 수 없다. 클립보드 기록은 칩 위젯이 띄운다.
    // knownItems 에 없는 항목은 새로 생긴 것으로 보고 켜지므로 다 적는다. iconSpacing -1 은 종과 칩의 사이를 칩끼리의 사이(6px)로 맞춘다
    var tray = bar.addWidget("org.kde.plasma.systemtray");
    tray.currentConfigGroup = ["General"];
    tray.writeConfig("extraItems", [NOTIFY]);
    tray.writeConfig("knownItems", knownWidgetTypes);
    tray.writeConfig("shownItems", [NOTIFY]);
    tray.writeConfig("hiddenItems", []);
    tray.writeConfig("iconSpacing", -1);
    chips(bar, "status");

    var dock = new Panel("org.kde.panel");
    dock.location = "left";
    dock.height = Math.round(gridUnit * 3);
    dock.alignment = "center";
    dock.lengthMode = "fit";
    dock.floating = true;
    dock.hiding = AUTOHIDE ? "autohide" : "none";
    var tasks = dock.addWidget("org.kde.plasma.icontasks");
    tasks.currentConfigGroup = ["General"];
    tasks.writeConfig("launchers", launchers);

    // 새 막대를 다 만든 뒤에 옛것을 지운다: 중간에 멈춰도 막대가 없는 데스크탑이 되지 않는다
    old.forEach(function (p) { p.remove(); });
    return "placed";
}

/** 이 배치의 막대들: 칩 위젯이 있는 위 막대와 왼쪽 독. 사람이 따로 만든 막대는 뺀다 */
function ours() {
    return panels().filter(function (p) {
        return p.location === "top" && p.widgets(CHIPS).length > 0
            || p.location === "left" && p.widgets("org.kde.plasma.icontasks").length > 0 && p.widgets().length === 1;
    });
}

function unplace() {
    var mine = ours();
    if (!mine.length) return "none";
    var launchers = [];
    mine.forEach(function (p) { pinned(p).forEach(function (x) { if (launchers.indexOf(x) < 0) launchers.push(x); }); });
    // KDE 의 처음 막대와 같은 차례 (plasma-desktop 의 기본 배치): 시작 메뉴, 작업 표시줄, 트레이, 시계, 바탕화면 보기
    var panel = new Panel("org.kde.panel");
    panel.location = "bottom";
    panel.addWidget("org.kde.plasma.kickoff");
    panel.addWidget("org.kde.plasma.pager");
    var tasks = panel.addWidget("org.kde.plasma.icontasks");
    tasks.currentConfigGroup = ["General"];
    tasks.writeConfig("launchers", launchers);
    panel.addWidget("org.kde.plasma.marginsseparator");
    panel.addWidget("org.kde.plasma.systemtray");
    panel.addWidget("org.kde.plasma.digitalclock");
    panel.addWidget("org.kde.plasma.showdesktop");
    mine.forEach(function (p) { p.remove(); });
    return "unplaced";
}

print(typeof UNPLACE !== "undefined" && UNPLACE ? unplace() : place());
