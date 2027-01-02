// 위 막대에서 열리는 창(앱 메뉴 등)이 키를 받는지를 입력기 pocketop-ime 에 알린다 (pocketop F-171, UPSTREAM.md U-72).
// 앱 메뉴는 열렸을 때 검색칸에 포커스를 주지 않아, 입력기는 글을 받을 곳이 있는 줄 모른다
const IME = "io.github.gjaku1031.pocketop.Ime";
function tell(w) { callDBus(IME, "/", IME, "Popup", w && w.appletPopup && w.caption === "plasmashell" ? "1" : "0"); }
workspace.windowActivated.connect(tell);
