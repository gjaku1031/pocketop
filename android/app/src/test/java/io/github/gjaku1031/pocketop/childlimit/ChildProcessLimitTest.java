package io.github.gjaku1031.pocketop.childlimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.Status;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;

import org.junit.jupiter.api.Test;

/** 자식 프로세스 한도의 값 판정과 셸 명령 (#21) */
class ChildProcessLimitTest {
    private static final int A11 = 30, A12 = 31, A13 = 33, A17 = 37;

    @Test
    void 안드로이드_11_에는_한도가_없다() {
        assertEquals(Status.NOT_APPLICABLE, ChildProcessLimit.status(A11, null, null));
        assertEquals(Status.NOT_APPLICABLE, ChildProcessLimit.status(A11, "true", null));
        assertFalse(Status.NOT_APPLICABLE.limited());
    }

    @Test
    void 설정이_false_나_0_이면_꺼진_것() {
        assertEquals(Status.OFF, ChildProcessLimit.status(A13, "false", null));
        assertEquals(Status.OFF, ChildProcessLimit.status(A13, " False\n", null));
        assertEquals(Status.OFF, ChildProcessLimit.status(A17, "0", null));
        assertFalse(Status.OFF.limited());
    }

    @Test
    void 설정이_다른_값이면_켜진_것() {
        assertEquals(Status.ON, ChildProcessLimit.status(A13, "true", null));
        assertEquals(Status.ON, ChildProcessLimit.status(A13, "1", "false"));
        assertTrue(Status.ON.limited());
    }

    @Test
    void 설정이_비면_속성을_본다() {
        assertEquals(Status.OFF, ChildProcessLimit.status(A13, null, "false"));
        assertEquals(Status.OFF, ChildProcessLimit.status(A13, "  ", "false"));
        assertEquals(Status.ON, ChildProcessLimit.status(A13, "", "true"));
        // settings get 이 값이 없을 때 내는 글도 빈 것으로
        assertEquals(Status.OFF, ChildProcessLimit.status(A13, "null", "false"));
    }

    @Test
    void 둘_다_없으면_기본을_따르므로_풀어야_한다() {
        assertEquals(Status.UNSET, ChildProcessLimit.status(A13, null, null));
        assertEquals(Status.UNSET, ChildProcessLimit.status(A13, "", ""));
        assertTrue(Status.UNSET.limited());
    }

    @Test
    void 안드로이드_12_는_우리가_설정에_남긴_표시로_안다() {
        assertEquals(Status.UNSET, ChildProcessLimit.status(A12, null, null));
        assertEquals(Status.OFF, ChildProcessLimit.status(A12, "false", null));
    }

    @Test
    void 푸는_명령은_설정을_쓰고_바로_읽는다() {
        assertEquals("settings put global settings_enable_monitor_phantom_procs false; settings get global settings_enable_monitor_phantom_procs",
                ChildProcessLimit.offCommand(A13));
        assertEquals(ChildProcessLimit.offCommand(A13), ChildProcessLimit.offCommand(A17));
    }

    @Test
    void 안드로이드_12_는_한도_값을_올리고_동기화를_끈다() {
        String c = ChildProcessLimit.offCommand(A12);
        assertTrue(c.startsWith("device_config set_sync_disabled_for_tests persistent; "));
        assertTrue(c.contains("device_config put activity_manager max_phantom_processes 2147483647; "));
        assertTrue(c.contains("settings put global settings_enable_monitor_phantom_procs false; "));
        assertTrue(c.endsWith("device_config get activity_manager max_phantom_processes"));
    }

    @Test
    void 명령에_따옴표와_치환이_없다() {
        for (int sdk : new int[]{A12, A13}) {
            String c = ChildProcessLimit.offCommand(sdk);
            assertFalse(c.contains("\"") || c.contains("'") || c.contains("$") || c.contains("`"), c);
        }
    }

    @Test
    void 마지막_줄이_읽은_값이다() {
        assertTrue(ChildProcessLimit.verified(A13, "false\r\n"));
        assertTrue(ChildProcessLimit.verified(A13, "\nfalse\n\n"));
        assertFalse(ChildProcessLimit.verified(A13, "true\n"));
        assertFalse(ChildProcessLimit.verified(A13, "null\n"));
        assertFalse(ChildProcessLimit.verified(A13, ""));
        assertFalse(ChildProcessLimit.verified(A13, null));
        // 쓰기가 거절되면 오류 글 뒤에 옛 값이 온다
        assertFalse(ChildProcessLimit.verified(A13, "Exception occurred while executing 'put':\njava.lang.SecurityException: denied\ntrue\n"));
    }

    @Test
    void 안드로이드_12_는_한도_값으로_확인한다() {
        assertTrue(ChildProcessLimit.verified(A12, "2147483647\n"));
        assertFalse(ChildProcessLimit.verified(A12, "32\n"));
        assertFalse(ChildProcessLimit.verified(A12, "false\n"));
    }

    @Test
    void 셸_길이_막_됐을_때만_푼다() {
        assertTrue(ChildProcessLimit.shellOpened(PacesetterStatus.PAIRING, PacesetterStatus.PAIRED));
        assertTrue(ChildProcessLimit.shellOpened(PacesetterStatus.WORKING, PacesetterStatus.APPLIED));
        assertTrue(ChildProcessLimit.shellOpened(null, PacesetterStatus.APPLIED));
        // 같은 상태가 다시 알려질 때(자세한 글만 바뀜)는 아니다
        assertFalse(ChildProcessLimit.shellOpened(PacesetterStatus.APPLIED, PacesetterStatus.APPLIED));
        assertFalse(ChildProcessLimit.shellOpened(PacesetterStatus.APPLIED, PacesetterStatus.WORKING));
        assertFalse(ChildProcessLimit.shellOpened(PacesetterStatus.WORKING, PacesetterStatus.WIRELESS_OFF));
        assertFalse(ChildProcessLimit.shellOpened(PacesetterStatus.PAIRING, PacesetterStatus.NOT_PAIRED));
    }

    // ================= 푸는 길 =================
    /** 가짜 폰: 읽기 값의 차례, 권한, 직접 쓰기의 답, 셸의 답. 무엇을 했는지 적는다 */
    private static final class FakePhone implements ChildProcessLimit.Phone {
        final java.util.ArrayDeque<Status> reads = new java.util.ArrayDeque<>();
        boolean granted;
        String writeFails;
        ChildProcessLimit.Shell shell = new ChildProcessLimit.Shell(true, "false\n", "");
        final java.util.List<String> did = new java.util.ArrayList<>();

        FakePhone(Status... values) { reads.addAll(java.util.List.of(values)); }

        @Override public Status read() { did.add("읽기"); return reads.size() > 1 ? reads.poll() : reads.peek(); }
        @Override public boolean granted() { return granted; }
        @Override public String writeDirect() { did.add("직접"); return writeFails; }
        @Override public ChildProcessLimit.Shell shell(String command) { did.add("셸 " + command); return shell; }
        long shells() { return did.stream().filter(d -> d.startsWith("셸")).count(); }
    }

    @Test
    void 이미_풀렸으면_아무것도_하지_않는다() {
        FakePhone p = new FakePhone(Status.OFF);
        p.granted = true;
        assertEquals(ChildProcessLimit.Way.ALREADY, ChildProcessLimit.lift(A17, p).way());
        assertEquals(java.util.List.of("읽기"), p.did);
    }

    @Test
    void 권한이_있으면_앱이_직접_쓰고_읽어_확인하며_셸에_붙지_않는다() {
        FakePhone p = new FakePhone(Status.UNSET, Status.OFF);
        p.granted = true;
        ChildProcessLimit.Lift r = ChildProcessLimit.lift(A17, p);
        assertEquals(ChildProcessLimit.Way.DIRECT, r.way());
        assertEquals(java.util.List.of("읽기", "직접", "읽기"), p.did);
        assertTrue(r.log().contains("받아 둔 권한"), r.log());
    }

    @Test
    void 권한이_없으면_예전처럼_셸() {
        FakePhone p = new FakePhone(Status.ON);
        ChildProcessLimit.Lift r = ChildProcessLimit.lift(A13, p);
        assertEquals(ChildProcessLimit.Way.SHELL, r.way());
        assertFalse(p.did.contains("직접"));
        assertEquals(1, p.shells());
    }

    @Test
    void 직접_쓰기가_실패하면_셸로_넘어가고_까닭을_남긴다() {
        FakePhone p = new FakePhone(Status.UNSET);
        p.granted = true;
        p.writeFails = "SecurityException";
        ChildProcessLimit.Lift r = ChildProcessLimit.lift(A17, p);
        assertEquals(ChildProcessLimit.Way.SHELL, r.way());
        assertTrue(r.log().contains("SecurityException"), r.log());
    }

    @Test
    void 쓴_뒤_풀렸다고_읽히지_않으면_셸로_넘어간다() {
        // 설정 읽기가 막힌 폰: 썼어도 UNSET 으로 읽힌다
        FakePhone p = new FakePhone(Status.UNSET, Status.UNSET);
        p.granted = true;
        ChildProcessLimit.Lift r = ChildProcessLimit.lift(A17, p);
        assertEquals(ChildProcessLimit.Way.SHELL, r.way());
        assertEquals(1, p.shells());
        assertTrue(r.log().contains("읽은 값 UNSET"), r.log());
    }

    @Test
    void 안드로이드_12_는_권한이_있어도_셸() {
        FakePhone p = new FakePhone(Status.UNSET);
        p.granted = true;
        p.shell = new ChildProcessLimit.Shell(true, ChildProcessLimit.MAX + "\n", "");
        assertEquals(ChildProcessLimit.Way.SHELL, ChildProcessLimit.lift(A12, p).way());
        assertFalse(p.did.contains("직접"));
    }

    @Test
    void 둘_다_안_되면_실패를_알린다() {
        FakePhone p = new FakePhone(Status.ON);
        p.shell = new ChildProcessLimit.Shell(false, "", "페어링 안 됨");
        ChildProcessLimit.Lift r = ChildProcessLimit.lift(A17, p);
        assertEquals(ChildProcessLimit.Way.FAILED, r.way());
        assertTrue(r.log().contains("페어링 안 됨"), r.log());
        p.shell = new ChildProcessLimit.Shell(true, "Security exception\n", "");
        assertEquals(ChildProcessLimit.Way.FAILED, ChildProcessLimit.lift(A17, p).way());
    }

    // ================= 데스크탑 설치 문턱 =================
    @Test
    void 풀렸다고_읽힐_때만_페어링_없이_연다() {
        assertEquals(ChildProcessLimit.Gate.OPEN, ChildProcessLimit.gate(Status.OFF, false), "개발자 옵션 스위치나 앱이 쓴 값");
        assertEquals(ChildProcessLimit.Gate.OPEN, ChildProcessLimit.gate(Status.NOT_APPLICABLE, false));
        assertEquals(ChildProcessLimit.Gate.LIMITED, ChildProcessLimit.gate(Status.ON, false));
        assertEquals(ChildProcessLimit.Gate.UNCONFIRMED, ChildProcessLimit.gate(Status.UNSET, false), "속성을 읽지 못하는 폰은 막는 쪽");
    }

    @Test
    void 셸_길이_있으면_예전처럼_연다() {
        assertEquals(ChildProcessLimit.Gate.OPEN, ChildProcessLimit.gate(Status.ON, true));
        assertEquals(ChildProcessLimit.Gate.OPEN, ChildProcessLimit.gate(Status.UNSET, true));
    }
}
