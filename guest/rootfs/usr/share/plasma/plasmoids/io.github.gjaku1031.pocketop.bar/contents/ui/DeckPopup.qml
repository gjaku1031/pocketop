/*
 * Deck: 칩을 누르면 그 아래에 뜨는 창 (#421 B3): 연결 목록 · 머신 모니터링 · Claude 사용량 (모두 보기만, 연결 목록은 #412 ② 에서 되살림).
 * 틀 없는 Plasma 창 안에 Deck 이 적어 보낸 그리기 목록(틀·그림자 포함)을 그린다: 옛 모니터 상단 바의 창과 같은 코드에서 나온 것.
 * 바깥 클릭·Esc 로 닫힌다. 값이 오래됐으면 창 머리에 노란 '마지막 값 · n분 전' 줄.
 */
pragma ComponentBehavior: Bound

import QtQuick
import org.kde.plasma.core as PlasmaCore

PlasmaCore.Dialog {
    id: pop

    /** 창 그리기 ({w, h, ops, at}, 없으면 null) */
    property var panel: null
    /** 오래된 값이면 그 글 ('마지막 값 · 3분 전'), 아니면 "" */
    property string staleText: ""
    property string family: "Pretendard"
    /** 지금 (벽시계 ms): 창 안 '3분 전'·'1h56m' 을 채운다 */
    property real now: Date.now()
    /** 노란 글 색 (Palette.YELLOW, mac-desktop-test 가 견준다) */
    readonly property color yellow: "#f9e2af"
    readonly property color base: "#1e1e2e"
    readonly property color surface1: "#45475a"
    /** 오래됨 줄 높이 (창 머리, 그 아래 창이 내려간다) */
    readonly property int staleH: pop.staleText ? 36 : 0

    type: PlasmaCore.Dialog.PopupMenu
    flags: Qt.WindowStaysOnTopHint
    location: PlasmaCore.Types.Floating
    backgroundHints: PlasmaCore.Dialog.NoBackground
    hideOnWindowDeactivate: true

    mainItem: Item {
        id: body
        // 그림자 자리 (Panel.SHADOW_X·Y) 만큼 더 크다
        width: pop.panel ? pop.panel.w + 4 : 1
        height: (pop.panel ? pop.panel.h + 6 : 1) + pop.staleH
        focus: true

        Keys.onPressed: event => {
            if (event.key === Qt.Key_Escape) { pop.visible = false; event.accepted = true; }
        }

        DeckOps {
            id: ops
            y: pop.staleH
            now: pop.now
            width: body.width
            height: pop.panel ? pop.panel.h + 6 : 0
            family: pop.family
            ops: pop.panel ? pop.panel.ops : []
        }

        // 값이 오래됨: Deck 이 꺼졌거나 쓰지 못한다 (#421 사용자 결정). 창 머리에 창과 같은 너비·틀(BASE, 반지름 12, SURFACE1 1.5)로
        Rectangle {
            visible: !!pop.staleText
            width: pop.panel ? pop.panel.w : 0
            height: pop.staleH - 4
            radius: 12
            color: pop.base
            border.color: pop.surface1
            border.width: 1.5
            Text {
                id: stale
                anchors.verticalCenter: parent.verticalCenter
                x: 16
                text: pop.staleText
                color: pop.yellow
                font.family: pop.family
                font.pixelSize: 12
                font.weight: Font.Medium
                font.features: { "tnum": 1 }
            }
        }
    }

    // 키(Esc)를 받으려면 창이 앞이어야 한다
    onVisibleChanged: if (visible) { pop.requestActivate(); body.forceActiveFocus(); }
}
