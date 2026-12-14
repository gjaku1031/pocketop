/*
 * Deck: 이 화면의 바탕이 창에 다 가려졌나 (pocketop #160). 가려진 동안 Deck 이 바탕 위 위젯의 값을 읽지 않는다.
 * 최대화하거나 전체 화면인 창 하나면 가려진 것이다. 작은 창 여럿이 나눠 덮은 것은 세지 않는다: 위젯이 잠깐 더 돌 뿐이다.
 * 작업 표시줄에 없는 바탕 터미널은 여기서 보이지 않아 Deck 이 따로 본다 (android guest/DesktopTerminal.java).
 * plasma-workspace 의 모듈을 쓰므로 main.qml 이 Loader 로 따로 읽는다 (못 읽으면 가려지지 않은 것으로 친다).
 */
import QtQuick
import org.kde.kwindowsystem
import org.kde.taskmanager as TaskManager

Item {
    id: cover
    property rect screen
    readonly property bool covered: full && !KWindowSystem.showingDesktop
    property bool full: false

    TaskManager.VirtualDesktopInfo { id: desktops }
    TaskManager.ActivityInfo { id: activities }
    TaskManager.TasksModel {
        id: tasks
        groupMode: TaskManager.TasksModel.GroupDisabled
        filterByScreen: true
        screenGeometry: cover.screen
        filterByVirtualDesktop: true
        virtualDesktop: desktops.currentDesktop
        filterByActivity: true
        activity: activities.currentActivity
        filterMinimized: true
        onCountChanged: look.restart()
    }
    Connections { target: tasks; function onDataChanged() { look.restart(); } }
    /** 창의 수는 그대로인데 보는 자리가 바뀔 수 있다 */
    readonly property string place: [screen, desktops.currentDesktop, activities.currentActivity].join(" ")
    onPlaceChanged: look.restart()
    Timer {
        // 창 하나가 움직일 때 소식이 여럿 온다
        id: look
        running: true
        interval: 200
        onTriggered: {
            let f = false;
            for (let i = 0; i < tasks.count && !f; i++) {
                const at = tasks.makeModelIndex(i);
                f = tasks.data(at, TaskManager.AbstractTasksModel.IsMaximized) === true || tasks.data(at, TaskManager.AbstractTasksModel.IsFullScreen) === true;
            }
            cover.full = f;
        }
    }
}
