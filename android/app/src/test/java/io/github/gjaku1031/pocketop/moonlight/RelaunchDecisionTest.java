package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.moonlight.RelaunchDecision.Answer;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 다시 띄우기 판정 (#406): 소식 순서 표를 넣고 답을 본다. #270·#389·F-41 실기 경우를 소식 순서 그대로 적는다.
 * 실행(끊기·끝내기·다시 붙기)은 {@link MoonlightStreamTest}, PC 간격 통계는 {@link FrameTraceTest}.
 */
class RelaunchDecisionTest {
    private final FakeStreamEngine store = new FakeStreamEngine();
    private final RelaunchDecision decision = new RelaunchDecision(store);
    private static final String PC = "uuid-집PC";
    /** 마지막 '요청' 의 연결 */
    private RelaunchDecision.Attempt attempt;
    /** 답이 남긴 로그 줄들과 다시 띄울 때 보일 글들 (차례대로) */
    private final List<String> logs = new ArrayList<>(), shown = new ArrayList<>();

    /**
     * 소식 순서 표를 차례로 넣는다. 한 줄에 소식 하나. 답을 주는 소식(붙음·봄·모니터)은 {@code "소식 → 답"} 으로 적고(답: 그대로·알리기만·
     * 다시 띄움), 답이 다르면 그 줄을 알린다.
     * <pre>
     * 청함                 사용자가 붙기를 새로 청함 (문라이트로 들어오기·connect)
     * 요청 Hz [고정] [PC]   연결 시작 (고정 = set fps 로 정한 요청, PC 를 주지 않으면 집PC)
     * 띄움                 그 연결이 PC 세션을 새로 띄움 (noPcSession)
     * 붙음                 그 연결이 붙음
     * 봄 요청Hz 받은Hz      통계 스레드가 다른 박자를 봄 (rateMismatch)
     * 모니터 Hz            붙은 채 모니터 주사율이 바뀌어 지금 요청할 주사율
     * quit [PC]            사용자가 PC 세션을 끝냄
     * 끝냄                 Pocketop 이 PC 세션을 끝냈다는 답
     * </pre>
     */
    private void news(String... rows) {
        for (String row : rows) {
            String[] parts = row.split(" → ");
            String[] w = parts[0].trim().split(" ");
            Answer a = send(w);
            assertEquals(parts.length > 1 ? parts[1].trim() : null, a == null ? null : name(a.act), row + " | 로그 " + logs);
            if (a == null) continue;
            if (a.log != null) logs.add(a.log);
            if (a.why != null) shown.add(a.why);
            assertEquals(a.act == Answer.Act.RELAUNCH, a.why != null, "다시 띄울 때만 보일 글이 있다: " + row);
        }
    }

    private Answer send(String[] w) {
        switch (w[0]) {
            case "청함": decision.userAsked(); return null;
            case "요청": {
                boolean fixed = w.length > 2 && w[2].equals("고정");
                String pc = w.length > (fixed ? 3 : 2) ? "uuid-" + w[w.length - 1] : PC;
                attempt = decision.connecting(pc, hz(w[1]), !fixed);
                return null;
            }
            case "띄움": attempt.launched(); return null;
            case "붙음": return attempt.started();
            case "봄": return attempt.rateSeen(hz(w[1]), hz(w[2]));
            case "모니터": return decision.monitorRate(hz(w[1]));
            case "quit": decision.userQuit(w.length > 1 ? "uuid-" + w[1] : PC); return null;
            case "끝냄": decision.pcSessionEnded(attempt.pcUuid); return null;
            default: throw new IllegalArgumentException("모르는 소식: " + w[0]);
        }
    }

    private static int hz(String text) {
        int v = StreamSettings.milliHzOr(text, 0);
        if (v == 0) throw new IllegalArgumentException("Hz 가 아님: " + text);
        return v;
    }

    private static String name(Answer.Act act) {
        switch (act) {
            case KEEP: return "그대로";
            case NOTE: return "알리기만";
            default: return "다시 띄움";
        }
    }

    private String rateCant() { return store.values.get(RelaunchDecision.rateCantKey(PC)); }

    private String launchFps() { return store.values.get(RelaunchDecision.launchFpsKey(PC)); }

    private boolean logged(String part) { return logs.stream().anyMatch(l -> l.contains(part)); }

    // ================= 이어 붙은 세션이 다른 박자 (#270) =================
    @Test
    void 이어_붙은_PC_세션이_다른_주사율로_오면_한_번만_다시_띄운다() {
        news("청함", "요청 119.995",
                "붙음 → 그대로",                       // resume, 띄울 때의 기억 없음
                "봄 119.995 60 → 다시 띄움",
                "끝냄", "요청 119.995", "띄움",          // 다시 띄운 연결은 launch
                "붙음 → 그대로",
                "봄 119.995 60 → 알리기만");             // 새로 띄운 세션도 다르면 PC 가 못 낸다

        assertEquals(List.of("스트림 PC 의 화면이 60fps 로 남아 있어 PC 세션을 끝내고 119.995fps 로 다시 띄워요"), shown);
        assertEquals("스트림 PC 의 화면이 60fps 로 남아 있어 PC 세션을 끝내고 119.995fps 로 다시 띄워요 (이어 붙은 PC 세션의 가상 디스플레이는 예전 주사율 그대로다)",
                logs.get(1));
    }

    @Test
    void 같은_주사율의_mHz_차이는_알리기만_하고_한_번을_쓰지_않는다() {
        // 12-06 08:14 실기: 모니터에서 잰 값이 연결마다 수십 mHz 씩 달라 멈춘 화면에 이어 붙을 때마다 20초 검사가 다시 띄웠다
        news("청함", "요청 119.995", "붙음 → 그대로",
                "봄 119.995 119.936 → 알리기만",
                "봄 119.995 60 → 다시 띄움");

        assertEquals("스트림 PC 가 요청한 119.995fps 가 아니라 119.936fps 쯤으로 보낸다 — 2% 안의 차이(같은 주사율의 mHz 차이,"
                + " F-33)라 다시 띄우지 않는다. 맞추려면 moon \"quit\" 뒤 다시 붙는다", logs.get(1));
    }

    @Test
    void 다른_주사율_갈래는_요청과_2퍼센트_넘게_다를_때다() {
        String[][] cases = {
                // 요청, 받음, 답
                {"120", "117.6", "알리기만"}, {"120", "122.4", "알리기만"},   // 꼭 2%: 같은 갈래
                {"120", "117.599", "다시 띄움"}, {"120", "122.401", "다시 띄움"},
                {"59.951", "60", "알리기만"}, {"119.995", "144", "다시 띄움"}, {"59.951", "119.998", "다시 띄움"},
        };
        for (String[] c : cases) {
            news("청함", "요청 " + c[0], "봄 " + c[0] + " " + c[1] + " → " + c[2]);
        }
    }

    @Test
    void 끝내기가_안_먹어_또_이어_붙으면_되풀이하지_않고_사용자가_새로_청하면_다시_한_번() {
        news("청함", "요청 119.995", "붙음 → 그대로",
                "봄 119.995 60 → 다시 띄움",
                "요청 119.995",                        // 끝낼 PC 세션이 없었다: 이번에도 resume (끝냄 없음)
                "붙음 → 그대로",
                "봄 119.995 60 → 알리기만");
        assertTrue(logged("한 번 다시 띄운 뒤라 되풀이하지 않는다"), logs.toString());
        assertNull(rateCant(), "새로 띄운 세션이 아니라 PC 가 못 낸다는 증거가 아니다");

        news("청함", "요청 119.995", "붙음 → 그대로", "봄 119.995 60 → 다시 띄움");
    }

    // ================= 못 냄 기억 (#270 리뷰) =================
    @Test
    void 다시_띄운_세션도_다르면_그_PC_와_요청을_간직해_요청이_바뀔_때까지_다시_띄우지_않는다() {
        news("청함", "요청 119.995", "붙음 → 그대로", "봄 119.995 60 → 다시 띄움",
                "끝냄", "요청 119.995", "띄움", "붙음 → 그대로",
                "봄 119.995 60 → 알리기만");
        assertEquals("119.995", rateCant());
        assertTrue(logged("새로 띄운 PC 세션이라 PC 가 그 주사율을 못 낸다"), logs.toString());

        // 사용자가 새로 붙어 다시 그 60Hz 세션에 이어 붙음: 잰 값이 조금 달라도(119.974) 같은 요청이라 다시 띄우지 않는다
        logs.clear();
        news("청함", "요청 119.974", "붙음 → 그대로",
                "봄 119.974 60 → 알리기만");
        assertTrue(logged("새로 띄운 세션도 119.995fps 를 못 낸 PC 라 다시 띄우지 않는다"), logs.toString());

        // 요청이 다른 주사율 갈래로 바뀜 (144Hz 모니터): 다시 한 번
        news("봄 143.99 60 → 다시 띄움");
    }

    @Test
    void 새로_띄운_PC_세션이_다른_주사율이면_다시_띄우지_않는다() {
        news("청함", "요청 119.995", "띄움", "붙음 → 그대로",
                "봄 119.995 60 → 알리기만");
        assertEquals("119.995", rateCant(), "PC 가 그 주사율을 못 낸다");
    }

    @Test
    void 사용자가_PC_세션을_끝내면_그_PC_가_못_낸_주사율만_잊는다() {
        store.values.put(RelaunchDecision.rateCantKey(PC), "119.995");
        store.values.put(RelaunchDecision.rateCantKey("uuid-회사PC"), "119.995");

        news("quit");

        assertNull(rateCant());
        assertEquals("119.995", store.values.get(RelaunchDecision.rateCantKey("uuid-회사PC")), "다른 PC 의 것은 그대로");
        news("청함", "요청 119.995", "붙음 → 그대로", "봄 119.995 60 → 다시 띄움");
    }

    // ================= 붙은 채 모니터 주사율이 바뀜 (#389) =================
    @Test
    void 붙은_채_모니터가_다른_주사율로_다시_붙으면_다시_띄우고_새_요청으로_붙은_뒤로는_그대로() {
        // 12-06 실기: 120fps 를 받는 중 설정을 144 로 바꾸고 다시 꽂았더니 모니터는 144 인데 스트림은 120fps 그대로였다
        news("청함", "요청 119.995", "붙음 → 그대로",
                "모니터 119.995 → 그대로",
                "모니터 143.971 → 다시 띄움",
                "끝냄", "요청 143.971", "띄움", "붙음 → 그대로",
                "모니터 143.971 → 그대로");

        assertEquals(List.of("모니터 주사율이 바뀌어 PC 세션을 끝내고 143.971fps 로 다시 띄워요"), shown);
        assertEquals(List.of("모니터 주사율이 바뀌어 PC 세션을 끝내고 143.971fps 로 다시 띄워요 (붙어 있던 스트림은 119.995fps 로 요청한 것)"),
                logs.subList(1, logs.size()), "처음 줄은 붙을 때의 '띄울 때 요청한 fps 를 Pocketop 이 모른다'");
    }

    @Test
    void 모니터_주사율은_거꾸로도_같고_같은_갈래의_mHz_차이는_보지_않는다() {
        news("청함", "요청 143.971", "붙음 → 그대로",
                "모니터 143.9 → 그대로",                // 같은 갈래
                "모니터 119.995 → 다시 띄움");
    }

    @Test
    void 같은_바뀜으로는_한_번만() {
        // 박자를 다시 재도(기준 화면이 다시 걸림) 되풀이하지 않는다: 다시 띄우기가 안 먹어 아직 같은 연결이다
        news("청함", "요청 119.995", "붙음 → 그대로",
                "모니터 143.971 → 다시 띄움",
                "모니터 143.98 → 그대로",
                "모니터 59.951 → 다시 띄움");          // 다른 바뀜
    }

    @Test
    void set_fps_로_정한_요청은_모니터를_따르지_않는다() {
        news("청함", "요청 120 고정", "붙음 → 그대로",
                "모니터 143.971 → 그대로");
        assertFalse(decision.followsMonitor());
    }

    @Test
    void 새_주사율을_못_낸다고_간직한_PC_면_알리기만_하고_한_번만_적는다() {
        store.values.put(RelaunchDecision.rateCantKey(PC), "143.970");
        news("청함", "요청 119.995", "붙음 → 그대로",
                "모니터 143.971 → 알리기만",
                "모니터 143.971 → 그대로");
        assertEquals(List.of("모니터 주사율이 바뀌었다: 스트림은 119.995fps 로 요청했고 모니터는 지금 143.971fps 를 받는다 — 새로 띄운 세션도 "
                + "143.970fps 를 못 낸 PC 라 다시 띄우지 않는다 (moon \"quit\" 하면 잊는다)"), logs.subList(1, logs.size()));
    }

    @Test
    void 모니터로_다시_띄웠는데_끝내기가_안_먹어_예전_세션에_이어_붙으면_되풀이하지_않는다() {
        news("청함", "요청 119.995", "붙음 → 그대로",
                "모니터 143.971 → 다시 띄움",
                "요청 143.971", "붙음 → 그대로",         // resume: 예전 120Hz 세션
                "봄 143.971 120 → 알리기만");
        assertTrue(logged("한 번 다시 띄운 뒤라 되풀이하지 않는다"), logs.toString());
    }

    // ================= 띄울 때와 다른 주사율로 이어 붙음 (#389, F-41) =================
    @Test
    void 띄울_때와_다른_갈래로_이어_붙으면_프레임_간격과_상관없이_한_번_다시_띄운다() {
        // 12-06 실기: 144 로 띄운 세션에 120 으로 이어 붙으니 Apollo 가 가상 디스플레이 모드를 다시 걸지 않아 DWM 은 144, 캡처는 고른 120fps
        news("청함", "요청 143.971", "띄움", "붙음 → 그대로");
        assertEquals("143.971", launchFps());

        news("청함", "요청 119.995",
                "붙음 → 다시 띄움");
        assertEquals(List.of("스트림 PC 의 화면이 143.971Hz 로 남아 있어 PC 세션을 끝내고 119.995fps 로 다시 띄워요"), shown);
        assertEquals(List.of("이어 붙은 PC 세션을 Pocketop 이 143.971fps 로 띄웠다: 이번 요청 119.995fps 와 달라 가상 디스플레이가 143.971Hz 그대로다"
                + " (Apollo 는 이어 붙을 때 모드를 다시 걸지 않는다) — PC 세션을 끝내고 다시 띄운다 (Pocketop 이 띄운 세션만 안다: 다른 기기나 PC 쪽에서 다시"
                + " 띄웠으면 모른다)"), logs);

        news("끝냄");
        assertNull(launchFps(), "끝낸 PC 세션의 기억은 지운다");
        news("요청 119.995", "띄움", "붙음 → 그대로");
        assertEquals("119.995", launchFps(), "새로 띄운 요청을 기억");
    }

    @Test
    void 띄울_때와_같은_갈래로_이어_붙으면_그대로() {
        news("청함", "요청 119.995", "띄움", "붙음 → 그대로",
                "청함", "요청 119.974", "붙음 → 그대로");
        assertEquals(List.of("이어 붙은 PC 세션: Pocketop 이 119.995fps 로 띄운 세션이라 이번 요청 119.974fps 와 같은 갈래"
                + " (Pocketop 이 띄운 세션만 안다: 다른 기기나 PC 쪽에서 다시 띄웠으면 모른다)"), logs);
    }

    @Test
    void 띄울_때의_기억이_없으면_프레임_간격으로만_판정한다() {
        news("청함", "요청 119.995", "붙음 → 그대로",   // resume, 기억 없음 (앱을 다시 깔았다 등)
                "봄 119.995 143.97 → 다시 띄움");
        assertTrue(logs.get(0).startsWith("이어 붙은 PC 세션: 띄울 때 요청한 fps 를 Pocketop 이 모른다"), logs.toString());
    }

    @Test
    void 띄울_때와_다른_이어_붙기도_못_낸_주사율이면_다시_띄우지_않고_한_번만이다() {
        news("청함", "요청 143.971", "띄움", "붙음 → 그대로");
        store.values.put(RelaunchDecision.rateCantKey(PC), "119.995");
        news("청함", "요청 119.995", "붙음 → 알리기만");
        assertTrue(logged("새로 띄운 세션도 119.995fps 를 못 낸 PC 라 다시 띄우지 않는다"), logs.toString());

        news("quit",
                "청함", "요청 119.995", "붙음 → 다시 띄움",
                "요청 119.995", "붙음 → 알리기만");      // 끝내기가 안 먹어 또 이어 붙음
        assertTrue(logged("한 번 다시 띄운 뒤라 되풀이하지 않는다"), logs.toString());
    }

    @Test
    void 버린_연결이_본_새로_띄움은_그_연결의_요청으로_적고_새_연결에는_섞이지_않는다() {
        // noPcSession 은 연결을 버린 뒤에도 온다 (PC 의 소식). 그 연결의 launch 가 PC 에 닿았으면 다음 연결은 resume 이다
        RelaunchDecision.Attempt old = decision.connecting(PC, 143_971, true);
        news("청함", "요청 119.995");
        old.launched();

        assertEquals("143.971", launchFps());
        news("붙음 → 다시 띄움");
    }

    // ================= 통계 스레드의 눈 (Watch): 붙은 뒤 30초의 빠른 확인 =================
    private static final int ASKED_120 = 119_995;

    /** gaps 를 차례로 되풀이한 240개 간격 (ms, 0 = 끊긴 자리) */
    private static long[] recent(long... gaps) {
        long[] out = new long[240];
        for (int i = 0; i < out.length; i++) out[i] = gaps[i % gaps.length];
        return out;
    }

    /** 각 주사율 세션의 PC 간격 (ms 눈금으로 찍힌 꼴, 12-06 실기 기록): 60 = 17·16·17, 100 = 10, 120 = 8·8·9, 144 = 7 여섯에 6 하나 */
    private static final long[] AT60 = recent(17, 16, 17), AT100 = recent(10), AT120 = recent(8, 8, 9),
            AT144 = recent(7, 7, 7, 6, 7, 7, 7, 7, 7, 7, 7, 7, 7, 6);
    /** 멈춘 데스크탑: 바뀔 때만 드물게 와서 간격이 흩어진다 (12-06 07:37 실기, 120Hz 세션에 17.5fps·짧은 쪽 48ms) */
    private static final long[] STILL = recent(48, 50, 58, 100, 49, 66, 150, 83);

    /** 그 간격이 30초 동안 이어질 때 다른 박자를 봤다고 답하는지 */
    private static boolean flagged(int askedMilliHz, long[] gaps) {
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(askedMilliHz);
        for (int k = 0; k < 30; k++) if (w.early(gaps)) return true;
        return false;
    }

    @Test
    void 이어_붙은_60Hz_세션은_두_번_잇달아_보여야_답하고_연결마다_한_번이다() {
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(ASKED_120);

        assertFalse(w.early(AT60), "한 번으로는 답하지 않는다");
        assertTrue(w.early(AT60), "두 번 잇달아");
        assertEquals(16.667, w.last().periodNs / 1e6, 0.001, "근거는 마지막 본 박자");
        assertTrue(w.told());
        assertFalse(w.early(AT60), "연결마다 한 번");
        assertFalse(w.steady(FrameTrace.cadence(AT60, AT60.length)), "20초 검사도 그 뒤로는 답하지 않는다");
    }

    @Test
    void 사이에_다른_것이_끼면_처음부터_센다() {
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(ASKED_120);

        assertFalse(w.early(AT60));
        assertFalse(w.early(STILL), "멈춘 화면 (흩어짐): 판정하지 않고 센 것을 지운다");
        assertFalse(w.early(AT60), "다시 한 번째");
        assertTrue(w.early(AT60));
    }

    @Test
    void 요청과_세션의_주사율_짝마다_맞게_가른다() {
        // #389: 60↔120, 120↔144, 144↔60, 120↔100. 다른 짝은 답하고 같은 주사율(그 갈래의 mHz 차이 포함)은 답하지 않는다
        int a60 = 59_951, a100 = 99_990, a120 = ASKED_120, a144 = 143_970;
        assertTrue(flagged(a120, AT60), "120 요청 · 60Hz 세션");
        assertTrue(flagged(a60, AT120), "60 요청 · 120Hz 세션");
        assertTrue(flagged(a144, AT120), "144 요청 · 120Hz 세션 (12-06 09:19 실기)");
        assertTrue(flagged(a120, AT144), "120 요청 · 144Hz 세션");
        assertTrue(flagged(a144, AT60), "144 요청 · 60Hz 세션");
        assertTrue(flagged(a60, AT144), "60 요청 · 144Hz 세션");
        assertTrue(flagged(a120, AT100), "120 요청 · 100Hz 세션");
        assertTrue(flagged(a100, AT120), "100 요청 · 120Hz 세션");

        assertFalse(flagged(a60, AT60));
        assertFalse(flagged(a100, AT100));
        assertFalse(flagged(a120, AT120));
        assertFalse(flagged(a144, AT144));
    }

    @Test
    void 요청_박자로_이어진_간격을_한_번이라도_봤으면_60fps_영상이_돌아도_다른_주사율로_보지_않는다() {
        // #270 리뷰: 이어 붙은 120Hz 세션에서 60fps 유튜브가 돌면 PC 간격이 16.7ms 에 모인다. 그 전에 커서·창이 8ms 간격을 냈다
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(ASKED_120);
        assertFalse(w.early(recent(8, 9, 8, 17, 16)), "요청 박자(8.33ms)로 이어진 간격 셋이 있다");
        assertTrue(w.sawAskedBeat());

        for (int k = 0; k < 29; k++) assertFalse(w.early(AT60), k + "초");

        // 144Hz 세션에서 72fps 꼴(13.9ms)이 돌 때도 같다
        RelaunchDecision.Watch at144 = new RelaunchDecision.Watch(143_970);
        assertFalse(at144.early(recent(7, 7, 6, 14, 14, 14, 14, 14, 14, 14)));
        assertTrue(at144.sawAskedBeat());
        for (int k = 0; k < 29; k++) assertFalse(at144.early(recent(14, 14, 14, 13)), k + "초");
    }

    @Test
    void 다른_세션의_간격은_요청_박자로_보지_않는다() {
        // #389 실기: 144 요청(6.94ms)에 120Hz 세션 (8·9ms). 예전 기준(요청의 1.25배 = 8.68ms 미만)은 8ms 를 요청 박자로 보았다
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(143_970);
        w.early(AT120);
        assertFalse(w.sawAskedBeat());

        // 60Hz 세션도 PC 시각이 흔들려 7·8ms 간격을 홀로 낸다 (363-branch 기록: 4095개 가운데 6·7·8ms 27개). 이어지지 않으면 요청 박자가 아니다
        RelaunchDecision.Watch asked120 = new RelaunchDecision.Watch(ASKED_120);
        asked120.early(recent(17, 16, 17, 8, 26, 17, 16, 17, 7, 9, 17));
        assertFalse(asked120.sawAskedBeat());

        // 끊긴 자리(0)는 넘지 않는다: 8·8 다음에 끊기고 9
        RelaunchDecision.Watch broken = new RelaunchDecision.Watch(ASKED_120);
        broken.early(recent(17, 8, 8, 0, 9, 17, 16));
        assertFalse(broken.sawAskedBeat());
    }

    @Test
    void 요청보다_빠른_세션도_모였으면_답한다() {
        // #389: 60 을 청했는데 120Hz 세션이면 8.33ms 에 모이고 16.7ms 로 이어진 구간이 없다. 예전에는 20초 검사에 맡겼다
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(59_948);
        assertFalse(w.early(AT120));
        assertTrue(w.early(AT120));
        assertFalse(w.sawAskedBeat());
    }

    // ================= 통계 스레드의 눈 (Watch): 20초 검사 =================
    /** 한 값에 모인 박자 (hz) */
    private static FrameTrace.Cadence steadyAt(double hz) {
        return new FrameTrace.Cadence(2400, 2400, 1000 / hz, (long) (1000 / hz), Math.round(1e9 / hz));
    }

    @Test
    void 이십초_검사는_모인_박자가_요청과_400ppm_넘게_다를_때만_답한다() {
        assertFalse(new RelaunchDecision.Watch(59_951).steady(steadyAt(59.963)), "200ppm: 20초로는 250ppm 까지 틀리게 나온다 (12-01 실기)");
        assertFalse(new RelaunchDecision.Watch(60_000).steady(steadyAt(59.977)), "383ppm");
        assertTrue(new RelaunchDecision.Watch(60_000).steady(steadyAt(59.951)), "60.000 과 59.951 은 820ppm");
        assertTrue(new RelaunchDecision.Watch(ASKED_120).steady(steadyAt(119.936)), "492ppm: 12-06 08:14 의 mHz 차이");
        assertFalse(new RelaunchDecision.Watch(ASKED_120).steady(new FrameTrace.Cadence(2400, 1200, 8.3, 8, 0)), "흩어졌으면 답하지 않는다");
    }

    // ================= 실기 경우: 눈과 판정을 이어서 =================
    /** 30초 동안 1초마다 그 간격을 보고 다른 박자를 봤으면 그 소식("봄 요청 받은")을 넣는다. 본 박자의 Hz (못 봤으면 0) */
    private double watch30(RelaunchDecision.Watch w, int askedMilliHz, long[] gaps, String answer) {
        for (int k = 0; k < 30; k++) {
            if (!w.early(gaps)) continue;
            int got = (int) Math.round(w.last().hz() * 1000);
            news("봄 " + RelaunchDecision.hzText(askedMilliHz) + " " + RelaunchDecision.hzText(got) + " → " + answer);
            return got / 1000.0;
        }
        return 0;
    }

    @Test
    void 실기_멈춘_화면에_이어_붙어도_다시_띄우지_않는다() {
        // 12-06 07:37: 예전 판정(간격 아래 10%)이 120Hz 세션의 멈춘 데스크탑을 20.8fps 로 읽어 이어 붙은 세션을 쓸데없이 다시 띄웠다
        news("청함", "요청 119.995", "붙음 → 그대로");
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(ASKED_120);

        assertEquals(0, watch30(w, ASKED_120, STILL, "-"));
        assertFalse(w.steady(FrameTrace.cadence(STILL, STILL.length)), "20초 검사도 흩어진 간격은 보지 않는다");
        assertTrue(shown.isEmpty());
    }

    @Test
    void 실기_120Hz_세션에서_60fps_영상이_돌아도_다시_띄우지_않는다() {
        news("청함", "요청 119.995", "붙음 → 그대로");
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(ASKED_120);
        assertFalse(w.early(recent(8, 9, 8, 17, 16)), "붙은 직후 커서·창이 8ms 간격을 잇달아 냈다");

        assertEquals(0, watch30(w, ASKED_120, AT60, "-"));
        assertTrue(shown.isEmpty());
    }

    @Test
    void 실기_60Hz_세션에_120_으로_이어_붙으면_빠른_확인이_보고_한_번_다시_띄운다() {
        news("청함", "요청 119.995", "붙음 → 그대로");
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(ASKED_120);

        assertEquals(60.0, watch30(w, ASKED_120, AT60, "다시 띄움"), 0.01);
        assertEquals(List.of("스트림 PC 의 화면이 60fps 로 남아 있어 PC 세션을 끝내고 119.995fps 로 다시 띄워요"), shown);
    }

    @Test
    void 실기_144_요청에_120Hz_세션이면_빠른_확인이_본다() {
        // 12-06 09:19: 예전 기준은 120Hz 세션의 8ms 를 144 요청의 박자로 보아 이어 붙은 120Hz 세션을 그대로 썼다
        news("청함", "요청 143.97", "붙음 → 그대로");
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(143_970);

        assertEquals(120.0, watch30(w, 143_970, AT120, "다시 띄움"), 0.01);
    }

    @Test
    void 실기_mHz_차이는_20초_검사가_보고_알리기만_한다() {
        // 12-06 08:14: 119.995 를 청했는데 119.936 으로 온다 (F-33 의 맞춤). 같은 갈래라 멈춘 화면에 이어 붙을 때마다 다시 띄우면 안 된다
        news("청함", "요청 119.995", "붙음 → 그대로");
        RelaunchDecision.Watch w = new RelaunchDecision.Watch(ASKED_120);
        assertEquals(0, watch30(w, ASKED_120, AT120, "-"), "빠른 확인은 같은 갈래를 보지 않는다");

        assertTrue(w.steady(steadyAt(119.936)));
        news("봄 119.995 119.936 → 알리기만");
        assertTrue(shown.isEmpty());
    }
}
