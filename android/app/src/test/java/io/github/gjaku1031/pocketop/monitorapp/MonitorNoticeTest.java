package io.github.gjaku1031.pocketop.monitorapp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;

/** 모니터 안내 (#412 ②, ADR-0031 결정 3): 띄우는 중·깨짐 셋·Pocketop 이 내린 동안 */
class MonitorNoticeTest {

    /** 우분투·데스크탑이 깔리고 아직 뜨지 않은 처음 상태 */
    private static MonitorNotice.State installed() {
        MonitorNotice.State s = new MonitorNotice.State();
        s.desktopInstalled = true;
        return s;
    }

    @Test
    void 데스크탑이_뜨면_안내_없음() {
        MonitorNotice.State s = installed();
        s.desktopUp = true;
        assertEquals(MonitorNotice.Kind.NONE, MonitorNotice.of(s).kind);
    }

    @Test
    void 뜨는_중이면_진행_표시와_띄우는_중() {
        MonitorNotice.State s = installed();
        s.startingMs = 10_000;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.STARTING, n.kind);
        assertEquals("데스크톱 시작 중", n.title);
        assertEquals(null, n.phone);
        assertTrue(n.progress());
    }

    @Test
    void 우분투가_없거나_끊기면_설정의_우분투로() {
        MonitorNotice.State s = new MonitorNotice.State();
        s.noUbuntu = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.NO_UBUNTU, n.kind);
        assertTrue(n.message.contains("설정 > 우분투"), n.message);
        s = new MonitorNotice.State();
        s.ubuntuInterrupted = true;
        assertEquals(MonitorNotice.Kind.NO_UBUNTU, MonitorNotice.of(s).kind);
        assertEquals("우분투 설치 중단됨", MonitorNotice.of(s).title);
        s.cut = io.github.gjaku1031.pocketop.headline.PhoneHeadline.State.fake("cut").cut;
        assertEquals("우분투 설치 중단됨", MonitorNotice.of(s).title);
        assertEquals("6/7(우분투 설치) · 저장 공간 부족\n폰 홈의 ‘우분투 데스크톱’ 타일을 누르면 이어서 설치", MonitorNotice.of(s).message);
        s.cut = new io.github.gjaku1031.pocketop.guest.InstallCut(0, 0, null, io.github.gjaku1031.pocketop.guest.InstallCut.Why.STILL_ON);
        assertEquals("가상 머신을 끌 수 없음", MonitorNotice.of(s).title);
        assertEquals("우분투가 계속 받을 수 있음\n폰 다시 시작", MonitorNotice.of(s).message);
    }

    @Test
    void 까는_중에는_없다거나_끊겼다고_하지_않는다() {
        MonitorNotice.State s = new MonitorNotice.State();
        s.installing = true;
        s.ubuntuInterrupted = true;
        assertEquals("우분투 설치 중", MonitorNotice.of(s).title);
        s.ubuntuInterrupted = false;
        s.noUbuntu = true;
        assertEquals("우분투 설치 중", MonitorNotice.of(s).title);
        s = installed();   // 쓰던 우분투를 갱신하는 동안은 데스크탑의 일을 그대로
        s.desktopUp = true;
        s.installing = true;
        assertEquals(MonitorNotice.Kind.NONE, MonitorNotice.of(s).kind);
    }

    @Test
    void 데스크탑이_깔리지_않으면_설정의_우분투로() {
        MonitorNotice n = MonitorNotice.of(new MonitorNotice.State());
        assertEquals(MonitorNotice.Kind.NO_DESKTOP, n.kind);
        assertTrue(n.message.contains("설정 > 우분투"), n.message);
        assertFalse(n.progress());
    }

    @Test
    void 구십초를_넘거나_잇달아_죽으면_뜨지_않음() {
        MonitorNotice.State s = installed();
        s.startingMs = MonitorNotice.STARTING_LIMIT_MS;
        assertEquals(MonitorNotice.Kind.STARTING, MonitorNotice.of(s).kind);
        s.startingMs = MonitorNotice.STARTING_LIMIT_MS + 1;
        assertEquals(MonitorNotice.Kind.FAILED, MonitorNotice.of(s).kind);
        s = installed();
        s.gaveUp = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind);
        assertEquals("데스크톱이 반복 종료되어 중지됨", n.title);
        assertTrue(n.message.contains("타일로 다시 시작"), n.message);
        assertTrue(n.phone != null, "폰 화면에도 알린다");
        assertFalse(n.message.contains("닫혔어요"), "한 번도 뜨지 않았으면 닫힌 프로그램이 없다");
    }

    @Test
    void 스스로_죽어_다시_띄우는_중이면_닫힌_프로그램을_알린다() {
        MonitorNotice.State s = installed();
        s.lost = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.STARTING, n.kind);
        assertEquals("데스크톱이 종료되어 다시 시작 중", n.title);
        assertTrue(n.message.contains("열려 있던 프로그램은 닫힘"), n.message);
        assertTrue(n.phone.contains("닫힘"), n.phone);
        s.gaveUp = true;
        n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind);
        assertTrue(n.message.contains("열려 있던 프로그램은 닫힘"), n.message);
        s.held = MonitorNotice.QUIT;
        assertEquals(null, MonitorNotice.of(s).phone, "사용자가 끈 것은 알리지 않는다");
    }

    @Test
    void 깨짐_세_갈래의_글은_서로_다르다() {
        MonitorNotice.State a = new MonitorNotice.State();
        a.noUbuntu = true;
        MonitorNotice.State c = installed();
        c.gaveUp = true;
        String na = MonitorNotice.of(a).message, nb = MonitorNotice.of(new MonitorNotice.State()).message, nc = MonitorNotice.of(c).message;
        assertFalse(na.equals(nb) || nb.equals(nc) || na.equals(nc));
    }

    @Test
    void 폰의_메모리가_모자라면_얼마가_모자라고_무엇을_할지_말한다() {
        MonitorNotice.State s = installed();
        s.gaveUp = true;
        s.shortMb = 596;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind, "타일이 다시 켠다");
        assertEquals("폰 메모리가 부족하여 우분투를 켜지 못함", n.title);
        assertEquals(true, n.message.startsWith("596MB가 더 필요함\n"));
        assertEquals(true, n.phone.contains("596MB"));
        assertEquals(R.string.home_desktop_no_room, n.tile);
    }

    @Test
    void 돌다가_메모리가_모자라_껐으면_모니터와_폰에서_까닭을_말한다() {
        MonitorNotice.State s = installed();
        s.gaveUp = s.ranOut = s.lost = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals("폰 메모리가 부족하여 우분투를 껐습니다", n.title);
        assertEquals(n.title, n.phone);
        assertEquals("열려 있던 프로그램은 닫힘. 저장한 파일은 그대로\n폰의 우분투 데스크톱 타일로 다시 시작", n.message);
    }

    @Test
    void 우분투를_껐으면_죽었다고_하지_않고_켜는_법을_말한다() {
        MonitorNotice.State s = installed();
        s.gaveUp = s.ubuntuOff = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind, "타일이 다시 켠다");
        assertEquals("우분투 꺼짐", n.title);
        assertEquals("폰의 우분투 데스크톱 타일로 다시 시작", n.message);
        assertEquals(null, n.phone, "사용자가 끈 것은 알리지 않는다");
    }

    @Test
    void 켜지_못한_것은_되풀이해_죽은_것과_다르게_말한다() {
        MonitorNotice.State s = installed();
        s.gaveUp = s.failed = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind);
        assertEquals("데스크톱이 시작되지 않음", n.title);
        assertTrue(n.message.startsWith("폰의 우분투 데스크톱 타일로 다시 시작"), n.message);
    }

    @Test
    void 다른_Pocketop_이_켜져_있으면_죽은_것이_아니라_그렇다고_말한다() {
        MonitorNotice.State s = installed();
        s.gaveUp = s.otherApp = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind, "타일이 다시 띄운다");
        assertEquals("다른 Pocketop이 켜져 있어 데스크톱을 켜지 않음", n.title);
        assertTrue(n.message.contains("‘종료’"), n.message);
    }

    @Test
    void Pocketop_이_내린_동안은_그_까닭이_먼저() {
        MonitorNotice.State s = installed();
        s.desktopUp = true;
        s.held = R.string.notice_exporting;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.HELD, n.kind);
        assertEquals("백업 내보내는 중", n.title);
        assertEquals(Texts.get(MonitorNotice.HELD_HINT), n.message);
        s.heldHint = MonitorNotice.QUIT_HINT;
        assertEquals(Texts.get(MonitorNotice.QUIT_HINT), MonitorNotice.of(s).message);
    }

    @Test
    void 뜬_뒤_브라우저를_가져오는_중이면_그것() {
        MonitorNotice.State s = installed();
        s.desktopUp = true;
        s.browserStarting = true;
        assertEquals(MonitorNotice.Kind.BROWSER, MonitorNotice.of(s).kind);
    }
}
