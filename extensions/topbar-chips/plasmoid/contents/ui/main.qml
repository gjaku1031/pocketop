/*
 * Deck: 데스크탑 위 막대의 Deck 위젯 (#418, #421). 옛 모니터 상단 바와 같은 칩·창을 그린다. 막대에 둘을 둔다 (설정 part):
 *   connect = 왼쪽 끝, 시작 메뉴 다음: [연결: 붙은 머신 이름] → 누르면 연결 목록 창 (보기만, #412 ②: 줄을 눌러 붙지 않는다.
 *             머신은 바탕 터미널에서 이름을 쳐서 붙는다, #422)
 *   status  = 오른쪽 끝, 트레이 다음: [머신 CPU·RAM] [Claude 5h·7d] [카메라] [마이크] [시계] → 머신·사용량 칩은 누르면 상세 창.
 *             카메라·마이크 칩은 쓰는 동안에만 온다. 칩의 차례와 켜고 끄기는 앱의 위젯 배치가 정하고, 여기서는 온 차례대로 그린다 (pocketop #159)
 *   확장의 칩(규격 3.6 의 desktop-bar-*, id 에 빗금)은 side 가 start 면 연결 칩 다음, end 면 머신 칩 앞. 누르면 제 창, 창이 없으면 앱에 알린다 (press)
 * 막대가 아니라 바탕에 놓으면 part 와 상관없이 바탕 위 위젯이다 (pocketop #160, 규격 3.6 의 desktop): 같은 파일의 desk 를 카드로 쌓고 (DeckDesk),
 *   창에 다 가려졌는지(DeckCover)를 앱에 알린다 (desk seen|covered). 누르면 막대의 칩과 같은 길로 창이 열린다.
 * 값은 Deck 앱이 /run/deck/deck-bar.json (v2) 에 쓴다 (원본 android ui/DesktopBar.java). 칩과 창은 모니터와 같은 그리기 코드가 적은
 * 그리기 목록이라 여기서는 자리를 셈하지 않고 그대로 그린다 (DeckOps). 글꼴은 Deck 이 게스트에 넣은 Pretendard (FontLoader).
 * 파일 읽기(XMLHttpRequest file://)는 deck-desktop 이 켠 QML_XHR_ALLOW_FILE_READ=1 이 있어야 된다.
 * 창이 열려 있는 동안 deck-bar-say open 이 떠서 Deck 소켓에 붙어 있고 5초마다 '열려 있음'을 보낸다 (python 은 창을 열 때 한 번만 뜬다):
 * Deck 이 그 값을 2초마다 새로 받아 쓴다 (15초 소식이 없거나 연결이 끊기면 닫힘). 닫을 때 그 프로세스를 놓고 close 를 보낸다.
 * 머신 칩 톱니바퀴와 사용량 칩 Claude 마스코트는 Deck 이 보낸 상태(칩 "anim")로 움직인다 (#429, DeckMotion): 멈춰 있으면 다시 그리지 않는다.
 * 값이 없으면 QML 이 같은 모양의 빈 칩을 그린다: 그 상수는 android Palette·TopBarLayout 과 같아야 한다 (tools/rootfs/mac-desktop-test.sh).
 */
pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import QtQuick.Window
import org.kde.plasma.plasmoid
import org.kde.plasma.core as PlasmaCore
import org.kde.plasma.plasma5support as P5Support
import org.kde.kirigami as Kirigami

PlasmoidItem {
    id: root

    readonly property bool deskPart: Plasmoid.formFactor === PlasmaCore.Types.Planar
    readonly property bool connectPart: !deskPart && Plasmoid.configuration.part === "connect"
    /** Deck 이 쓴 값 (없거나 깨졌으면 null) */
    property var bar: null
    property double now: Date.now()
    /** 열린 창 (connect·machine·usage·확장의 위젯 id, 없으면 "") */
    property string openId: ""
    /** 방금 닫힌 창과 그 때: 같은 칩을 다시 눌러 닫을 때, 바깥 클릭으로 먼저 닫힌 창을 다시 열지 않게 */
    property string closedId: ""
    property double closedAt: 0
    property string clockText: clock(Date.now())

    readonly property string source: "file:///run/deck/deck-bar.json"
    readonly property string say: "/usr/local/lib/deck/deck-bar-say"
    /** Deck 은 값이 같아도 30초마다 쓴다 (DesktopBarFile.ALIVE_MS). 그 세 배가 넘으면 오래된 값 */
    readonly property int staleMs: 100000
    readonly property bool stale: !bar || now - bar.at > staleMs

    // 값이 없을 때 그리는 빈 칩 (모니터 상단 바와 같은 값: Palette·TopBarLayout, mac-desktop-test 가 견준다)
    readonly property int barH: 34
    readonly property int pillInset: 4
    readonly property int pillRadius: 7
    readonly property int chipGap: 6
    readonly property int edge: 10
    readonly property int chipText: 14
    readonly property int chipPad: 20
    readonly property int chipMinW: 36
    // 칩 바탕 SURFACE0: 막대 바탕(CRUST)과 갈리게 (사용자 12-07)
    readonly property color pill: "#313244"
    readonly property color subtext0: "#a6adc8"
    readonly property color textColor: "#cdd6f4"

    Plasmoid.backgroundHints: PlasmaCore.Types.NoBackground

    // 클립보드 기록(Klipper): 트레이에서 뺀 클립보드 위젯 대신 여기서 띄운다 (#486, DeckClipboard.qml). 상태 위젯 하나에서만.
    // 플라즈마 비공개 모듈을 쓰므로 Loader 로 따로 읽는다 (못 읽어도 칩은 남는다)
    Loader { active: !root.connectPart && !root.deskPart; source: "DeckClipboard.qml" }
    preferredRepresentation: fullRepresentation

    // 바탕이 가려졌는지: 앱이 아는 것(desk.seen)과 다르면 알린다. 앱이 다시 떠도, 알린 것이 닿지 않아도 맞춰진다
    Loader {
        id: cover
        active: root.deskPart
        source: "DeckCover.qml"
        onLoaded: item.screen = Qt.binding(() => root.Plasmoid.containment.screenGeometry)
    }
    readonly property bool covered: !!cover.item && cover.item.covered
    property double toldAt: 0
    function tellCover() {
        toldAt = Date.now();
        tell("desk " + (covered ? "covered" : "seen"));
    }
    /** 값을 읽을 때마다. 방금 알린 것은 앱이 파일에 적을 틈을 준다 */
    function checkCover() {
        if (deskPart && bar && bar.desk && !stale && bar.desk.seen === covered && Date.now() - toldAt > 5000) tellCover();
    }
    onCoveredChanged: { if (bar && bar.desk) tellCover(); load(); }

    // 화면 틀 글꼴 (모니터와 같은 Pretendard 세 굵기, Deck 이 APK 에서 게스트에 넣는다: LinuxRuntime.UI_FONTS)
    FontLoader { id: fontRegular; source: "file:///usr/local/share/deck/fonts/Pretendard-Regular.otf" }
    FontLoader { source: "file:///usr/local/share/deck/fonts/Pretendard-Medium.otf" }
    FontLoader { source: "file:///usr/local/share/deck/fonts/Pretendard-Bold.otf" }
    readonly property string family: fontRegular.status === FontLoader.Ready ? fontRegular.font.family : Kirigami.Theme.defaultFont.family

    /**
     * "12.06 17:13 (일)": 폰의 시간대 (android TopBarLine.clock 과 같은 꼴, #61). 차이는 앱이 준다 (bar.zone = [지금, 다음에 바뀌는 때, 그 뒤],
     * TopBarLine.zone): 떠 있는 plasmashell 의 시간대는 뜰 때 굳는다. 값이 아직 없으면 그 굳은 것으로.
     * 요일은 앱의 언어로 온다 (bar.days, 일요일부터)
     */
    function clock(ms) {
        const z = bar && bar.zone;
        const offset = !z ? -new Date(ms).getTimezoneOffset() * 60000 : z[1] && ms >= z[1] ? z[2] : z[0];
        const d = new Date(ms + offset), p = n => (n < 10 ? "0" : "") + n;
        return p(d.getUTCMonth() + 1) + "." + p(d.getUTCDate()) + " " + p(d.getUTCHours()) + ":" + p(d.getUTCMinutes())
                + " (" + (bar && bar.days || "일월화수목금토")[d.getUTCDay()] + ")";
    }

    /** 마지막으로 읽은 글 */
    property string text: ""
    function load() {
        const x = new XMLHttpRequest();
        x.onreadystatechange = function () {
            if (x.readyState !== XMLHttpRequest.DONE) return;
            root.take(x.responseText);
            root.checkCover();
        };
        x.open("GET", root.source);
        x.send();
    }
    function take(t) {
        if (t === root.text) return;   // 1초마다 읽으니 같은 글은 풀지 않는다
        root.text = t;
        let b = null;
        try { b = JSON.parse(t); } catch (e) { b = null; }
        // 같은 글이면 넣지 않는다 (#421 B11: 다시 그리지 않게)
        if (b && b.v === 2 && (!root.bar || b.at !== root.bar.at)) { root.bar = b; root.clockText = root.clock(Date.now()); }
        if (root.openId && root.bar && !root.bar.panels[root.openId]) popup.visible = false;   // 확장이 지워졌거나 창을 더 내지 않는다
    }

    P5Support.DataSource {
        id: exec
        engine: "executable"
        onNewData: (source, data) => disconnectSource(source)
    }

    function tell(args) { exec.connectSource(root.say + " " + args); }

    /** 열린 창을 Deck 에 알리며 떠 있는 deck-bar-say (exec 의 출처 이름, 없으면 ""). 같은 이름이면 엔진이 새로 띄우지 않아 번호를 붙인다 */
    property string holding: ""
    /** 창을 바꾸는 중 (닫힘을 Deck 에 알리지 않는다) */
    property bool switching: false
    property int holdSeq: 0
    function hold(id) {
        release();
        holding = root.say + " open " + id + " " + (++holdSeq);
        exec.connectSource(holding);
    }
    function release() {
        if (!holding) return;
        exec.disconnectSource(holding);   // 엔진이 프로세스를 놓는다 (남아도 Deck 이 close 뒤의 그 연결을 끊는다)
        holding = "";
    }
    Timer {
        // 카메라·마이크 칩과 설정에서 바꾼 차례가 바로 보이게 1초. 바탕이 가려졌으면 드물게
        interval: root.covered ? 15000 : 1000
        running: true
        repeat: true
        triggeredOnStart: true
        onTriggered: { root.now = Date.now(); root.load(); }
    }

    Timer {
        // 시계: 분이 바뀔 때마다
        id: minute
        running: !root.deskPart
        interval: 60000 - Date.now() % 60000 + 50
        onTriggered: { root.clockText = root.clock(Date.now()); interval = 60000 - Date.now() % 60000 + 50; restart(); }
    }

    /** 칩을 눌렀다: 그 창을 열거나 (같은 칩이면) 닫는다 */
    function toggle(id, chip) {
        if (openId === id) { popup.visible = false; return; }
        if (closedId === id && Date.now() - closedAt < 400) return;   // 바깥 클릭으로 방금 닫힌 그 창
        if (!bar || !bar.panels) return;
        if (!bar.panels[id]) { if (id.indexOf("/") > 0) tell("press " + id); return; }
        // 다른 창으로 바꿈: 옛 창은 close 없이 닫는다 (새 open 이 Deck 에서 옛 주인을 끊는다. close 를 보내면 따로 뜬 프로세스라
        // 새 open 보다 늦게 닿아 새 창을 닫을 수 있다)
        if (openId) { switching = true; popup.visible = false; switching = false; }
        const p = bar.panels[id];
        const g = chip.mapToGlobal(0, 0);
        // 옛 모니터 상단 바처럼: 왼쪽 위젯의 창은 칩 왼쪽 끝에, 상세 창은 칩 오른쪽 끝에 맞춘다 (그 아래 4px).
        // 좌표는 논리 픽셀 (KDE 배율을 바꾸면 막대·칩·창이 함께 커진다). 화면 오른쪽·왼쪽 끝을 넘으면 안쪽으로 당긴다 (창 틀 그림자 +4 포함)
        const sx = chip.Screen.virtualX, sw = chip.Screen.width, sy = chip.Screen.virtualY, sh = chip.Screen.height;
        const want = connectPart || deskPart ? g.x : g.x + chip.width - p.w;
        popup.x = Math.round(Math.max(sx, Math.min(want, sx + sw - (p.w + 4))));
        // 바탕의 카드는 화면 아래쪽에도 있다: 아래에 자리가 없으면 위로
        const below = g.y + chip.height + 4;
        popup.y = Math.round(below + p.h + 6 <= sy + sh ? below : Math.max(sy, g.y - p.h - 10));
        openId = id;
        popup.visible = true;
        hold(id);
        console.log("deck-bar: 창 열림 " + id + " t=" + Date.now());
    }

    DeckPopup {
        id: popup
        family: root.family
        now: root.now
        panel: root.openId && root.bar && root.bar.panels ? root.bar.panels[root.openId] || null : null
        staleText: root.stale && root.bar ? "마지막 값 · " + Math.floor((root.now - root.bar.at) / 60000) + "분 전" : ""
        onVisibleChanged: if (!visible && root.openId) {
            console.log("deck-bar: 창 닫힘 " + root.openId + " t=" + Date.now());
            root.closedId = root.openId;
            root.closedAt = Date.now();
            root.openId = "";
            root.release();
            if (!root.switching) root.tell("close");
        }
    }

    /**
     * 오른쪽 칩들이 쓸 수 있는 화면 폭의 몫: 나머지는 시작 메뉴·연결 칩·전역 메뉴·트레이 몫.
     * 1280 폭에서 칩이 다 들어가고(머신·사용량·시계), 그보다 좁으면 B10 차례로 뺀다
     */
    readonly property real statusShare: 0.6
    /** 왼쪽 칩들의 몫: 확장의 칩이 전역 메뉴를 밀어내지 않게. 연결 칩은 넘쳐도 남는다 */
    readonly property real connectShare: 0.25
    /** 이 위젯이 그리는 칩들 (값의 차례). 좁으면 덧붙임 글 → 확장의 칩(뒤의 것부터) → 사용량 → 머신 차례로 뺀다 (#421 B10): 연결·시계는 늘 */
    readonly property var chips: !bar ? [] : bar.chips.filter(c => connectPart === (c.id === "connect" || c.side === "start"))
    function chipsWidth(list) { return Math.ceil(list.reduce((s, c) => s + c.w, 0) + chipGap * Math.max(0, list.length - 1) + (connectPart ? 0 : edge)); }
    /** 폭 avail 에 드는 칩들: 합은 한 번 세고 뺄 때마다 그 칩 몫만 덜어낸다 */
    function fit(avail) {
        let use = chips.map(c => ({ id: c.id, w: c.w, ops: c.ops, tip: c.tip, anim: c.anim, press: c.press }));
        let total = chipsWidth(use);
        if (total <= avail) return use;
        use = chips.map(c => c.short ? { id: c.id, w: c.short.w, ops: c.short.ops, tip: c.tip, anim: c.anim } : { id: c.id, w: c.w, ops: c.ops, tip: c.tip, anim: c.anim, press: c.press });
        total = chipsWidth(use);
        for (const id of chips.filter(c => c.side).map(c => c.id).reverse().concat(["usage", "machine"])) {
            if (total <= avail) break;
            const c = use.find(c => c.id === id);
            if (!c) continue;
            total -= c.w + chipGap;
            use = use.filter(x => x !== c);
        }
        return use;
    }

    fullRepresentation: deskPart ? desk : bars

    Component {
        id: desk
        DeckDesk {
            id: pile
            cards: root.bar && root.bar.desk ? root.bar.desk.cards : []
            stale: root.stale
            family: root.family
            // 처음 놓을 때의 크기. 카드가 오면 그 키까지 늘고 (wantH), 사람이 크기를 바꾼 뒤로는 사람의 것이다
            implicitWidth: 300
            implicitHeight: 260
            Layout.minimumWidth: 160
            Layout.minimumHeight: wantH
            editing: !!root.Plasmoid.containment && !!root.Plasmoid.containment.corona && root.Plasmoid.containment.corona.editMode
            fitted: root.Plasmoid.configuration.deskHeight
            onFit: h => root.Plasmoid.configuration.deskHeight = h
            Layout.preferredWidth: 300
            Layout.preferredHeight: 260
            onPressed: (id, card) => root.toggle(id, card)
            Text {
                // 앱이 바탕에 놓인 것을 알아채기까지 (15초마다 본다), 앱이 꺼졌을 때
                visible: !pile.cards.length
                text: "Pocketop —"
                font.family: root.family
                font.pixelSize: root.chipText
                font.weight: Font.Bold
                color: root.subtext0
            }
        }
    }

    Component { id: bars; Item {
        id: strip
        // 얼마나 보일지는 화면 폭으로 정하고 패널에는 그 폭을 그대로 요구한다: 패널이 몇 px 만 줄여도 칩 하나가 통째로 빠지지 않게
        // Screen.width 는 논리 픽셀이고 모니터를 바꿔 꽂으면 바뀐다: 그때 B10 숨김 차례를 새 폭으로 다시 고르고, 열린 창은 닫는다 (자리가 옛 화면 기준)
        readonly property var shown: root.fit(Screen.width * (root.connectPart ? root.connectShare : root.statusShare))
        readonly property real screenWidth: Screen.width
        onScreenWidthChanged: popup.visible = false
        Layout.preferredWidth: root.bar ? root.chipsWidth(shown) : empty.width + (root.connectPart ? 0 : root.edge)
        Layout.minimumWidth: Layout.preferredWidth
        Layout.preferredHeight: root.barH
        Layout.maximumHeight: root.barH
        opacity: root.stale ? 0.5 : 1

        // 값이 없음: 같은 모양의 빈 칩 ('연결' · 'Deck —' 과 시계)
        Row {
            id: empty
            visible: !root.bar
            anchors.verticalCenter: parent.verticalCenter
            spacing: root.chipGap
            Repeater {
                model: root.connectPart ? ["연결"] : ["Pocketop —", root.clockText]
                delegate: Rectangle {
                    required property string modelData
                    required property int index
                    readonly property bool isClock: index === 1
                    width: Math.max(root.chipMinW, label.implicitWidth + root.chipPad)
                    height: root.barH - 2 * root.pillInset
                    radius: root.pillRadius
                    color: root.pill
                    Text {
                        id: label
                        anchors.centerIn: parent
                        text: parent.modelData
                        font.family: root.family
                        font.pixelSize: root.chipText
                        font.weight: parent.isClock ? Font.Medium : Font.Bold
                        font.features: { "tnum": 1 }
                        color: parent.isClock ? root.textColor : root.subtext0
                    }
                }
            }
        }

        Row {
            visible: !!root.bar
            height: root.barH
            anchors.verticalCenter: parent.verticalCenter
            spacing: root.chipGap
            Repeater {
                // 칩 수만 모델로 둔다: 칩마다 제 JSON 글이 바뀔 때만 다시 그린다 (#421 B11, 같은 칩은 그대로)
                model: strip.shown.length
                delegate: Item {
                    id: chip
                    required property int index
                    readonly property string json: JSON.stringify(strip.shown[index] || {})
                    readonly property var modelData: JSON.parse(json)
                    readonly property bool opens: modelData.id === "connect" || modelData.id === "machine" || modelData.id === "usage" || modelData.press === true
                    width: modelData.w
                    height: root.barH
                    DeckOps {
                        anchors.fill: parent
                        ops: chip.modelData.ops
                        clockText: root.clockText
                        family: root.family
                    }
                    // 움직일 조각 (#429): 조각마다 그림 하나, 움직임은 변환으로만 (Canvas 를 다시 그리지 않는다). 값이 오래되면 멈춘다
                    readonly property var marks: (modelData.ops || []).filter(o => o[0] === "k" && o[1])
                    DeckMotion {
                        id: motion
                        tick: root.tick
                        spin: !root.stale && !!chip.modelData.anim && chip.modelData.anim.spin === true
                        working: !root.stale && !!chip.modelData.anim && !!chip.modelData.anim.working
                    }
                    Repeater {
                        model: chip.marks.length
                        delegate: DeckOps {
                            id: piece
                            required property int index
                            readonly property var mark: chip.marks[index]
                            width: chip.width
                            height: chip.height
                            ops: chip.modelData.ops
                            part: mark[1]
                            family: root.family
                            visible: motion.shows(piece.part)
                            transform: [
                                Rotation { origin.x: piece.mark[2]; origin.y: piece.mark[3]; angle: piece.part === "spin" ? motion.angle : 0 },
                                Translate { y: motion.offset(piece.part) }
                            ]
                        }
                    }
                    MouseArea {
                        anchors.fill: parent
                        enabled: chip.opens
                        cursorShape: chip.opens ? Qt.PointingHandCursor : Qt.ArrowCursor
                        onClicked: root.toggle(chip.modelData.id, chip)
                    }
                    PlasmaCore.ToolTipArea {
                        anchors.fill: parent
                        active: !!chip.modelData.tip
                        mainText: chip.modelData.tip || ""
                    }
                }
            }
        }
    } }

    /**
     * 칩 아이콘 박자 (#429, DeckMotion): 움직이는 칩(톱니가 돌거나 마스코트가 일함)이 있을 때만 200ms 마다 하나.
     * 둘이 이 박자 하나로 함께 움직여 막대 창은 초당 5번만 다시 합성된다. 값이 오래되면 멈춘다
     */
    property int tick: 0
    readonly property bool moving: !deskPart && !stale && chips.some(c => !!c.anim && (c.anim.spin === true || !!c.anim.working))
    Timer {
        interval: 200
        repeat: true
        running: root.moving
        onTriggered: root.tick++
    }

}
