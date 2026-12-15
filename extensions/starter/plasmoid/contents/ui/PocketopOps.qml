/*
 * Pocketop: Pocketop 앱이 적어 보낸 그리기 목록을 그대로 그린다 (#421). 목록의 꼴은 android ui/PaintOps.java:
 * 칩·창의 자리는 앱의 그리기 코드가 셈해 적은 것이라, 여기서는 셈하지 않는다.
 * 도형은 Canvas 하나에, 글은 Text 로 (숫자 고른 폭 tnum: Canvas 글은 글꼴 기능을 못 켠다). 글은 늘 도형 위에 온다.
 * 목록의 ["k", 조각, cx, cy] 뒤는 움직일 조각이다 (#429): 이 그림은 part 의 것만 그리고, 조각마다 main.qml 이 PocketopOps 를 하나 더 둔다.
 */
pragma ComponentBehavior: Bound

import QtQuick

Item {
    id: view
    /** 그리기 목록 (배열의 배열) */
    property var ops: []
    /** 그릴 조각 ("" = 움직이지 않는 그림, #429) */
    property string part: ""
    /** ops 가운데 이 조각의 것 */
    readonly property var mine: {
        const out = [], all = view.ops || [];
        let cur = "";
        for (const o of all) {
            if (o[0] === "k") cur = o[1];
            else if (cur === view.part) out.push(o);
        }
        return out;
    }
    /** 시계 자리("c")에 넣을 글 */
    property string clockText: ""
    /** 지금 (벽시계 ms): 지난·남은 시간 글("a")을 채운다 */
    property real now: Date.now()
    /** Pretendard 글꼴 이름 (FontLoader 가 읽은 것, 못 읽으면 기본 글꼴) */
    property string family: "Pretendard"

    readonly property var weights: [Font.Normal, Font.Medium, Font.Bold]

    // android usage/ClaudeUsage.ago·remaining 과 같은 꼴 (PocketopPaint.since)
    function ago(sec) {
        if (sec < 60) return "방금";
        if (sec < 3600) return Math.floor(sec / 60) + "분 전";
        if (sec < 86400) return Math.floor(sec / 3600) + "시간 전";
        return Math.floor(sec / 86400) + "일 전";
    }
    function remaining(sec) {
        const m = Math.floor(Math.max(0, sec) / 60);
        if (m < 1) return "<1m";
        if (m < 60) return m + "m";
        const h = Math.floor(m / 60);
        if (h < 24) return h + "h" + (m % 60) + "m";
        return Math.floor(h / 24) + "d" + (h % 24) + "h";
    }
    /** "a" 항목의 글 */
    function since(o) {
        const sec = Math.trunc((o[1] === "ago" ? view.now - o[2] : o[2] - view.now) / 1000);
        return o[3] + (o[1] === "ago" ? ago(Math.max(0, sec)) : remaining(sec)) + o[4];
    }

    onMineChanged: shapes.requestPaint()

    Canvas {
        id: shapes
        anchors.fill: parent
        onPaint: {
            const c = getContext("2d");
            c.reset();
            const ops = view.mine;
            for (let i = 0; i < ops.length; i++) {
                const o = ops[i];
                switch (o[0]) {
                case "r":
                    c.fillStyle = o[6];
                    c.beginPath();
                    if (o[5] > 0) c.roundedRect(o[1], o[2], o[3] - o[1], o[4] - o[2], o[5], o[5]);
                    else c.rect(o[1], o[2], o[3] - o[1], o[4] - o[2]);
                    c.fill();
                    break;
                case "s":
                    c.strokeStyle = o[7];
                    c.lineWidth = o[6];
                    c.beginPath();
                    c.roundedRect(o[1], o[2], o[3] - o[1], o[4] - o[2], o[5], o[5]);
                    c.stroke();
                    break;
                case "l":
                    c.strokeStyle = o[6];
                    c.lineWidth = o[5];
                    c.lineCap = "round";
                    c.beginPath();
                    c.moveTo(o[1], o[2]);
                    c.lineTo(o[3], o[4]);
                    c.stroke();
                    break;
                case "p": {
                    const polys = o[1], dx = o[2], dy = o[3], s = o[4];
                    c.fillStyle = o[5];
                    c.fillRule = Qt.OddEvenFill;
                    c.beginPath();
                    for (const p of polys) {
                        c.moveTo(p[0] * s + dx, p[1] * s + dy);
                        for (let k = 2; k < p.length; k += 2) c.lineTo(p[k] * s + dx, p[k + 1] * s + dy);
                        c.closePath();
                    }
                    c.fill();
                    break;
                }
                }
            }
        }
    }

    Repeater {
        model: view.mine.filter(o => o[0] === "t" || o[0] === "c" || o[0] === "a")
        delegate: Text {
            required property var modelData
            readonly property string kind: modelData[0]
            // "t": [t, 글, x, 기준선, 크기, 굵기, 색, 오른쪽] · "c": [c, x, 기준선, 크기, 굵기, 색, 오른쪽]
            // "a": [a, ago|left, 벽시계 ms, 앞, 뒤, x, 기준선, 크기, 굵기, 색, 오른쪽]
            readonly property int at: kind === "c" ? 1 : kind === "a" ? 5 : 2
            text: kind === "c" ? view.clockText : kind === "a" ? view.since(modelData) : modelData[1]
            font.family: view.family
            font.pixelSize: modelData[at + 2]
            font.weight: view.weights[modelData[at + 3]]
            font.features: { "tnum": 1 }
            color: modelData[at + 4]
            renderType: Text.NativeRendering
            x: modelData[at + 5] ? modelData[at] - implicitWidth : modelData[at]
            y: modelData[at + 1] - baselineOffset
        }
    }
}
