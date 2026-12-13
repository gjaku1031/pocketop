/*
 * Deck: 위 막대 칩 아이콘의 움직임 (#429). Deck 은 상태만 보낸다 (칩 "anim": 머신 {spin: bool}, 사용량 {working: bool},
 * android ui/DesktopBar.Anim). 여기서는 그 상태로 각도·박자만 셈하고, main.qml 이 조각 그림(DeckOps)에 변환으로 준다:
 * 조각은 값이 바뀔 때 한 번 그려 둔 Canvas 라 움직이는 동안에도 다시 그리지 않고 자리·각도만 바뀐다.
 *   spin  = 머신 칩 톱니바퀴: CPU 30% 부터 가운데를 축으로 늘 같은 빠르기로 천천히 돈다. 한 박자에 12도 = 6초에 한 바퀴 (사용자 12-07)
 *   body·armL·armR·legA·legB·lids = Claude 마스코트 조각 (android MeterPaint.MASCOT_PART_NAMES): 통통 튀고 팔다리를 흔들고 가끔 눈을 감는다
 * 박자(tick)는 main.qml 의 타이머 하나가 준다: 톱니와 마스코트가 같은 박자에 움직여야 막대 창을 다시 합성하는 횟수가 늘지 않는다
 * (따로 돌면 두 박자의 합만큼 그린다. 폰에서 20+8번/초 = plasmashell 12.65%, 한 장에 약 4.5ms).
 * 멈춰 있으면(spin·working 둘 다 아님) 그 타이머가 돌지 않는다: 위젯은 값이 바뀔 때 말고는 다시 그리지 않는다 (#421 B11).
 */
import QtQuick

QtObject {
    id: m
    /** 톱니바퀴가 돈다 */
    property bool spin: false
    /** 마스코트가 움직인다 (붙은 머신의 에이전트가 일하는 중) */
    property bool working: false

    /** 박자 (main.qml 이 움직일 때만 늘린다) */
    property int tick: 0
    /** 톱니바퀴가 한 박자에 도는 각도: 200ms 박자에 12도 = 6초에 한 바퀴 */
    readonly property real step: 12

    /** 톱니바퀴 각도 (도) */
    property real angle: 0
    /** 마스코트 박자 0..3 */
    property int beat: 0
    /** 눈을 감았다 (눈꺼풀 조각이 보인다) */
    property bool blink: false
    /** 다음 눈 감기까지 남은 박자 (3~5초마다 한 박자) */
    property int untilBlink: 15

    // 박자마다 위아래 px (아래가 +): 몸 전체가 튀고, 팔은 엇갈려 흔들고, 다리는 두 짝이 번갈아 든다
    readonly property var hop: [0, -1, -2, -1]
    readonly property var armL: [0, -1, 0, 1]
    readonly property var armR: [0, 1, 0, -1]
    readonly property var legA: [0, -1, 0, 0]
    readonly property var legB: [0, 0, 0, -1]

    /** 조각의 세로 옮김 (px) */
    function offset(part) {
        if (part === "spin") return 0;
        const b = m.beat, h = m.hop[b];
        switch (part) {
        case "armL": return h + m.armL[b];
        case "armR": return h + m.armR[b];
        case "legA": return h + m.legA[b];
        case "legB": return h + m.legB[b];
        default: return h;   // body·lids
        }
    }

    /** 조각이 보이나: 눈꺼풀은 눈을 감을 때만 */
    function shows(part) { return part !== "lids" || m.blink; }

    onTickChanged: {
        if (m.spin) m.angle = (m.angle + m.step) % 360;
        if (!m.working) return;
        m.beat = (m.beat + 1) % 4;
        if (m.blink) {
            m.blink = false;
            m.untilBlink = 15 + Math.floor(Math.random() * 10);
        } else if (--m.untilBlink <= 0) {
            m.blink = true;
        }
    }
    // 멈추면 제자리 모양
    onSpinChanged: if (!m.spin) m.angle = 0
    onWorkingChanged: if (!m.working) { m.beat = 0; m.blink = false; }
}
