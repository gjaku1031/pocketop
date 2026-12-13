// 바탕화면을 터미널과 같은 단색으로, 또는 그 앞의 그림으로. bin/desktop-terminal 이 evaluateScript 로 돌린다.
// 앞에 var COLOR(놓을 색 "#rrggbb", 비면 되돌린다), BEFORE(앞에 놓은 색, 처음이면 "") 를 붙인다. 다 했으면 ok 를 찍는다.
// 사람이 고른 그림이나 색은 건드리지 않는다: 기본 그림인 것과 우리가 놓은 색 그대로인 것만.
var DEFAULTS = ["/wallpapers/KubuntuBlack", "/wallpapers/Next"];
desktops().forEach(function (d) {
    var ours;
    if (BEFORE) {
        d.currentConfigGroup = ["Wallpaper", "org.kde.color", "General"];
        ours = d.wallpaperPlugin === "org.kde.color" && String(d.readConfig("Color")) === BEFORE;
    } else {
        d.currentConfigGroup = ["Wallpaper", "org.kde.image", "General"];
        var image = String(d.readConfig("Image") || "");
        ours = d.wallpaperPlugin === "org.kde.image" && (image === "" || DEFAULTS.some(function (x) { return image.indexOf(x) >= 0; }));
    }
    if (!ours) return;
    d.wallpaperPlugin = COLOR ? "org.kde.color" : "org.kde.image";
    if (!COLOR) return;
    d.currentConfigGroup = ["Wallpaper", "org.kde.color", "General"];
    d.writeConfig("Color", COLOR);
});
print("ok");
