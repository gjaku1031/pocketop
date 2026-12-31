// Pocketop: KDE 의 처음 고정 아이콘에는 우리가 깔지 않는 프로그램(Discover, 브라우저)이 있어 빈 아이콘으로 보인다. 깔린 것만 둔다.
// plasmashell 이 사용자마다 처음 한 번만 돌린다. 사람이 이미 고친 것은 그대로 둔다
panels().forEach(panel => panel.widgets("org.kde.plasma.icontasks").forEach(widget => {
    widget.currentConfigGroup = ["General"];
    if (String(widget.readConfig("launchers", "")) === "")
        widget.writeConfig("launchers", ["preferred://filemanager", "applications:org.kde.konsole.desktop", "applications:systemsettings.desktop"]);
}));
