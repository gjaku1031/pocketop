// 1.0 이 단색으로 칠한 바탕화면을 앞의 그림으로 (bin/desktop-terminal 의 unpaint 가 evaluateScript 로 돌린다). 앞에 var COLOR(그때 놓은 색)를 붙인다.
// 색이 그대로인 것만: 그 뒤에 사람이 고른 그림이나 색은 건드리지 않는다. 다 했으면 ok 를 찍는다.
desktops().forEach(function (d) {
    d.currentConfigGroup = ["Wallpaper", "org.kde.color", "General"];
    if (d.wallpaperPlugin === "org.kde.color" && String(d.readConfig("Color")) === COLOR) d.wallpaperPlugin = "org.kde.image";
});
print("ok");
