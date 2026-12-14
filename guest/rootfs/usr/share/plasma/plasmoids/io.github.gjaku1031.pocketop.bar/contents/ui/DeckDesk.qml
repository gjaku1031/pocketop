/*
 * Deck: 데스크탑 바탕 위의 위젯 카드들 (pocketop #160). 막대의 칩과 같은 그리기 목록을 세로로 쌓는다 (android ui/DeskCard.java).
 * 자리가 모자라면 안에서 굴린다: 값에 따라 카드의 키가 달라지는데 사람이 정한 위젯의 크기는 바꾸지 않는다.
 */
pragma ComponentBehavior: Bound

import QtQuick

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
            delegate: DeckOps {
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
}
