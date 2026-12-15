/*
 * Pocketop: 위 막대 칩 아이콘의 움직임 (#429). Pocketop 은 상태만 보낸다 (칩 "anim": {spin: bool}, 규격 3.6 의 spin,
 * android ui/DesktopBar.Anim). 여기서는 그 상태로 각도만 셈하고, main.qml 이 조각 그림(PocketopOps)에 변환으로 준다:
 * 조각은 값이 바뀔 때 한 번 그려 둔 Canvas 라 움직이는 동안에도 다시 그리지 않고 각도만 바뀐다.
 *   spin = 조각 "spin" 이 가운데를 축으로 늘 같은 빠르기로 천천히 돈다. 한 박자에 12도 = 6초에 한 바퀴 (사용자 12-07)
 * 다른 조각은 움직이지 않는다: 그리기 목록이 나눠 보내도 제자리에 그린다. 눈꺼풀 조각(lids)은 그리지 않는다.
 * 박자(tick)는 main.qml 의 타이머 하나가 준다. 멈춰 있으면 그 타이머가 돌지 않는다: 위젯은 값이 바뀔 때 말고는 다시 그리지 않는다 (#421 B11).
 */
import QtQuick

QtObject {
    id: m
    /** 조각 spin 이 돈다 */
    property bool spin: false

    /** 박자 (main.qml 이 움직일 때만 늘린다) */
    property int tick: 0
    /** 한 박자에 도는 각도: 200ms 박자에 12도 = 6초에 한 바퀴 */
    readonly property real step: 12

    /** 각도 (도) */
    property real angle: 0

    /** 조각의 각도 (도): 조각 spin 만 돈다 */
    function turn(part) { return part === "spin" ? m.angle : 0; }

    /** 조각이 보이나: 눈꺼풀은 그리지 않는다 */
    function shows(part) { return part !== "lids"; }

    onTickChanged: if (m.spin) m.angle = (m.angle + m.step) % 360
    // 멈추면 제자리 모양
    onSpinChanged: if (!m.spin) m.angle = 0
}
