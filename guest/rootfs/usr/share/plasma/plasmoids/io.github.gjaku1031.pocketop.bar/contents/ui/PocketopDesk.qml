/*
 * Pocketop: 데스크탑 바탕 위의 위젯 카드들 (pocketop #160). 막대의 칩과 같은 그리기 목록을 세로로 쌓는다 (android ui/DeskCard.java).
 * 사람이 크기를 바꾸기 전까지는 카드가 다 들어가게 키를 늘린다 (줄이지는 않는다: 값이 오갈 때마다 출렁이지 않게). 그래도 넘치면 안에서 굴리고,
 * 가려진 쪽에 어두운 띠와 화살표를 보인다.
 */
pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Window

Flickable {
    id: view
    /** [{id, w, h, ops, press}, …] */
    property var cards: []
    property string family: "Pretendard"
    property bool stale: false
    /** 카드 사이 */
    readonly property int gap: 10
    readonly property real cardsW: cards.reduce((w, c) => Math.max(w, c.w), 0)
    readonly property real cardsH: cards.reduce((h, c) => h + c.h + gap, 0) - (cards.length ? gap : 0)
    /** 편집 모드다: 여기서 키가 바뀌면 사람이 한 것이다 */
    property bool editing: false
    /** 저절로 맞춘 마지막 키 (0 = 아직, -1 = 사람이 정했다) */
    property int fitted: 0
    signal fit(int h)
    /** 화면 아래로 나가지 않는 키 */
    function room() { return Screen.virtualY + Screen.height - mapToGlobal(0, 0).y - 60; }
    /** 편집 중에는 사람이 줄일 수 있게 놓아 준다. editing 을 바로 쓰지 않는다: 편집이 끝날 때 크기를 견주기도 전에 KDE 가 키를 되돌린다 */
    property bool loose: editing
    /** 요구할 키 */
    readonly property int wantH: loose || fitted < 0 || !want ? 60 : want
    property int want: 0
    function grow() {
        if (editing || fitted < 0 || !cards.length || height <= 0) return;
        want = Math.max(60, Math.min(Math.ceil(cardsH), Math.floor(room())));
        settle.restart();
    }
    /** 편집을 시작할 때의 크기 (폭이 0 = 편집 중이 아니다) */
    property size before: Qt.size(0, 0)
    onEditingChanged: {
        if (editing) { before = Qt.size(width, height); loose = true; return; }
        const w = before.width, h = before.height;   // 크기 값은 속성을 가리켜서, 통째로 담아 두면 아래 줄에서 함께 비워진다
        before = Qt.size(0, 0);
        if (fitted >= 0 && w > 0 && (Math.abs(width - w) > 1 || Math.abs(height - h) > 1)) { settle.stop(); fit(-1); }
        loose = false;
        grow();
    }
    // 위젯은 편집 모드에서 놓는다: 놓인 크기가 자리 잡은 뒤의 것부터 견준다
    Timer { interval: 700; running: true; onTriggered: if (view.editing && !view.before.width) view.before = Qt.size(view.width, view.height) }
    onCardsHChanged: grow()
    onHeightChanged: if (!want) grow()
    Timer { id: settle; interval: 500; onTriggered: if (!view.editing && view.fitted >= 0) view.fit(Math.round(view.height)) }
    /** 카드를 눌렀다 */
    signal pressed(string id, Item card)

    contentWidth: column.width
    contentHeight: column.height
    clip: true
    boundsBehavior: Flickable.StopAtBounds
    interactive: contentHeight > height
    opacity: stale ? 0.5 : 1

    Column {
        id: column
        spacing: view.gap
        Repeater {
            // 막대의 칩처럼 수만 모델로 둔다: 제 글이 바뀐 카드만 다시 그린다
            model: view.cards.length
            delegate: PocketopOps {
                id: card
                required property int index
                readonly property string json: JSON.stringify(view.cards[index] || {})
                readonly property var value: JSON.parse(json)
                width: value.w || 0
                height: value.h || 0
                ops: value.ops || []
                family: view.family
                MouseArea {
                    anchors.fill: parent
                    enabled: card.value.press === true
                    cursorShape: enabled ? Qt.PointingHandCursor : Qt.ArrowCursor
                    onClicked: view.pressed(card.value.id, card)
                }
            }
        }
    }

    // 더 있다는 표시: 굴려 볼 것이 남은 쪽에. Flickable 안에 두면 함께 굴러가므로 부모를 view 로 한다
    component More: Rectangle {
        id: more
        property bool up: false
        parent: view
        z: 1
        width: Math.min(view.width, view.cardsW)
        height: 28
        radius: 12
        y: up ? 0 : view.height - height
        visible: up ? !view.atYBeginning : view.contentHeight - view.contentY - view.height > 1
        gradient: Gradient {
            GradientStop { position: more.up ? 0.45 : 0; color: more.up ? "#f011111b" : "#0011111b" }
            GradientStop { position: more.up ? 1 : 0.55; color: more.up ? "#0011111b" : "#f011111b" }
        }
        Text {
            anchors.horizontalCenter: parent.horizontalCenter
            y: more.up ? 2 : more.height - height - 2
            text: more.up ? "▲" : "▼"
            color: "#cdd6f4"
            font.pixelSize: 12
        }
    }
    More { objectName: "up"; up: true }
    More { objectName: "down" }
}
