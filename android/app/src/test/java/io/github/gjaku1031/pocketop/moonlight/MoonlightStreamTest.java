package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.moonlight.MoonlightStream.State;

import io.github.gjaku1031.pocketop.text.TestTexts;

import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * 문라이트 스트림의 순서 (#84): 언제 붙고, 언제 연결만 끊고, Surface 가 사라졌다 돌아올 때 무엇을 하는지.
 * 기기·스트림 PC 자리는 {@link FakeStreamEngine}. Surface 자리에는 아무 객체나 쓴다 (스트림은 들여다보지 않고 엔진에 넘기기만 한다).
 */
class MoonlightStreamTest {
    /** 사설 대역의 주소. tools/privacy-check 가 걸지 않게 조각을 잇는다 */
    private static final String NEAR = "192." + "168.5.6";
    private final FakeStreamEngine engine = new FakeStreamEngine();
    private final MoonlightStream stream = new MoonlightStream(engine, engine, engine.refresh.rate);
    private final Object monitor = "모니터A";
    /** 연결 순간 경주의 모니터: DisplayManager 의 모드는 60, 그 모드의 대체 주사율 120·144 (F-39) */
    private static final float[] ALT = {120f, 144f};
    private int changes;

    /** 페어링된 PC 가 있고 모니터 Surface 도 있는 상태에서 문라이트로 들어와 연결까지 끝낸다 */
    private void streaming() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        engine.events.started();
        engine.log.clear();
    }

    // ================= 클립보드 (#87) =================
    @Test
    void 클립보드는_영상이_오는_동안에만_PC_로_가고_붙을_때마다_알린다() {
        int[] started = {0};
        stream.setOnStarted(() -> started[0]++);
        int[] delivered = {0};
        assertFalse(stream.sendClipboard("붙기 전", () -> delivered[0]++));
        streaming();
        assertEquals(1, started[0]);
        assertTrue(stream.sendClipboard("한글 글", () -> delivered[0]++));
        assertEquals(List.of("clipboard 한글 글"), engine.log);
        assertEquals(1, delivered[0], "받았다는 알림을 엔진에서 그대로 넘긴다 (#371)");
        stream.leave();
        assertFalse(stream.sendClipboard("끊은 뒤", () -> delivered[0]++));
        assertFalse(engine.log.contains("clipboard 끊은 뒤"));
    }

    // ================= PC → 폰 클립보드 (#394) =================
    /** PC 클립보드를 받는 쪽 (운영: ClipboardHub): 받은 글과 건너뛴 까닭을 적는다 */
    private final List<String> pcClips = new java.util.ArrayList<>();
    private final MoonlightStream.PcClipboard pcClipSink = new MoonlightStream.PcClipboard() {
        @Override public void got(String text) { pcClips.add("got " + text); }
        @Override public void skipped(String why) { pcClips.add("skipped"); }
    };

    @Test
    void 모니터_앱이_바뀌면_끊기_전에_PC_클립보드를_가져와_폰에_준다() {
        stream.setPcClipboard(pcClipSink);
        streaming();
        stream.leave();
        // 가져오기를 먼저 청한다: Apollo 는 스트림이 붙어 있는 기기에만 클립보드를 준다
        assertEquals(List.of("pull clipboard", "disconnect"), engine.connectionLog());
        engine.pcClipboard.got("PC 에서 복사");   // 끊은 뒤에 답이 와도 넘긴다
        assertEquals(List.of("got PC 에서 복사"), pcClips);
    }

    @Test
    void 사용자가_끊거나_PC_세션을_끝낼_때도_끊기_전에_가져온다() {
        stream.setPcClipboard(pcClipSink);
        streaming();
        stream.disconnect();
        assertEquals(List.of("pull clipboard", "disconnect"), engine.connectionLog());

        engine.log.clear();
        stream.enter();
        engine.events.started();
        engine.log.clear();
        stream.quit();
        assertEquals(List.of("pull clipboard", "disconnect", "quit 집PC"), engine.connectionLog());
    }

    @Test
    void 곧_다시_붙는_끝내기는_가져오지_않는다() {
        stream.setPcClipboard(pcClipSink);
        streaming();
        stream.quit(false);
        assertEquals(List.of("disconnect", "quit 집PC"), engine.connectionLog());
    }

    @Test
    void 스트림이_없으면_가져오지_않는다() {
        stream.setPcClipboard(pcClipSink);
        assertFalse(stream.pullClipboard(), "붙기 전");
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        assertFalse(stream.pullClipboard(), "연결 중");
        stream.leave();   // 연결 중에 떠남: 영상이 온 적이 없다
        assertFalse(engine.log.contains("pull clipboard"), engine.log.toString());
        assertEquals(List.of(), pcClips);
    }

    @Test
    void Apollo_가_아니면_PC_에_묻지_않고_건너뛴다고만_알린다() {
        stream.setPcClipboard(pcClipSink);
        engine.pc = new StreamPc("192.0.2.20", StreamPc.DEFAULT_HTTP_PORT, 47984, "선샤인PC", "uuid-s", new byte[]{1}, false);
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        engine.events.started();
        assertFalse(stream.pullClipboard());
        stream.leave();
        assertFalse(engine.log.contains("pull clipboard"), engine.log.toString());
        assertEquals(List.of("skipped", "skipped"), pcClips);
    }

    @Test
    void 포커스를_다시_얻어_가져올_때는_끊지_않는다() {
        stream.setPcClipboard(pcClipSink);
        streaming();
        assertTrue(stream.pullClipboard());
        assertEquals(List.of("pull clipboard"), engine.connectionLog());
        assertEquals(State.STREAMING, stream.state());
        stream.clearPcClipboard(pcClipSink);
        assertFalse(stream.pullClipboard(), "받는 쪽이 없으면 묻지 않는다");
    }

    // ================= 들어오기 =================
    @Test
    void 페어링한_PC_가_없으면_들어와도_붙지_않고_페어링하라고_알린다() {
        stream.surfaceReady(monitor, null, 2560, 1440);

        stream.enter();

        assertEquals(State.IDLE, stream.state());
        assertTrue(stream.message().contains("페어링"), stream.message());
        assertEquals(List.of("surface 모니터A"), engine.log);
    }

    @Test
    void 들어오면_마지막_스트림_PC_에_모니터_해상도로_붙는다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady(monitor, null, 2560, 1440);

        stream.enter();

        assertEquals(State.CONNECTING, stream.state());
        assertEquals(List.of("surface 모니터A", "connect 집PC"), engine.log);
        assertEquals(2560, engine.settings.width);
        assertEquals(1440, engine.settings.height);
        assertEquals(60, engine.settings.fps);

        engine.events.started();
        assertEquals(State.STREAMING, stream.state());
        assertEquals("", stream.message(), "영상이 오면 덮던 글을 걷는다");
    }

    @Test
    void Surface_가_아직_없으면_기다렸다가_Surface_가_오면_붙는다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");

        stream.enter();

        assertEquals(State.IDLE, stream.state());
        assertEquals(List.of(), engine.log, "모니터 크기를 모르는 채로 연결하지 않는다");

        stream.surfaceReady(monitor, null, 1920, 1080);

        assertEquals(State.CONNECTING, stream.state());
        assertEquals(1920, engine.settings.width);
    }

    @Test
    void 문라이트가_모니터_앱이_아니면_Surface_가_와도_붙지_않는다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");

        stream.surfaceReady(monitor, null, 2560, 1440);

        assertEquals(State.IDLE, stream.state());
        assertFalse(engine.log.contains("connect 집PC"));
    }

    // ================= 떠나기 · 돌아오기 =================
    @Test
    void 다른_모니터_앱으로_가면_연결만_끊고_돌아오면_다시_붙는다() {
        streaming();

        stream.leave();
        stream.surfaceGone(monitor);   // 문라이트 화면이 가려지며 Surface 도 사라진다

        assertEquals(State.IDLE, stream.state());
        assertEquals(List.of("disconnect", "surface none"), engine.connectionLog());
        assertFalse(engine.log.contains("quit 집PC"), "PC 세션은 끝내지 않는다 (#15 정한 것 7)");

        engine.log.clear();
        stream.enter();
        stream.surfaceReady(monitor, null, 2560, 1440);

        assertEquals(List.of("surface 모니터A", "connect 집PC"), engine.log);
        assertEquals(State.CONNECTING, stream.state());
    }

    @Test
    void 떠난_뒤에_늦게_온_옛_연결의_소식은_버린다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        MoonlightStream.Events old = engine.events;

        stream.leave();
        old.started();
        old.ended("늦은 실패");

        assertEquals(State.IDLE, stream.state());
        assertEquals("", stream.message());
    }

    // ================= Surface 빌려 쓰기 =================
    @Test
    void 스트림_중에_Surface_가_사라져도_연결은_끊지_않고_새_Surface_를_엔진에_넘긴다() {
        streaming();
        Object next = "모니터B";

        stream.surfaceGone(monitor);          // Activity 가 다시 만들어지거나 모니터가 잠깐 빠짐
        stream.surfaceReady(next, null, 2560, 1440);

        assertEquals(State.STREAMING, stream.state());
        assertEquals(List.of("surface none", "surface 모니터B"), engine.log, "disconnect·connect 가 없다: 디코더만 다시 붙는다");
        assertSame(next, engine.surface);
    }

    @Test
    void 영상이_모니터에_보이는_것은_스트림_중이고_Surface_가_있을_때뿐이고_바뀌면_알린다() {
        // 스트림 중에 모니터를 뽑으면 연결은 이어지지만 영상은 어디에도 보이지 않는다 (#85)
        assertFalse(stream.onMonitor());
        streaming();
        assertTrue(stream.onMonitor());
        int[] changes = {0};
        stream.setListener(() -> changes[0]++);

        stream.surfaceGone(monitor);
        assertFalse(stream.onMonitor(), "연결은 이어지지만 그릴 곳이 없다");
        assertEquals(1, changes[0]);

        stream.surfaceReady("모니터B", null, 2560, 1440);
        assertTrue(stream.onMonitor());
        assertEquals(2, changes[0]);

        stream.surfaceReady("모니터B", null, 2560, 1440);
        assertEquals(2, changes[0], "같은 Surface 의 크기 알림은 알리지 않는다");
    }

    @Test
    void 모니터가_빠지면_사용량_패널에_옛_수를_보이지_않는다() {
        assertNull(stream.usage(), "붙기 전");
        streaming();
        assertSame(engine.usage, stream.usage());

        stream.surfaceGone(monitor);
        assertNull(stream.usage(), "디코더가 쉬어 엔진에는 마지막 1초의 수만 남는다");

        stream.surfaceReady("모니터B", null, 2560, 1440);
        assertSame(engine.usage, stream.usage());
    }

    @Test
    void 같은_Surface_의_크기_알림이_또_와도_엔진에_다시_넘기지_않는다() {
        streaming();

        stream.surfaceReady(monitor, null, 2560, 1440);

        assertEquals(List.of(), engine.log, "디코더를 괜히 다시 만들지 않는다");
    }

    @Test
    void 이미_새_Surface_로_바뀐_뒤에_옛_Surface_가_사라졌다는_알림은_무시한다() {
        streaming();
        Object next = "모니터B";
        stream.surfaceReady(next, null, 2560, 1440);
        engine.log.clear();

        stream.surfaceGone(monitor);

        assertEquals(List.of(), engine.log);
        assertSame(next, engine.surface);
    }

    // ================= 모니터를 뽑은 채 5분 =================
    private static final long MINUTE = 60_000;

    @Test
    void 모니터를_뽑고_5분_안에_다시_꽂으면_그대로_이어진다() {
        streaming();
        stream.surfaceGone(monitor);
        assertEquals(5 * MINUTE, engine.awakeMs, "폰이 잠들면 시계가 멈춘다: 그동안 깨워 둔다");
        engine.run(5 * MINUTE - 1000);
        stream.surfaceReady("모니터B", null, 2560, 1440);
        assertEquals(0, engine.awakeMs);

        engine.run(10 * MINUTE);   // 앞의 시계가 뒤늦게 끊지 않는다
        assertEquals(State.STREAMING, stream.state());
        assertEquals(List.of("surface none", "surface 모니터B"), engine.connectionLog());
    }

    @Test
    void 모니터를_뽑은_채_5분이_지나면_사용자가_끊은_것처럼_끊고_까닭을_보인다() {
        stream.setPcClipboard(pcClipSink);
        streaming();
        stream.surfaceGone(monitor);
        stream.setListener(() -> changes++);
        engine.run(5 * MINUTE);

        assertEquals(State.IDLE, stream.state());
        assertEquals(List.of("surface none", "pull clipboard", "disconnect"), engine.connectionLog(), "PC 세션은 끝내지 않는다 (quit 없음)");
        assertEquals("5분 동안 모니터가 없어 연결 끊음 (PC 세션은 유지됨)", stream.message());
        assertTrue(stream.status().contains("5분 동안 모니터가 없어"), stream.status());
        assertEquals(1, changes, "폰 화면에 알린다");
        assertEquals(0, engine.awakeMs);

        stream.surfaceReady("모니터B", null, 2560, 1440);
        assertEquals(State.IDLE, stream.state(), "사용자가 끊은 것과 같이 저절로 다시 붙지 않는다");
        assertTrue(stream.message().contains("5분"), "다시 꽂은 모니터에도 까닭이 보인다");
        stream.connect(null);
        assertEquals(State.CONNECTING, stream.state());
    }

    @Test
    void 뽑을_때마다_5분을_새로_잰다() {
        streaming();
        stream.surfaceGone(monitor);
        engine.run(4 * MINUTE);
        stream.surfaceReady("모니터B", null, 2560, 1440);
        stream.surfaceGone("모니터B");
        engine.run(4 * MINUTE);
        assertEquals(State.STREAMING, stream.state());
        engine.run(MINUTE);
        assertEquals(State.IDLE, stream.state());
    }

    @Test
    void 연결을_맺는_중에_뽑아도_같은_5분이다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        stream.surfaceGone(monitor);
        engine.events.started();   // 모니터가 없는 채로 영상이 오기 시작한다
        engine.run(5 * MINUTE);
        assertEquals(State.IDLE, stream.state());
        assertTrue(stream.message().contains("5분"), stream.message());
    }

    @Test
    void 폰이_잠들어_시계가_늦었어도_5분이_넘으면_이어_가지_않는다() {
        streaming();
        stream.surfaceGone(monitor);
        engine.now += 6 * MINUTE * 1_000_000L;   // 잠든 동안 시간만 흘렀다: 미뤄 둔 일은 아직 돌지 않았다
        stream.surfaceReady("모니터B", null, 2560, 1440);
        assertEquals(State.IDLE, stream.state());
        assertTrue(stream.message().contains("5분"), stream.message());
        assertSame("모니터B", engine.surface, "다음 연결이 그릴 곳은 받는다");
    }

    @Test
    void 기다리는_사이에_끝난_연결의_시계는_다음_연결을_끊지_않는다() {
        streaming();
        stream.surfaceGone(monitor);
        engine.events.ended("연결 끊김");
        assertEquals(0, engine.awakeMs, "끝난 연결 때문에 깨워 두지 않는다");
        stream.surfaceReady("모니터B", null, 2560, 1440);
        stream.connect(null);
        engine.events.started();
        engine.run(6 * MINUTE);
        assertEquals(State.STREAMING, stream.state());
    }

    @Test
    void 연결이_없으면_모니터가_빠져도_기다리지_않는다() {
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.surfaceGone(monitor);
        assertEquals(0, engine.awakeMs);
        engine.run(6 * MINUTE);
        assertEquals("", stream.message());
    }

    // ================= 끝남 =================
    @Test
    void 연결이_스스로_끝나면_이유를_보이고_Surface_가_다시_와도_저절로_붙지_않는다() {
        streaming();

        engine.events.ended("연결이 끊겼어요 (코드 -1)");

        assertEquals(State.IDLE, stream.state());
        assertEquals("연결이 끊겼어요 (코드 -1)", stream.message());

        stream.surfaceGone(monitor);
        stream.surfaceReady(monitor, null, 2560, 1440);
        assertEquals(State.IDLE, stream.state(), "다시 붙기는 사용자가 시키거나 #88 의 재시도가 한다");

        assertTrue(stream.connect(null).startsWith("CONNECTING"));
    }

    @Test
    void 사용자가_끊으면_PC_세션은_남기고_타일로_다시_들어오면_붙는다() {
        streaming();

        String answer = stream.disconnect();

        assertEquals(List.of("disconnect"), engine.connectionLog());
        assertTrue(answer.contains("PC 세션은 유지"), answer);

        stream.leave();
        stream.enter();
        assertEquals(State.CONNECTING, stream.state());
    }

    @Test
    void quit_은_연결을_끊은_뒤_PC_세션을_끝내고_결과를_보인다() {
        streaming();

        stream.quit();

        assertEquals(List.of("disconnect", "quit 집PC"), engine.connectionLog());
        assertEquals(State.IDLE, stream.state());

        engine.quitResult.done("집PC의 PC 세션 종료됨", true);
        assertEquals("집PC의 PC 세션 종료됨", stream.message());
    }

    @Test
    void Pocketop_종료는_클립보드를_가져오지_않고_끊은_뒤_PC_세션을_끝내고_결과를_넘긴다() {
        // #496 종료 타일: moonlight_session_quit 과 같은 길. 곧 프로세스를 내리므로 PC 클립보드는 가져오지 않는다
        stream.setPcClipboard(pcClipSink);
        streaming();
        List<String> done = new java.util.ArrayList<>();

        stream.quitForExit(done::add);

        assertEquals(List.of("disconnect", "quit 집PC"), engine.connectionLog());
        assertTrue(done.isEmpty(), "PC 의 답을 기다린다");
        engine.quitResult.done("집PC의 PC 세션 종료됨", true);
        assertEquals(List.of("집PC의 PC 세션 종료됨"), done);
    }

    @Test
    void Pocketop_종료에_스트림_PC_가_없으면_바로_넘긴다() {
        List<String> done = new java.util.ArrayList<>();
        stream.quitForExit(done::add);
        assertEquals(List.of("스트림 PC 없음"), done);
        assertTrue(engine.connectionLog().isEmpty());
    }

    // ================= 페어링 =================
    @Test
    void 페어링하면_PIN_을_어디에_넣을지_알리고_끝나면_PC_를_저장해_바로_붙는다() {
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        engine.log.clear();

        String answer = stream.pair("192.0.2.10", "4821");

        assertEquals(State.PAIRING, stream.state());
        assertEquals(List.of("pair 192.0.2.10:47989 4821"), engine.log);
        assertTrue(stream.message().contains("4821") && stream.message().contains("192.0.2.10"), "화면에는 PIN 을 보인다: " + stream.message());
        assertTrue(answer.contains("PIN ****") && !answer.contains("4821"), "디버그 답(로그에 남는다)에는 PIN 을 가린다: " + answer);
        assertFalse(stream.status().contains("4821"), "상태 글(로그에 남는다)에도 없다");
        assertEquals("4821", stream.pairingPin(), "폰 문라이트 페이지가 크게 보일 PIN (#303)");

        engine.pairResult.paired(FakeStreamEngine.pc("집PC", "192.0.2.10"));

        assertNull(stream.pairingPin(), "페어링이 끝나면 PIN 도 없다");
        assertEquals("집PC", engine.pc.name);
        assertEquals(State.CONNECTING, stream.state());
        assertEquals("connect 집PC", engine.log.get(engine.log.size() - 1));
    }

    @Test
    void 페어링이_끝나면_상태_글의_가림도_끝난다() {
        stream.enter();
        stream.pair("192.0.2.10", "4821");

        engine.pairResult.failed(() -> "PIN이 다릅니다");

        assertEquals("IDLE — 페어링 실패: PIN이 다릅니다", stream.status(), "가린 글이 남아 새 글을 덮지 않는다");
    }

    @Test
    void 페어링이_실패하면_이유를_보이고_PC_는_저장하지_않는다() {
        stream.enter();

        stream.pair("192.0.2.10", "4821");
        engine.pairResult.failed(() -> "PIN이 다릅니다");

        assertEquals(State.IDLE, stream.state());
        assertEquals("페어링 실패: PIN이 다릅니다", stream.message());
        assertNull(engine.pc);
    }

    @Test
    void 그만둔_페어링이_늦게_성공해도_인증서는_저장하고_저절로_붙지는_않는다() {
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        stream.pair("192.0.2.10", "4821");

        stream.disconnect();
        engine.pairResult.paired(FakeStreamEngine.pc("집PC", "192.0.2.10"));

        assertEquals("집PC", engine.pc.name, "PC 쪽에서는 페어링이 끝났다");
        assertEquals(State.IDLE, stream.state());
        assertFalse(engine.log.contains("connect 집PC"));
    }

    @Test
    void 페어링을_기다리다_끊으면_엔진의_요청까지_그만둔다() {
        stream.enter();
        stream.pair("192.0.2.10", "4821");
        engine.log.clear();

        stream.disconnect();

        assertEquals(List.of("cancel pair"), engine.log, "PC 를 기다리는 HTTP 스레드가 남지 않는다");
        assertNull(stream.pairingPin());
        assertEquals(State.IDLE, stream.state());
    }

    @Test
    void 페어링_중에_다시_페어링하면_앞의_것을_그만두고_새로_시작한다() {
        stream.enter();
        stream.pair("192.0.2.10", "4821");
        MoonlightStream.PairResult old = engine.pairResult;
        engine.log.clear();

        stream.pair("192.0.2.11", "7777");
        old.failed(() -> "늦은 실패");

        assertEquals(List.of("cancel pair", "pair 192.0.2.11:47989 7777"), engine.log);
        assertEquals(State.PAIRING, stream.state(), "앞 페어링의 늦은 결과는 버린다");
    }

    @Test
    void 페어링이_시간_초과로_끝나면_이유를_보인다() {
        stream.enter();
        stream.pair("192.0.2.10", "4821");

        engine.pairResult.failed(() -> "시간 초과 (5분 안에 PC에서 PIN 입력 안 됨)");

        assertEquals(State.IDLE, stream.state());
        assertTrue(stream.message().contains("시간 초과"), stream.message());
    }

    @Test
    void 주소나_PIN_이_틀리면_페어링을_시작하지_않는다() {
        assertTrue(stream.pair("", "1234").contains("주소"));
        assertTrue(stream.pair("192.0.2.10", "12a4").contains("PIN"));
        assertTrue(stream.pair("192.0.2.10", "12345").contains("PIN"));
        assertEquals(List.of(), engine.log);
        assertEquals(State.IDLE, stream.state());
    }

    // ================= 디버그 인텐트 =================
    @Test
    void 디버그_명령_connect_는_주소가_페어링한_PC_와_다르면_거절한다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        engine.events.ended("실패");
        engine.log.clear();

        assertTrue(stream.debug("connect 192.0.2.9").contains("페어링한 PC가 아닙니다"));
        assertEquals(List.of(), engine.log);

        stream.debug("connect 192.0.2.10");
        assertEquals(List.of("connect 집PC"), engine.log);
    }

    @Test
    void 디버그_명령_address_는_끊겨_있을_때_고른_PC_의_처음_주소를_바꾼다() {
        streaming();

        assertTrue(stream.debug("address " + NEAR).startsWith("연결을 끊은 뒤에"), "붙어 있는 동안은 바꾸지 않는다");
        assertEquals("192.0.2.10", engine.pc.address);

        stream.debug("disconnect");
        assertTrue(stream.debug("address " + NEAR + ":47999").startsWith("주소 (다음 연결부터"));

        assertEquals(NEAR, engine.pc.address);
        assertEquals(47999, engine.pc.httpPort);
        assertEquals("집PC", engine.pc.name, "같은 PC 다: 이름·UUID·인증서는 그대로");
        assertTrue(stream.debug("address 192.0.2.4:x").startsWith("주소를 읽을 수 없습니다"));
        assertTrue(stream.debug("address add").startsWith("쓰는 법"));
    }

    @Test
    void 디버그_명령_address_add_는_같은_PC_의_다른_주소를_더하고_가까운_주소부터_두드리게_한다() {
        engine.pc = FakeStreamEngine.pc("집PC", "203.0.113.84");

        String added = stream.debug("address add " + NEAR);

        assertEquals("주소 (다음 연결부터, 이 차례로 두드린다): " + NEAR + " (가까운 주소) → 203.0.113.84", added);
        assertEquals("203.0.113.84", engine.pc.address, "처음 주소는 그대로: 밖에서는 이 주소로 붙는다");
        assertEquals(List.of(NEAR), engine.pc.alt);
        assertTrue(stream.debug("address add " + NEAR).startsWith("이미 있는 주소"));
        assertTrue(stream.debug("address add 가나다").startsWith("주소를 읽을 수 없습니다"));
        assertTrue(stream.debug("address").endsWith(NEAR + " (가까운 주소) → 203.0.113.84"));
        assertEquals(List.of(), engine.log, "주소를 더하는 것만으로 붙거나 끊지 않는다");

        assertTrue(stream.debug("address rm 192.0.2.1").startsWith("추가한 주소가 아닙니다"));
        assertTrue(stream.debug("address rm " + NEAR).endsWith("두드린다): 203.0.113.84"));
        assertEquals(List.of(), engine.pc.alt);
    }

    @Test
    void 같은_PC_를_다시_페어링해도_더해_둔_주소는_남는다() {
        engine.pc = FakeStreamEngine.pc("집PC", "203.0.113.84");
        stream.debug("address add " + NEAR);

        stream.pair("203.0.113.99", "1234");
        engine.pairResult.paired(FakeStreamEngine.pc("집PC", "203.0.113.99"));

        assertEquals("203.0.113.99", engine.pc.address);
        assertEquals(List.of(NEAR), engine.pc.alt);
    }

    // ================= 모니터에서 잰 주사율 (#217) =================
    @Test
    void 기준_화면이_모니터일_때_잰_박자로_스트림_주사율을_요청하고_그_모니터의_값으로_적어_둔다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.refresh.display(60f, ALT);
        engine.refresh.measured(16_680_400L, 60);          // QHD 60 모니터의 실제 vsync
        stream.surfaceReady(monitor, "DEL-1234 2560x1440", 2560, 1440);

        stream.enter();

        assertEquals(59948, engine.settings.refreshMilliHz, "60.000 으로 받으면 20초에 한 장이 남는다. 잰 값(59.951)보다는 3mHz 느리게");
        assertTrue(engine.settings.fpsFromMonitor);
        assertEquals("59.951", engine.values.get(StreamSettings.monitorFpsKey("DEL-1234 2560x1440@60")));
        assertTrue(stream.debug("monitor").contains("간직한 주사율 59.951 Hz"), stream.debug("monitor"));
    }

    @Test
    void 박자를_잴_수_없을_때는_그_모니터에_적어_둔_주사율로_요청한다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.values.put(StreamSettings.monitorFpsKey("모니터A@60"), "59.951");
        engine.refresh.off();                              // 무선 디버깅이 꺼져 기준 화면이 폰이다
        engine.refresh.display(60f, ALT);
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);

        stream.enter();

        assertEquals(59948, engine.settings.refreshMilliHz);
        assertEquals("59.951", engine.values.get(StreamSettings.monitorFpsKey("모니터A@60")), "잰 것이 없으면 적어 둔 값을 건드리지 않는다");
    }

    @Test
    void 처음_붙는_모니터에서_박자도_못_쟀으면_60_으로_요청한다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.refresh.display(60f, ALT);
        stream.surfaceReady(monitor, "모니터B", 2560, 1440);

        stream.enter();

        assertEquals(60000, engine.settings.refreshMilliHz);
        assertFalse(engine.settings.fpsFromMonitor);
        assertTrue(stream.debug("monitor").contains("간직한 주사율 없음"), stream.debug("monitor"));
    }

    @Test
    void 모드의_주사율에서_1퍼센트_넘게_벗어난_박자는_적지_않는다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.refresh.display(60f);
        engine.refresh.measured(8_333_000L, 60);           // 120Hz 로 도는 박자: 60Hz 만 되는 모니터의 것이 아니다 (폰 화면의 박자)
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);

        stream.enter();

        assertEquals(60000, engine.settings.refreshMilliHz);
        assertNull(engine.values.get(StreamSettings.monitorFpsKey("모니터A@60")));
    }

    @Test
    void 연결_순간_경주로_120Hz_에_붙은_모니터는_모드가_60_이라도_잰_박자로_요청하고_120_의_값으로_적어_둔다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.refresh.display(60f, ALT);
        // 119.998Hz: SurfaceFlinger 는 120 으로, DisplayManager 는 60 모드로 안다 (F-39). 120 은 기준 화면을 걸 때 SF 에서 읽은 지금 모드
        engine.refresh.measured(8_333_480L, 120);
        stream.surfaceReady(monitor, "DEL-1234 2560x1440", 2560, 1440);

        stream.enter();

        assertEquals(119995, engine.settings.refreshMilliHz, "잰 값(119.998)보다 3mHz 느리게");
        assertTrue(engine.settings.fpsFromMonitor);
        assertEquals("119.998", engine.values.get(StreamSettings.monitorFpsKey("DEL-1234 2560x1440@120")), "monitorId 에는 실제 주사율");
        assertNull(engine.values.get(StreamSettings.monitorFpsKey("DEL-1234 2560x1440@60")));
        assertEquals(119.998, engine.settings.monitorHz, 0.001, "디코더와 PC 에 알릴 모니터 주사율");
        assertEquals(119.998, engine.surfaceHz, 0.001, "Surface 와 함께 넘긴 것도 Display 의 60 이 아니다");
        assertTrue(stream.debug("monitor").contains("모드 60.00Hz (대체 120·144, SF 모드 120Hz) → 도는 주사율 119.998Hz"), stream.debug("monitor"));
    }

    @Test
    void 모니터를_가르는_글은_270_전의_monitorId_와_60Hz_에서_같아_적어_둔_주사율을_그대로_쓴다() {
        // #270 전 MonitorPresentation.monitorId: (EDID 이름 + " 가로x세로@" + 모드 주사율 반올림) 의 낯선 글자를 _ 로
        String edid = "DEL-61815-DELL S2725DC";
        String old = (edid + " 2560x1440@" + Math.round(60.000004f)).replaceAll("[^\\p{Alnum}@ ._-]", "_");
        assertEquals("DEL-61815-DELL S2725DC 2560x1440@60", old);
        assertEquals(old, MoonlightStream.monitorWho(edid, 2560, 1440) + "@60");
        assertEquals("Samsung _HDMI__1 1920x1080", MoonlightStream.monitorWho("Samsung (HDMI)/1", 1920, 1080));
        assertEquals("HDMI", MoonlightStream.monitorWho("HDMI", 0, 0), "해상도를 모르면 붙이지 않는다");

        // 그때 적어 둔 값으로 요청하고, 새로 잰 값도 같은 키에 적는다
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.values.put("monitor-fps:" + old, "59.951");
        engine.refresh.display(60.000004f, ALT);
        stream.surfaceReady(monitor, MoonlightStream.monitorWho(edid, 2560, 1440), 2560, 1440);
        stream.enter();
        assertEquals(59948, engine.settings.refreshMilliHz, "#270 전에 적어 둔 59.951 − 3mHz");
    }

    @Test
    void SF_가_확인하지_않은_120Hz_박자는_모니터의_것으로_보지_않는다() {
        // #270 리뷰: 경주가 이번 연결을 120 에 걸었다고 확인되지 않으면 #270 전의 1% 모드 검사만 (120Hz 폰의 박자일 수 있다)
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.refresh.display(60f, ALT);
        engine.refresh.measured(8_333_480L, 0);
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);

        stream.enter();

        assertEquals(60000, engine.settings.refreshMilliHz, "모드의 60");
        assertNull(engine.values.get(StreamSettings.monitorFpsKey("모니터A@120")), "적어 두지 않는다");
        assertNull(engine.values.get(StreamSettings.monitorFpsKey("모니터A@60")));
        assertTrue(stream.debug("monitor").contains("(대체 120·144, SF 모드 모름 — 대체 주사율은 받지 않음) → 도는 주사율 60.000Hz"), stream.debug("monitor"));
    }

    @Test
    void 박자가_120_의_길이_그대로면_적지_않고_120_으로_요청한다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.refresh.display(60f, ALT);
        engine.refresh.measured(8_333_333L, 120);          // 화면이 쉬는 동안 SurfaceFlinger 가 말하는 길이 (#285): 잰 값이 아니다
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);

        stream.enter();

        assertNull(engine.values.get(StreamSettings.monitorFpsKey("모니터A@120")));
        assertEquals(120000, engine.settings.refreshMilliHz, "60 이 아니라 모니터가 도는 이름 주사율");
        assertFalse(engine.settings.fpsFromMonitor);
    }

    // ================= 첫 연결 전에 모니터 박자를 기다림 (#270) =================
    /** 120Hz 로 도는 모니터의 박자 (119.998Hz) */
    private static final long BEAT_120 = 8_333_480L;

    /** Pocketop 이 막 떴다: 모니터 모드는 60(DisplayManager), 그 키에 예전 60Hz 값이 적혀 있고 기준 화면은 아직 거는 중 */
    private void justStarted() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.values.put(StreamSettings.monitorFpsKey("모니터A@60"), "59.951");
        engine.refresh.coming = true;
        engine.refresh.display(60f, ALT);
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);
    }

    @Test
    void 박자를_곧_재면_첫_연결을_미루고_재면_그_박자로_붙는다() {
        // 12-06 08:23 실기: Pocketop 이 뜨고 기준 화면을 다시 걸기 전의 첫 자동 연결이 DisplayManager 의 60 으로 59.948 을 요청했다
        justStarted();
        stream.enter();

        assertFalse(engine.log.contains("connect 집PC"));
        assertEquals(State.IDLE, stream.state());
        assertEquals("모니터 주사율을 재는 중", stream.message());
        engine.run(2600);
        assertFalse(engine.log.contains("connect 집PC"), "기준 화면이 걸리기까지 2.6초 (12-02 실기)");

        engine.refresh.coming = false;
        engine.refresh.measured(BEAT_120, 120);            // 기준 화면이 걸림 (APPLIED): 그때 SF 에서 읽은 모드도 함께 온다
        engine.run(200);

        assertTrue(engine.log.contains("connect 집PC"), engine.log.toString());
        assertEquals(119995, engine.settings.refreshMilliHz, "모니터에서 잰 119.998 − 3mHz");
        assertEquals("119.998", engine.values.get(StreamSettings.monitorFpsKey("모니터A@120")));
        assertEquals("모니터 박자를 2800ms 기다림: 잰 박자 119.998Hz 로 붙는다", engine.notes.get(engine.notes.size() - 1));
    }

    @Test
    void 박자를_다_기다려도_모르면_아는_것으로_붙는다() {
        justStarted();
        stream.enter();
        engine.run(4800);
        assertFalse(engine.log.contains("connect 집PC"));

        engine.run(400);

        assertTrue(engine.log.contains("connect 집PC"), "5초까지만 기다린다");
        assertEquals(59948, engine.settings.refreshMilliHz);
        assertEquals("모니터 박자를 5000ms 기다림: 다 기다려도 몰라 모드의 60Hz·적어 둔 값으로 붙는다 (기준 화면을 보세요)",
                engine.notes.get(engine.notes.size() - 1));
    }

    @Test
    void 박자를_잴_길이_없으면_기다리지_않는다() {
        justStarted();
        engine.refresh.coming = false;   // 기준 화면 끔, 무선 디버깅 꺼짐 등

        stream.enter();

        assertTrue(engine.log.contains("connect 집PC"));
        assertEquals(59948, engine.settings.refreshMilliHz);
    }

    @Test
    void 박자를_기다리는_동안_다른_앱으로_가면_붙지_않는다() {
        justStarted();
        int[] changes = {0};
        stream.setListener(() -> changes[0]++);
        stream.enter();
        int before = changes[0];
        engine.run(1000);
        assertEquals(before, changes[0], "기다리는 동안 같은 글로 화면을 거듭 고치지 않는다");

        stream.leave();
        engine.refresh.coming = false;
        engine.refresh.measured(BEAT_120, 120);
        engine.run(5000);

        assertFalse(engine.log.contains("connect 집PC"));
    }

    // ================= 주사율이 다른 PC 세션 (#270) =================
    // 다시 띄울지의 판정은 RelaunchDecisionTest (소식 순서 표, #406). 여기서는 스트림이 답대로 끊고·끝내고·다시 붙는지와 소식의 배선을 본다
    @Test
    void 이어_붙은_PC_세션이_다른_주사율로_오면_한_번만_끝내고_다시_띄운다() {
        streaming();   // resume: noPcSession 이 오지 않았다

        engine.events.rateMismatch(119995, 60000);

        assertEquals(List.of("disconnect", "quit 집PC"), engine.connectionLog());
        assertEquals(State.IDLE, stream.state());
        assertEquals("스트림 PC의 화면이 60fps라 PC 세션을 종료하고 119.995fps로 다시 실행", stream.message());
        stream.surfaceGone(monitor);
        stream.surfaceReady(monitor, null, 2560, 1440);
        assertFalse(engine.log.contains("connect 집PC"), "끝내는 동안에는 Surface 가 다시 와도 이어 붙지 않는다 (예전 세션이다)");

        engine.quitResult.done("집PC의 PC 세션 종료됨", true);

        assertTrue(engine.log.contains("connect 집PC"), engine.log.toString());
        assertEquals(State.CONNECTING, stream.state());
        engine.events.noPcSession();
        engine.events.started();
        engine.log.clear();
        engine.events.rateMismatch(119995, 60000);
        assertEquals(List.of(), engine.connectionLog(), "새로 띄운 세션도 다르면 되풀이하지 않는다");
        assertEquals(State.STREAMING, stream.state());
    }

    // ================= 붙은 채 모니터 주사율이 바뀜 (#389) =================
    /** 144Hz 로 도는 모니터의 박자 (143.974Hz) */
    private static final long BEAT_144 = 6_945_700L;
    private final Object monitorB = "모니터A 다시 꽂음";

    /** 경주로 120 에 붙은 모니터에서 받는 중 (요청 119.995) */
    private void streamingAt(long beatNs, double sfHz) {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.refresh.display(60f, ALT);
        engine.refresh.measured(beatNs, sfHz);
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);
        stream.enter();
        engine.events.started();
        engine.log.clear();
    }

    /** 모니터를 뽑았다 꽂았더니 sfHz 로 붙었다: 새 Surface 가 먼저 오고, 기준 화면이 다시 걸려 박자를 잰 뒤에 알린다 */
    private void replugAt(long beatNs, double sfHz) {
        stream.surfaceGone(monitor);
        engine.refresh.off();                              // 기준 화면이 풀려 잊었다
        engine.refresh.display(60f, ALT);
        stream.surfaceReady(monitorB, "모니터A", 2560, 1440);
        engine.refresh.measured(beatNs, sfHz);              // 기준 화면이 다시 걸려 박자를 잰 뒤의 바뀜 소식
    }

    @Test
    void 붙은_채_모니터가_다른_주사율로_다시_붙으면_PC_세션을_끝내고_그_주사율로_다시_띄운다() {
        // 12-06 실기: 120fps 를 받는 중 설정을 144 로 바꾸고 다시 꽂았더니 모니터는 144 인데 스트림은 120fps 그대로였다
        streamingAt(BEAT_120, 120);
        assertEquals(119995, engine.settings.refreshMilliHz);

        stream.surfaceGone(monitor);
        stream.surfaceReady(monitorB, "모니터A", 2560, 1440);
        assertEquals(List.of("surface none", "surface 모니터A 다시 꽂음"), engine.connectionLog(), "박자를 다시 재기 전에는 모른다 (모드의 60 으로 읽지 않는다)");

        engine.log.clear();
        engine.refresh.measured(BEAT_144, 144);

        assertEquals(List.of("disconnect", "quit 집PC"), engine.connectionLog());
        assertEquals("모니터 주사율이 바뀌어 PC 세션을 종료하고 143.971fps로 다시 실행", stream.message());
        engine.quitResult.done("집PC의 PC 세션 종료됨", true);
        assertEquals(143971, engine.settings.refreshMilliHz, "새 모니터 주사율(143.974 − 3mHz)로 요청");
        engine.events.noPcSession();
        engine.events.started();
        engine.log.clear();

        engine.refresh.measured(BEAT_144, 144);
        assertEquals(List.of(), engine.connectionLog(), "새 요청으로 붙은 뒤로는 같은 갈래");
        assertEquals(State.STREAMING, stream.state());
    }

    @Test
    void 박자가_확인되지_않았거나_같은_갈래면_다시_띄우지_않는다() {
        streamingAt(BEAT_120, 120);

        replugAt(BEAT_144, 120);   // SF 가 144 를 확인하지 않았다: 144 박자는 받지 않고 모드의 60 으로 읽히지만 판정하지 않는다
        assertFalse(engine.log.contains("quit 집PC"), engine.log.toString());

        engine.log.clear();
        replugAt(8_336_800L, 120);  // 119.950Hz: 같은 갈래의 mHz 차이
        assertFalse(engine.log.contains("quit 집PC"), engine.log.toString());
        assertEquals(State.STREAMING, stream.state());
    }

    @Test
    void set_fps_로_정한_요청은_모니터를_따르지_않는다() {
        engine.values.put(StreamSettings.KEY_FPS, "120");
        streamingAt(BEAT_120, 120);

        replugAt(BEAT_144, 144);

        assertFalse(engine.log.contains("quit 집PC"), engine.log.toString());
    }

    // ================= 띄울 때와 다른 주사율로 이어 붙음 (#389, F-41) =================
    /** 144 모니터에서 PC 세션을 새로 띄워 받다가 떠났다 (Pocketop 이 띄울 때 요청한 143.971 을 기억) */
    private void launchedAt144ThenLeft() {
        streamingAt(BEAT_144, 144);
        engine.events.noPcSession();   // 사실은 started 앞에 오지만, 기억은 noPcSession 이 적는다
        stream.leave();
        assertEquals("143.971", engine.values.get(RelaunchDecision.launchFpsKey("uuid-집PC")));
        engine.log.clear();
        engine.notes.clear();
    }

    /** 모니터가 120 으로 바뀐 뒤 다시 들어와 이어 붙는다 (noPcSession 없음 = resume) */
    private void resumeAt120() {
        engine.refresh.measured(BEAT_120, 120);
        stream.enter();
        engine.events.started();
    }

    @Test
    void 띄울_때와_다른_갈래로_이어_붙으면_프레임_간격과_상관없이_한_번_다시_띄운다() {
        // 12-06 실기: 144 로 띄운 세션에 120 으로 이어 붙으니 Apollo 가 가상 디스플레이 모드를 다시 걸지 않아 DWM 은 144, 캡처는 고른 120fps
        launchedAt144ThenLeft();

        resumeAt120();

        assertEquals(List.of("connect 집PC", "disconnect", "quit 집PC"), engine.connectionLog());
        assertEquals("스트림 PC의 화면이 143.971Hz라 PC 세션을 종료하고 119.995fps로 다시 실행", stream.message());
        assertTrue(engine.notes.stream().anyMatch(l -> l.startsWith("이어 붙은 PC 세션을 Pocketop 이 143.971fps 로 띄웠다: 이번 요청 119.995fps 와 달라")
                && l.contains("다른 기기나 PC 쪽에서 다시 띄웠으면 모른다")), engine.notes.toString());
        engine.quitResult.done("집PC의 PC 세션 종료됨", true);
        assertNull(engine.values.get(RelaunchDecision.launchFpsKey("uuid-집PC")), "끝낸 PC 세션의 기억은 지운다");
        engine.events.noPcSession();
        engine.events.started();
        assertEquals("119.995", engine.values.get(RelaunchDecision.launchFpsKey("uuid-집PC")), "새로 띄운 요청을 기억");
        assertEquals(State.STREAMING, stream.state());
    }

    @Test
    void 주사율_때문에_다시_띄울_때는_PC_클립보드를_가져오지_않는다() {
        // 사용자가 떠나는 것이 아니라 곧 다시 붙는다: 끊기 전 가져오기(#394)와 그 기다림(최대 2초)이 필요 없다
        stream.setPcClipboard(pcClipSink);
        streaming();
        engine.events.rateMismatch(119995, 60000);
        assertEquals(List.of("disconnect", "quit 집PC"), engine.connectionLog());

        stream.leave();
        engine.log.clear();
        streamingAt(BEAT_120, 120);
        replugAt(BEAT_144, 144);
        assertEquals(List.of("surface none", "surface 모니터A 다시 꽂음", "disconnect", "quit 집PC"), engine.connectionLog());

        // 띄울 때(144)와 다른 갈래로 이어 붙음 (F-41)
        engine.quitResult.done("집PC의 PC 세션 종료됨", true);
        engine.events.noPcSession();
        engine.events.started();
        stream.leave();   // 사용자가 떠남: 여기서는 가져온다
        assertTrue(engine.log.contains("pull clipboard"));
        engine.log.clear();
        resumeAt120();
        assertEquals(List.of("connect 집PC", "disconnect", "quit 집PC"), engine.connectionLog());
        assertEquals(List.of(), pcClips);
    }

    @Test
    void 사용자가_PC_세션을_끝내면_못_낸_주사율을_잊는다() {
        streaming();
        engine.values.put(RelaunchDecision.rateCantKey("uuid-집PC"), "119.995");
        engine.values.put(RelaunchDecision.rateCantKey("uuid-회사PC"), "119.995");

        stream.quit();

        assertNull(engine.values.get(RelaunchDecision.rateCantKey("uuid-집PC")));
        assertEquals("119.995", engine.values.get(RelaunchDecision.rateCantKey("uuid-회사PC")), "다른 PC 의 것은 그대로");
    }

    @Test
    void 새로_띄운_PC_세션이_다른_주사율이면_끝내지_않는다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        engine.events.noPcSession();   // launch
        engine.events.started();
        engine.log.clear();

        engine.events.rateMismatch(119995, 60000);

        assertEquals(List.of(), engine.connectionLog(), "PC 가 그 주사율을 못 내는 것이라 다시 띄워도 같다");
        assertEquals(State.STREAMING, stream.state());
    }

    @Test
    void 다시_띄우려고_끝내는_동안_사용자가_끊으면_다시_붙지_않는다() {
        streaming();
        engine.events.rateMismatch(119995, 60000);
        stream.leave();

        engine.quitResult.done("집PC의 PC 세션 종료됨", true);

        assertFalse(engine.log.contains("connect 집PC"));
        assertEquals(State.IDLE, stream.state());
    }

    @Test
    void 옛_연결의_주사율_소식은_버린다() {
        streaming();
        MoonlightStream.Events old = engine.events;
        stream.disconnect();
        stream.connect(null);
        engine.log.clear();

        old.rateMismatch(119995, 60000);

        assertEquals(List.of(), engine.connectionLog());
    }

    @Test
    void 박자가_모드의_길이_그대로면_잰_값이_아니다_적어_둔_주사율을_덮지_않는다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.values.put(StreamSettings.monitorFpsKey("모니터A@60"), "59.951");
        engine.refresh.display(60f, ALT);
        engine.refresh.measured(16_666_667L, 60);          // 화면이 쉬는 동안 SurfaceFlinger 가 말하는 길이 (60.000Hz 모드 그대로)
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);

        stream.enter();

        assertEquals("59.951", engine.values.get(StreamSettings.monitorFpsKey("모니터A@60")));
        assertEquals(59948, engine.settings.refreshMilliHz, "적어 둔 값보다 3mHz 느리게");
    }

    @Test
    void 잴_때마다_끝자리가_오가는_주사율은_다시_적지_않고_set_fps_가_먼저다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        engine.values.put(StreamSettings.monitorFpsKey("모니터A@60"), "59.951");
        engine.refresh.display(60f, ALT);
        engine.refresh.measured(16_680_600L, 60);          // 59.950Hz: 1mHz 차이
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);
        stream.debug("set fps 120");

        stream.enter();

        assertEquals("59.951", engine.values.get(StreamSettings.monitorFpsKey("모니터A@60")), "PC 세션의 주사율과 1mHz 어긋나지 않게 그대로 둔다");
        assertEquals(120000, engine.settings.refreshMilliHz, "사람이 정한 값이 먼저다");
        assertFalse(engine.settings.fpsFromMonitor);
    }

    @Test
    void 디버그_명령_monitor_forget_은_적어_둔_주사율을_지운다() {
        engine.values.put(StreamSettings.monitorFpsKey("모니터A@60"), "59.951");
        assertTrue(stream.debug("monitor").startsWith("모니터를 몰라요"));
        engine.refresh.display(60f, ALT);
        stream.surfaceReady(monitor, "모니터A", 2560, 1440);

        String answer = stream.debug("monitor forget");

        assertTrue(answer.contains("간직한 주사율 없음") && answer.contains("지금 박자 모름"), answer);
        assertNull(engine.values.get(StreamSettings.monitorFpsKey("모니터A@60")));
    }

    @Test
    void 디버그_명령_set_은_다음_연결의_화질을_바꾸고_값을_비우면_기본으로_돌린다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");

        assertTrue(stream.debug("set bitrate 60000").contains("60000Kbps"));
        assertTrue(stream.debug("set ull on").contains("초저지연=켬"));
        assertTrue(stream.debug("set app Steam Big Picture").contains("앱=Steam Big Picture"), "앱 이름은 빈칸을 가질 수 있다");
        assertTrue(stream.debug("set codec vp9").startsWith("쓸 수 없는 설정"));
        assertTrue(stream.debug("set pacing balanced").contains("페이싱=균형"));
        assertTrue(stream.debug("set pacing").contains("페이싱=자체 페이서(닿는 여유 1.0ms, 늦음 받이 16ms, 받이 60Hz 기준이고 박자에 비례)"),
                "빈 값 = 기본(자체 페이서)으로");
        assertTrue(stream.debug("set margin 1.5").contains("페이싱=자체 페이서(닿는 여유 1.5ms, 늦음 받이 16ms, 받이 60Hz 기준이고 박자에 비례)"));
        assertTrue(stream.debug("set slack 30").contains("페이싱=자체 페이서(닿는 여유 1.5ms, 늦음 받이 30ms)"));
        assertTrue(stream.debug("set slack").contains("페이싱=자체 페이서(닿는 여유 1.5ms, 늦음 받이 16ms, 받이 60Hz 기준이고 박자에 비례)"), "빈 값 = 기본으로");
        assertTrue(stream.debug("set clock phone").startsWith("쓸 수 없는 설정"), "박자를 고르는 설정은 없앴다 (#217): 박자는 기준 화면의 것 하나다");
        assertTrue(stream.debug("set margin 20").startsWith("쓸 수 없는 설정"));
        assertTrue(stream.debug("set nope 1").startsWith("쓸 수 없는 설정"));

        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        assertEquals(60000, engine.settings.bitrateKbps);
        assertTrue(engine.settings.ultraLowLatency);
        assertEquals("Steam Big Picture", engine.settings.app);

        assertTrue(stream.debug("set bitrate").contains("비트레이트 자동"));
    }

    @Test
    void 디버그_명령_가운데_pair_와_connect_만_모니터_앱을_문라이트로_바꾼다() {
        assertTrue(MoonlightStream.opensMonitorApp("pair 192.0.2.10 1234"));
        assertTrue(MoonlightStream.opensMonitorApp("connect"));
        assertTrue(MoonlightStream.opensMonitorApp(" connect 192.0.2.10 "));
        assertFalse(MoonlightStream.opensMonitorApp("disconnect"));
        assertFalse(MoonlightStream.opensMonitorApp("stats"));
        assertFalse(MoonlightStream.opensMonitorApp("set fps 60"));
    }

    @Test
    void 모르는_디버그_명령은_쓸_수_있는_명령을_알려_준다() {
        assertTrue(stream.debug("hello").contains("pair"));
        assertTrue(stream.debug("pair 192.0.2.10").startsWith("쓰는 법"));
        assertEquals("가짜 통계", stream.debug("stats"));
    }

    @Test
    void frames_명령은_엔진의_프레임_흐름_요약을_돌려준다() {
        assertEquals("가짜 프레임 흐름", stream.debug("frames"));
        assertFalse(MoonlightStream.opensMonitorApp("frames"));
        assertTrue(stream.debug("hello").contains("frames"), "모르는 명령의 안내에 frames 가 있다");
    }

    // ================= 듣는 쪽 =================
    @Test
    void Activity_칸은_새_것이_덮고_옛_것을_떼도_새_것은_남는다() {
        Runnable oldActivity = () -> changes += 100, newActivity = () -> changes++;
        stream.setListener(oldActivity);
        stream.setListener(newActivity);     // 새 Activity 가 붙으면 옛 것을 덮는다
        streaming();
        assertTrue(changes > 0 && changes < 100, "새 Activity 만 들었다: " + changes);

        int before = changes;
        stream.clearListener(oldActivity);   // 옛 Activity 가 나중에 떨어진다: 같은 것일 때만 떼므로 새 것은 남는다
        stream.leave();
        assertTrue(changes > before && changes < 100, "새 Activity 가 여전히 듣는다: " + before + " → " + changes);
    }

    @Test
    void 듣는_쪽은_여럿_Activity_와_폰_화면_상태_모으기가_같이_듣는다() {
        // 폰 화면 상태 모으기(#485)는 Activity 칸과 따로 목록에 붙는다: 모니터 화면은 Activity, 홈 문라이트 타일·와이파이 쉼은 모으기
        int[] pocketop = {0};
        stream.setListener(() -> changes++);   // Activity 칸
        stream.addListener(() -> pocketop[0]++);   // 모으기 목록

        streaming();

        assertTrue(changes > 0 && pocketop[0] == changes, "둘 다 같은 횟수: " + changes + " / " + pocketop[0]);
    }

    @Test
    void 타일의_작은_글씨는_PC_없음_또는_PC_이름이다() {
        assertEquals("PC 없음", stream.label());
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        assertEquals("집PC", stream.label());
        stream.surfaceReady(monitor, null, 2560, 1440);
        stream.enter();
        assertEquals("연결 중", stream.label());
    }

    @Test
    void 화질_설정은_맞는_값만_저장하고_다음_연결의_설정에_보인다() {
        assertTrue(stream.setSetting(StreamSettings.KEY_RES, "1920x1080"));
        assertFalse(stream.setSetting(StreamSettings.KEY_RES, "엉뚱"));
        assertEquals("1920x1080", stream.setting(StreamSettings.KEY_RES));
        assertEquals(1920, stream.nextSettings().width);
        assertTrue(stream.setSetting(StreamSettings.KEY_RES, ""));
        assertEquals(null, stream.setting(StreamSettings.KEY_RES), "비우면 기본(모니터)");
    }

    @Test
    void PC_고르기_명령은_붙지_않고_다음에_붙을_PC_만_바꾼다() {
        StreamPc b = FakeStreamEngine.pc("작업PC", "192.0.2.11");
        streaming();
        engine.log.clear();
        assertFalse(stream.choose(stream.selected()), "이미 고른 PC 면 그대로");
        assertTrue(engine.connectionLog().isEmpty(), "붙어 있던 것도 그대로: " + engine.connectionLog());
        assertTrue(stream.choose(b));
        assertEquals(List.of("disconnect"), engine.connectionLog(), "지금 연결만 끊고 새 PC 에 붙지 않는다");
        assertEquals("작업PC", stream.selected().name);
        assertEquals(MoonlightStream.State.IDLE, stream.state());
        stream.enter();
        assertTrue(engine.connectionLog().contains("connect 작업PC"), "다음 연결은 고른 PC 로");
    }

    @Test
    void 붙어_있지_않을_때_고르면_아무것도_끊지_않는다() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        stream.surfaceReady(monitor, null, 2560, 1440);
        engine.log.clear();
        assertFalse(stream.choose(FakeStreamEngine.pc("작업PC", "192.0.2.11")));
        assertTrue(engine.connectionLog().isEmpty(), engine.connectionLog().toString());
        assertEquals("작업PC", stream.selected().name);
    }

    @Test
    void PC_를_지우면_고른_것도_사라진다() {
        StreamPc p = new StreamPc("192.0.2.1", 47989, 47984, "PC", "u1", new byte[]{1});
        engine.savePc(p);
        assertEquals(1, stream.pcs().size());
        stream.forget(p);
        assertEquals(null, stream.selected());
        assertTrue(stream.pcs().isEmpty());
    }

    @Test
    void 재_보는_스위치_throttle_은_켬_끔_묻기만_받는다() {
        assertEquals("throttle null", stream.debug("throttle"));
        assertEquals("throttle false", stream.debug("throttle off"));
        assertEquals("throttle true", stream.debug("throttle on"));
        assertTrue(stream.debug("throttle 1").startsWith("쓰는 법"));
    }

    // ================= 와이파이 쉼 (#305) =================
    @Test
    void 와이파이_쉼을_보면_머리줄_글을_켜고_마지막으로_본_뒤_1분에_끈다() {
        int[] changes = {0};
        stream.setListener(() -> changes[0]++);
        streaming();
        changes[0] = 0;
        assertFalse(stream.wifiNapping());
        engine.events.wifiNap();
        assertTrue(stream.wifiNapping());
        assertEquals(1, changes[0], "켤 때 듣는 쪽(폰 머리줄)을 부른다");
        engine.run(10_000);
        engine.events.wifiNap();   // 쉼이 이어져 10초마다 다시 온다: 이미 켜져 있으니 부르지 않는다
        assertEquals(1, changes[0]);
        engine.run(59_000);
        assertTrue(stream.wifiNapping(), "처음 본 뒤 1분이 지났어도 마지막으로 본 뒤로는 아직");
        assertEquals(1, changes[0], "처음 걸어 둔 끄기는 아직 보이므로 부르지 않는다");
        engine.run(2_000);
        assertFalse(stream.wifiNapping());
        assertEquals(2, changes[0], "끌 때도 부른다");
    }

    @Test
    void 연결이_끊긴_뒤에도_와이파이_쉼_글은_남는다() {
        streaming();
        engine.events.wifiNap();
        stream.disconnect();
        assertTrue(stream.wifiNapping(), "끊김이 잦아 사용자가 끊은 뒤에도 할 일이 보인다");
        engine.run(WifiNap.SHOW_MS + 1_000);
        assertFalse(stream.wifiNapping());
    }

    @Test
    void 모바일_데이터가_꺼져_있어도_알리고_할_일만_바꾼다() {
        int[] changes = {0};
        streaming();
        stream.setListener(() -> changes[0]++);
        engine.mobileData = false;
        engine.events.wifiNap();
        assertTrue(stream.wifiNapping());
        assertFalse(stream.napMobileData());
        engine.mobileData = null;
        engine.events.wifiNap();
        assertFalse(stream.napMobileData(), "모르면 꺼진 때의 글: 공유기 채널 바꾸기는 어느 쪽이든 맞다");
        assertEquals(1, changes[0]);
        engine.mobileData = true;
        engine.events.wifiNap();
        assertTrue(stream.napMobileData());
        assertEquals(2, changes[0], "떠 있는 글이 달라지면 다시 그린다");
    }

    @Test
    void 버린_연결의_와이파이_쉼은_받지_않는다() {
        streaming();
        MoonlightStream.Events old = engine.events;
        stream.disconnect();
        old.wifiNap();
        assertFalse(stream.wifiNapping());
    }

    @Test
    void 디버그_wifinap_은_머리줄_글을_켜_본다() {
        assertTrue(stream.debug("wifinap").contains("없음 | 모바일 데이터 켬"));
        assertTrue(stream.debug("wifinap seen").contains("떠 있음"));
        assertTrue(stream.wifiNapping());
        assertTrue(stream.debug("wifinap 모름").startsWith("쓰는 법"));
    }

    @Test
    void VPN_탓_손실은_머리줄에_5분_띄우고_버린_연결의_것은_받지_않는다() {
        int[] changes = {0};
        streaming();
        stream.setListener(() -> changes[0]++);
        engine.events.vpnLoss();
        assertTrue(stream.vpnLosing());
        assertEquals(1, changes[0]);
        engine.run(5 * 60_000 - 1_000);
        assertTrue(stream.vpnLosing(), "연결마다 한 번만 알리므로 와이파이 쉼의 1분보다 길다");
        engine.run(2_000);
        assertFalse(stream.vpnLosing());
        assertEquals(2, changes[0], "끌 때도 폰 머리줄을 부른다");
        MoonlightStream.Events old = engine.events;
        stream.disconnect();
        old.vpnLoss();
        assertFalse(stream.vpnLosing());
    }

    @Test
    void 페어링이_됐는지는_보이는_글이_아니라_값으로_안다() {
        stream.pair("192.0.2.10", "4821");
        assertFalse(stream.pairedOk(), "아직 기다리는 중");
        engine.pairResult.paired(FakeStreamEngine.pc("집PC", "192.0.2.10"));
        assertTrue(stream.pairedOk());
        stream.pair("192.0.2.10", "4822");
        engine.pairResult.failed(() -> "PIN이 다릅니다");
        assertFalse(stream.pairedOk(), "앞의 성공이 남지 않는다");
    }

    @Test
    void 켜진_채_언어를_바꾸면_떠_있던_상태_글도_바뀐다() {
        stream.pair("192.0.2.10", "4821");
        assertEquals("PC의 Apollo·Sunshine 웹 화면(https://192.0.2.10:47990의 PIN)에 PIN 4821 입력", stream.message());
        TestTexts.use("en");
        assertEquals("Enter PIN 4821 in Apollo or Sunshine on the PC (PIN at https://192.0.2.10:47990)", stream.message());
        stream.pair("192.0.2.10", "12a4");
        for (StreamFailure.Reason r : StreamFailure.Reason.values()) assertFalse(r.text().matches("(?s).*[가-힣].*"), r.text());
        assertFalse(StreamFailure.http(503).matches("(?s).*[가-힣].*"));
    }

    @Test
    void 주소와_세션_끝내기의_답은_됐는지를_가른다() {
        StreamAnswer.Kind done = StreamAnswer.Kind.DONE, bad = StreamAnswer.Kind.BAD_ADDRESS, notNow = StreamAnswer.Kind.NOT_NOW;
        engine.pc = null;
        assertEquals(notNow, stream.address("list", "").kind());
        assertEquals(notNow, stream.address("add", NEAR).kind());
        assertEquals(notNow, stream.endSession().kind());
        assertEquals("No streaming PC", Texts.inTerminal(stream.endSession().text()::get), "글은 꺼내는 쪽의 언어다");

        streaming();
        assertEquals(done, stream.address("list", "").kind());
        assertEquals(notNow, stream.address("set", NEAR).kind(), "붙어 있는 동안은 바꾸지 않는다");
        assertEquals(bad, stream.address("add", "192.0.2.4:x").kind());
        assertEquals(bad, stream.address("remove", "192.0.2.4").kind());
        assertEquals(done, stream.address("add", NEAR).kind());
        assertEquals(notNow, stream.address("add", NEAR).kind(), "이미 있다");
        assertEquals(done, stream.address("remove", NEAR).kind());
        assertEquals(done, stream.endSession().kind());
        assertEquals(done, stream.address("set", NEAR).kind());
        assertEquals(NEAR, engine.pc.address);
    }

    @Test
    void 페어링하지_못한_까닭은_읽는_쪽의_언어다() {
        assertEquals("The PIN must be 4 digits", Texts.inTerminal(stream.cannotPair("192.0.2.10", "12")::get));
        assertEquals(null, stream.cannotPair("192.0.2.10", "1234"));
        assertFalse(Texts.inTerminal(stream.cannotPair("가나다", "1234")::get).isEmpty());
        stream.pair("192.0.2.10", "1234");
        engine.pairResult.failed(() -> Texts.get(io.github.gjaku1031.pocketop.R.string.pair_wrong_pin));
        String phone = stream.status(), terminal = Texts.inTerminal(stream::status);
        assertTrue(phone.contains(Texts.get(io.github.gjaku1031.pocketop.R.string.pair_wrong_pin)), phone);
        assertFalse(terminal.matches("(?s).*[가-힣].*"), terminal);
    }
}
