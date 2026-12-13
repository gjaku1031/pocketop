// 터미널의 창 (KWin 스크립트). 앱의 옛 손질(guest/rootfs/usr/share/kwin/scripts/deck-desktop-term)에서 옮겼다.
// 바탕 터미널 = bin/desktop-terminal 이 띄우는 ghostty 창 하나 (class deck.desktop-term).
// 옛 손질은 모양을 KWin 창 규칙(kwinrulesrc)으로 정했다. 여기서는 스크립트가 정한다: 사용자의 규칙 파일을 고치지 않고, 스크립트가 없어지면 함께 풀린다.
//  - DeckDesktopTerm (desktop-terminal toggle): 다른 창을 내리고 바탕 터미널에 키보드를 준다.
//    바탕 터미널이 앞이고 보이는 다른 창이 없으면, 내렸던 창을 되돌린다.
//    바탕 터미널이 없으면 보통 창(WINDOWS)의 차례다: 앞에 있으면 내리고, 아니면 앞으로 가져온다. 여는 것은 bin/desktop-terminal 이 한다.
// 단축키 없이 등록하고 bin/desktop-terminal 이 kglobalaccel invokeShortcut 으로 부른다: 키는 실행 항목이 쥔다 (설정에서 바꾸고, 지우면 풀린다).
// 시험: tools/rootfs/desktop-term-test.sh (가짜 workspace 로 node 에서), starter-test.sh (진짜 KWin 에서)
const CLASS = "deck.desktop-term";
const WINDOWS = ["pocketop.ghostty", "com.mitchellh.ghostty"];   // 우리가 연 보통 창, 시작 메뉴에서 연 ghostty
const FULL = 3;   // KWin 의 MaximizeFull

function isTerm(w) { return (w.resourceClass || "").toLowerCase() === CLASS; }

/** 바탕 터미널 창 (없으면 null). 둘이면(다른 길로 연 같은 class 창) 맨 위 것 */
function term() {
    const ts = workspace.stackingOrder.filter(isTerm);
    return ts.length ? ts[ts.length - 1] : null;
}

/** 지금 보이는 다른 창 (아래 → 위). 바탕 터미널은 keep-below 라 보이는 다른 창은 모두 그 위에 있다 */
function visibleOthers() {
    return workspace.stackingOrder.filter((w) => w.normalWindow && !isTerm(w) && !w.minimized && w.minimizable);
}

/** 내린 창 (아래 → 위). 되돌리면 비운다 */
let lowered = [];

function show(t) {
    const now = visibleOthers();
    // 보이는 창이 없으면 앞서 내린 목록을 남긴다 (줄 누름 뒤 Alt+T 로 되돌릴 수 있게)
    if (now.length) lowered = now;
    now.forEach((w) => { w.minimized = true; });
    workspace.activeWindow = t;
}

function restore() {
    const back = lowered.filter((w) => workspace.stackingOrder.indexOf(w) >= 0);
    lowered = [];
    back.forEach((w) => { w.minimized = false; });   // 아래 것부터: 맨 위였던 창이 다시 맨 위
    if (back.length) workspace.activeWindow = back[back.length - 1];
}

function toggleWindows() {
    const ws = workspace.stackingOrder.filter((w) => w.normalWindow && WINDOWS.indexOf((w.resourceClass || "").toLowerCase()) >= 0);
    if (!ws.length) return;
    const down = ws.indexOf(workspace.activeWindow) >= 0 && !workspace.activeWindow.minimized;
    ws.forEach((w) => { w.minimized = down; });
    if (!down) workspace.activeWindow = ws[ws.length - 1];
}

function toggle() {
    const t = term();
    if (!t) { toggleWindows(); return; }
    if (workspace.activeWindow === t && lowered.length && !visibleOthers().length) restore();
    else show(t);
}

/** 바탕에 붙인다: 위 막대 아래를 채우고, 테두리 없이, 늘 다른 창의 아래, 작업 표시줄과 Alt+Tab 에서 빼고, 최소화하지 않는다 (바탕이 비지 않게) */
function adopt(w) {
    if (!isTerm(w)) return;
    const settle = () => {
        if (w.minimized) w.minimized = false;
        if (!w.keepBelow) w.keepBelow = true;
        if (w.maximizeMode !== FULL) w.setMaximize(true, true);
    };
    w.noBorder = true;
    w.skipTaskbar = w.skipPager = w.skipSwitcher = true;
    settle();
    [w.minimizedChanged, w.keepBelowChanged, w.maximizedChanged].forEach((s) => s.connect(settle));
}

workspace.windowRemoved.connect((w) => { lowered = lowered.filter((x) => x !== w); });

// 데스크탑이 뜨면 바탕 터미널에 키보드를 준다 (처음 한 번: 앱이 다시 띄운 창은 KWin 의 보통 규칙대로)
let firstSeen = false;
workspace.windowAdded.connect((w) => {
    adopt(w);
    if (firstSeen || !isTerm(w)) return;
    firstSeen = true;
    workspace.activeWindow = w;
});

// 스크립트를 나중에 읽었을 때 (확장을 올릴 때): 이미 떠 있는 창
workspace.stackingOrder.forEach((w) => { if (isTerm(w)) { firstSeen = true; adopt(w); } });

registerShortcut("DeckDesktopTerm", "Pocketop: show the terminal, or bring the windows back", "", toggle);
