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
    void 구십초를_넘으면_오래_걸린다고_하고_잇달아_죽으면_중지됐다고_한다() {
        MonitorNotice.State s = installed();
        s.startingMs = MonitorNotice.STARTING_LIMIT_MS;
        assertEquals(MonitorNotice.Kind.STARTING, MonitorNotice.of(s).kind);
        s.startingMs = MonitorNotice.STARTING_LIMIT_MS + 1;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind, "타일이 다시 띄운다");
        assertEquals("데스크톱 시작이 오래 걸리는 중", n.title);
        assertEquals(R.string.home_desktop_slow, n.tile);
        s = installed();
        s.gaveUp = true;
        n = MonitorNotice.of(s);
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
    void 켜지는_동안_어디까지_왔는지_말한다() {
        MonitorNotice.State s = installed();
        s.startingMs = 10_000;
        s.step = MonitorNotice.Step.UBUNTU;
        assertEquals("우분투 켜는 중", MonitorNotice.of(s).message);
        s.step = MonitorNotice.Step.DESKTOP;
        assertEquals("데스크톱 여는 중", MonitorNotice.of(s).message);
        s.lost = true;
        assertTrue(MonitorNotice.of(s).message.endsWith("\n데스크톱 여는 중"), MonitorNotice.of(s).message);
    }

    @Test
    void 우분투가_켜지거나_디스크를_살피는_동안은_오래_걸려도_다시_시작하라고_하지_않는다() {
        for (MonitorNotice.Step step : new MonitorNotice.Step[]{MonitorNotice.Step.UBUNTU, MonitorNotice.Step.DISK}) {
            MonitorNotice.State s = installed();
            s.step = step;
            s.startingMs = MonitorNotice.STARTING_LIMIT_MS + 1;
            MonitorNotice n = MonitorNotice.of(s);
            assertEquals(MonitorNotice.Kind.STARTING, n.kind, "타일이 다시 띄우지 않는다");
            assertEquals("데스크톱 시작이 오래 걸리는 중", n.title);
            assertFalse(n.message.contains("타일"), n.message);
            assertEquals(step == MonitorNotice.Step.DISK, n.recheckMs == 0, "디스크는 끝날 때까지 기다린다");
        }
    }

    @Test
    void 우분투가_끝내_켜지지_않으면_껐다_켜라고_한다() {
        MonitorNotice.State s = installed();
        s.step = MonitorNotice.Step.UBUNTU;
        s.startingMs = MonitorNotice.UBUNTU_LIMIT_MS + 1;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind);
        assertEquals("우분투가 켜지지 않음", n.title);
        assertTrue(n.message.startsWith("폰에서 Pocketop 종료 후 다시 열기"), n.message);
        s.step = MonitorNotice.Step.DISK;
        assertEquals(MonitorNotice.Kind.STARTING, MonitorNotice.of(s).kind);
    }

    @Test
    void 구십초가_될_때_다시_정한다() {
        MonitorNotice.State s = installed();
        s.startingMs = 10_000;
        assertEquals(MonitorNotice.STARTING_LIMIT_MS - 10_000 + 500, MonitorNotice.of(s).recheckMs);
        s.startingMs = MonitorNotice.STARTING_LIMIT_MS;
        assertEquals(1000, MonitorNotice.of(s).recheckMs);
        s.startingMs++;
        assertEquals(0, MonitorNotice.of(s).recheckMs);
    }

    @Test
    void 켜지_못한_까닭을_알면_모니터와_폰과_타일이_말한다() {
        MonitorNotice.State s = installed();
        s.why = new MonitorNotice.Why(null, "저장 공간 부족\n비우기", "저장 공간 부족", R.string.home_desktop_no_storage);
        assertEquals(MonitorNotice.Kind.STARTING, MonitorNotice.of(s).kind, "다시 켜기 시작했는데 앞의 까닭이 아직 남아 있다");
        s.gaveUp = s.failed = s.lost = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind, "타일이 다시 켠다");
        assertEquals("데스크톱이 시작되지 않음", n.title);
        assertEquals("열려 있던 프로그램은 닫힘. 저장한 파일은 그대로\n저장 공간 부족\n비우기", n.message);
        assertEquals("저장 공간 부족", n.phone);
        assertEquals(R.string.home_desktop_no_storage, n.tile);
        s.failed = s.lost = false;
        s.ubuntuOff = true;
        assertEquals("우분투 꺼짐", MonitorNotice.of(s).title);
        s.why = new MonitorNotice.Why("메모리 부족", "앱 닫기", "부족", R.string.home_desktop_no_room);
        s.lost = true;
        n = MonitorNotice.of(s);
        assertEquals("메모리 부족", n.title, "제목이 있는 까닭은 제 글만 보인다");
        assertEquals("앱 닫기", n.message);
    }

    @Test
    void 디스크가_상했으면_기다리라고_하지_않는다() {
        MonitorNotice.State s = installed();
        s.step = MonitorNotice.Step.UBUNTU;
        s.diskBroken = true;
        MonitorNotice n = MonitorNotice.of(s);
        assertEquals(MonitorNotice.Kind.FAILED, n.kind);
        assertEquals("우분투 디스크를 읽거나 고칠 수 없음", n.title);
        assertEquals(R.string.home_desktop_disk, n.tile);
    }

    @Test
    void 까닭이_늦게_오면_폰에도_다시_말한다() {
        MonitorNotice.State s = installed();
        s.gaveUp = true;
        MonitorNotice before = MonitorNotice.of(s);
        assertTrue(before.sameOnPhone(MonitorNotice.of(s)));
        assertFalse(before.sameOnPhone(null));
        s.why = new MonitorNotice.Why(null, "켜지 못함", "켜지 못함", R.string.home_desktop_failed);
        assertFalse(MonitorNotice.of(s).sameOnPhone(before));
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
