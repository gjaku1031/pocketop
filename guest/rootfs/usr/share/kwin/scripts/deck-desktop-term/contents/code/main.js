// Deck 바탕 터미널 (#422). 원본: 저장소 guest/rootfs/usr/share/kwin/scripts/deck-desktop-term (APK 가 게스트에 맞춘다).
// 바탕 터미널 = 지킴이(/usr/local/lib/deck/deck-desktop-term)가 띄우는 ghostty 창 하나 (class deck.desktop-term).
// 창 모양(최대화·테두리 없음·keep-below·작업 표시줄·독·Alt+Tab 에서 뺌)은 KWin 창 규칙(deck-desktop 이 kwinrulesrc 에 씀)이 정하고,
// 이 스크립트는 '내린 창' 목록을 쥔다: 한 번만 도는 스크립트는 다음 누름까지 그 목록을 남기지 못해 KWin 에 늘 떠 있는 스크립트로 둔다.
//  - DeckDesktopTerm (Alt+T·독의 터미널 아이콘 → deck-toggle terminal): 다른 창을 내리고 바탕 터미널에 키보드를 준다.
//    바탕 터미널이 앞이고 보이는 다른 창이 없으면, 내렸던 창을 되돌린다.
//  - DeckDesktopTermFront (deck-toggle terminal front): 늘 보이기만 한다.
// 둘 다 단축키 없이 등록하고 deck-toggle 이 kglobalaccel invokeShortcut 으로 부른다 (Alt+T 는 deck-toggle 이 지킴이도 깨우려고 쥔다).
// 시험: tools/rootfs/desktop-term-test.sh (가짜 workspace 로 node 에서 돈다)
const CLASS = "deck.desktop-term";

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

function toggle() {
    const t = term();
    if (!t) return;
    if (workspace.activeWindow === t && lowered.length && !visibleOthers().length) restore();
    else show(t);
}

function front() {
    const t = term();
    if (t) show(t);
}

workspace.windowRemoved.connect((w) => { lowered = lowered.filter((x) => x !== w); });

// 데스크탑이 뜨면 바탕 터미널에 키보드를 준다 (처음 한 번: 지킴이가 다시 띄운 창은 KWin 의 보통 규칙대로)
let firstSeen = false;
workspace.windowAdded.connect((w) => {
    if (firstSeen || !isTerm(w)) return;
    firstSeen = true;
    workspace.activeWindow = w;
});

registerShortcut("DeckDesktopTerm", "Pocketop: 바탕 터미널 보이기·되돌리기", "", toggle);
registerShortcut("DeckDesktopTermFront", "Pocketop: 바탕 터미널 보이기", "", front);
