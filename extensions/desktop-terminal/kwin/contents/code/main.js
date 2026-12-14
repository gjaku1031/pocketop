// 터미널의 창을 앞으로 가져오고 내린다 (KWin 스크립트).
//  - DeckDesktopTerm (desktop-terminal toggle): 앞에 있으면 내리고, 아니면 앞으로 가져온다. 여는 것은 bin/desktop-terminal 이 한다.
// 단축키 없이 등록하고 bin/desktop-terminal 이 kglobalaccel invokeShortcut 으로 부른다: 키는 실행 항목이 쥔다 (설정에서 바꾸고, 지우면 풀린다).
// 시험: tools/rootfs/desktop-term-test.sh (가짜 workspace 로 node 에서), desktop-ext-test.sh (진짜 KWin 에서)
const OLD = "deck.desktop-term";   // 1.0 이 바탕에 깔던 창
const WINDOWS = ["pocketop.ghostty", "com.mitchellh.ghostty", OLD];   // 우리가 연 창, 시작 메뉴에서 연 ghostty
const name = (w) => (w.resourceClass || "").toLowerCase();

function toggle() {
    const ws = workspace.stackingOrder.filter((w) => w.normalWindow && WINDOWS.indexOf(name(w)) >= 0);
    if (!ws.length) return;
    const down = ws.indexOf(workspace.activeWindow) >= 0 && !workspace.activeWindow.minimized;
    ws.forEach((w) => { w.minimized = down; });
    if (!down) workspace.activeWindow = ws[ws.length - 1];
}

// 1.0 에서 올렸을 때 떠 있던 창: 안의 셸이 살아 있다. 다른 창의 아래, 작업 표시줄 밖에 갇히지 않게 보통 창으로 푼다
workspace.stackingOrder.filter((w) => name(w) === OLD).forEach((w) => {
    w.keepBelow = w.noBorder = w.skipTaskbar = w.skipPager = w.skipSwitcher = false;
    w.setMaximize(false, false);
});

registerShortcut("DeckDesktopTerm", "Pocketop: show or minimize the terminal", "", toggle);
