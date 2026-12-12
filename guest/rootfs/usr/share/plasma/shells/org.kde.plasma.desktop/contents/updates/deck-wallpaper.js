// Deck: 바탕화면을 바탕 터미널(ghostty) 배경과 같은 단색으로 (#489). 바탕 터미널이 꺼져도 뒤에 그림(KubuntuBlack)이 비치지 않게.
// - 색 = Deck ghostty 기본값 /usr/local/share/deck/ghostty.conf 의 `background` (ghostty 기본 배경을 그대로 적은 값).
//   갱신 스크립트는 파일을 읽지 못해 여기 다시 적는다: 둘이 같은지는 tools/rootfs/mac-desktop-test.sh 가 본다.
// - 바탕화면이 기본(그림 플러그인 org.kde.image 에 그림이 비었거나 KubuntuBlack)인 것만 바꾼다. 사용자가 고른 다른 그림·플러그인은 그대로.
// Plasma 갱신 스크립트라 사용자마다 한 번만 돈다 (plasmashellrc [Updates] performed): 그 뒤 사용자가 다른 바탕화면을 고르면 그대로 둔다.
// 원본: 저장소 guest/rootfs/usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/ (APK 가 게스트에 맞춘다, ADR-0024).
var COLOR = "40,44,52";   // #282c34 (KConfig 색 꼴 r,g,b)

desktops().forEach(function (d) {
    if (d.wallpaperPlugin !== "org.kde.image") return;
    d.currentConfigGroup = ["Wallpaper", "org.kde.image", "General"];
    var image = String(d.readConfig("Image") || "");
    if (image !== "" && image.indexOf("/wallpapers/KubuntuBlack") < 0) return;
    d.wallpaperPlugin = "org.kde.color";
    d.currentConfigGroup = ["Wallpaper", "org.kde.color", "General"];
    d.writeConfig("Color", COLOR);
});
