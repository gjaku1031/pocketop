// 짝지은 앱의 창을 앞으로, 이미 앞이면 내린다. bin/launcher 가 KWin 에 한 번 돌린다. 앞에 const names(소문자) 를 붙인다.
(function () {
    const is = (w) => names.indexOf((w.desktopFileName || "").toLowerCase()) >= 0 || names.indexOf((w.resourceClass || "").toLowerCase()) >= 0;
    const ws = workspace.stackingOrder.filter((w) => w.normalWindow && !w.skipTaskbar && is(w));
    if (!ws.length) return;
    const active = workspace.activeWindow;
    if (active && ws.indexOf(active) >= 0 && !active.minimized) { ws.forEach((w) => { w.minimized = true; }); return; }
    ws.forEach((w) => { w.minimized = false; });
    workspace.activeWindow = ws[ws.length - 1];
})();
