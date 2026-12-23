package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.pacesetter.SfDump;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 연결 순간 경주의 순서 (#271): 가짜 HAL·가짜 SF·가짜 시계로. 표는 12-05 이 폰 + DELL S2725DC */
class RaceLoopTest {
    static final long POLL = 1_000_000, CALL = 100_000;   // 폴링 1ms, HAL 호출 한 번 0.1ms
    static final HalMode QHD60 = ModePickTest.QHD60, QHD144 = ModePickTest.QHD144, QHD120 = ModePickTest.QHD120, FHD120 = ModePickTest.FHD120;

    long now = 5_000_000_000L;

    /** 가짜 HAL: 호출마다 시계가 0.1ms 가고, 부른 것을 적는다 */
    final class FakeHal implements Hal {
        boolean connected;
        List<HalMode> table = List.of(QHD60, QHD144, QHD120, FHD120);
        int active;
        /** 이 이름의 호출을 이 횟수만큼 실패시킨다 */
        String failOn;
        int failTimes;
        /** setActiveConfig 를 받고도 모드를 안 바꾼다 */
        boolean ignoreSet;
        final List<String> calls = new ArrayList<>();

        private void call(String name) throws HalFailure {
            now += CALL;
            calls.add(name);
            String method = name.contains("(") ? name.substring(0, name.indexOf('(')) : name;
            if (method.equals(failOn) && failTimes > 0) {
                failTimes--;
                throw new HalFailure("가짜 실패");
            }
        }

        @Override public boolean connected() throws HalFailure { call("connected"); return connected; }
        @Override public int configCount() throws HalFailure { call("count"); return table.size(); }
        @Override public int activeConfig() throws HalFailure { call("active"); return active; }
        @Override public HalMode mode(int i) throws HalFailure { call("mode(" + i + ")"); return i < table.size() ? table.get(i) : null; }
        @Override public void setActiveConfig(int i) throws HalFailure { call("set(" + i + ")"); if (!ignoreSet) active = i; }

        /** 모니터를 꽂는다: HWC 가 화면을 새로 만들어 선호 모드(0)로 */
        void plug() { connected = true; active = 0; }
        void unplug() { connected = false; }
    }

    final FakeHal hal = new FakeHal();
    SfDump.ActiveMode sfSees;
    int sfAsked;
    /** 이른 신호 (가짜): 삼성 sysfs 두 파일의 값. null 은 못 읽음. 기본은 아무것도 안 꽂힘 (시험 대부분이 30초 안이라 빠른 폴링만 본다) */
    String otg = "UNKNOWN", monitorInfo = "";
    int hintAsked;

    RaceLoop.Hint.Seen hint() {
        hintAsked++;
        return SamsungPlugHint.of(otg, monitorInfo);
    }
    final List<String> logs = new ArrayList<>(), warns = new ArrayList<>(), status = new ArrayList<>();

    RaceLoop loop(int hz) {
        return new RaceLoop(hal, () -> { sfAsked++; return sfSees; }, () -> now, this::hint, new RaceLoop.Report() {
            @Override public void log(boolean warn, String line) { (warn ? warns : logs).add(line); }
            @Override public void status(String line) { status.add(line); }
        }, Backoff.none(hz), hz, POLL);
    }

    final RaceLoop loop = loop(120);

    /** tick 한 번 하고 그만큼 시계를 보낸다. 쉰 시간 */
    long tick() {
        long ns = loop.tick();
        now += ns;
        return ns;
    }

    static SfDump.ActiveMode sf(int hwcId, double hz) { return new SfDump.ActiveMode(hwcId, "2560x1440", hz); }

    /** 화면이 없는 채로 몇 번 돌려 폴링 상태로 */
    void idle() {
        for (int i = 0; i < 3; i++) assertEquals(POLL, tick());
        hal.calls.clear();
    }

    /** 꽂고 → 걸고 → SF 가 그 모드로 읽음 (이김) */
    void plugAndWin() {
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, tick());
        sfSees = sf(hal.active, 120);
        assertEquals(RaceLoop.PRESENT_NS, tick());
    }

    @Test void 화면이_없으면_연결됐는지만_폴링_간격마다_묻는다() {
        for (int i = 0; i < 5; i++) assertEquals(POLL, tick());
        assertEquals(List.of("connected", "connected", "connected", "connected", "connected"), hal.calls);
        assertEquals(List.of("기다림: 외부 화면 없음 (목표 120Hz, 폴링 1000us, 30초 뒤 느린 폴링 · otg_speed UNKNOWN · monitor_info 빈 값)"), logs);
    }

    @Test void 화면이_보이는_순간_표를_읽어_120Hz_를_건다() {
        idle();
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, tick());
        // 딱 맞는 2번을 만나 3번은 읽지 않는다
        assertEquals(List.of("connected", "active", "mode(0)", "count", "mode(1)", "mode(2)", "set(2)", "active"), hal.calls);
        assertEquals(2, hal.active);
        assertEquals("연결 감지 (직전 폴링 1.20ms 전, 그동안 가장 긴 폴링 간격 1.10ms) · 지금 모드 0 = 2560x1440 60.00Hz"
                + " · 목표 모드 2 = 2560x1440 120.00Hz (표 4개, HAL 읽기 5번, +0.50ms) · setActiveConfig 끝 +0.60ms · 되읽기 모드 2",
                logs.get(logs.size() - 1));
        assertEquals(0, sfAsked, "판정은 0.7초 뒤부터");
    }

    @Test void SF_가_건_모드로_읽었으면_이김() {
        idle();
        plugAndWin();
        assertEquals("이김: SurfaceFlinger 가 모니터를 모드 2 (2560x1440 120.00Hz) 로 읽음 (setActiveConfig 는 연결 감지 +0.60ms 에 끝남) · 이김 1 · 짐 0 · 실패 0",
                logs.get(logs.size() - 1));
        assertEquals(logs.get(logs.size() - 1), status.get(status.size() - 1));
        assertTrue(warns.isEmpty());
        assertEquals(2, hal.active, "그대로 둔다");
    }

    @Test void SF_가_처음_모드로_읽었으면_짐_되돌린다() {
        idle();
        hal.plug();
        tick();
        sfSees = sf(0, 60);
        hal.calls.clear();
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertEquals(List.of("connected", "active", "set(0)"), hal.calls);
        assertEquals(0, hal.active);
        assertEquals("짐: SurfaceFlinger 는 모니터를 모드 0 (2560x1440 60.00Hz) 로 읽음 (setActiveConfig 는 연결 감지 +0.60ms 에 끝남, 늦었다)"
                + " · 모드 0 로 되돌림 · 이김 0 · 짐 1 · 실패 0", warns.get(0));
        assertEquals(warns.get(0), status.get(status.size() - 1));
        // 판정은 한 번
        hal.calls.clear();
        tick();
        assertEquals(List.of("connected"), hal.calls);
    }

    @Test void SF_에_화면이_아직_없으면_기다렸다_판정한다() {
        idle();
        hal.plug();
        tick();
        assertEquals(RaceLoop.JUDGE_NS, tick());
        assertEquals(RaceLoop.JUDGE_NS, tick());
        assertEquals(2, sfAsked);
        sfSees = sf(2, 120);
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertTrue(logs.get(logs.size() - 1).startsWith("이김: "));
    }

    @Test void 끝내_SF_를_못_읽으면_판정_못_함_모드는_그대로() {
        idle();
        hal.plug();
        tick();
        long ns;
        do { ns = tick(); } while (ns == RaceLoop.JUDGE_NS);
        assertEquals(RaceLoop.PRESENT_NS, ns);
        assertEquals("판정 못 함: 6초 안에 SurfaceFlinger 덤프에서 외부 화면의 activeMode 를 못 읽음 — 모드 2 는 그대로 둔다", warns.get(0));
        assertEquals(2, hal.active);
        assertFalse(hal.calls.contains("set(0)"));
    }

    @Test void 다음_연결은_본_번호만_다시_읽어_건다() {
        idle();
        plugAndWin();
        hal.unplug();
        assertEquals(POLL, tick());
        assertTrue(logs.get(logs.size() - 1).startsWith("화면이 사라짐 (연결 "), logs.get(logs.size() - 1));
        tick();
        hal.calls.clear();
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, tick());
        assertEquals(List.of("connected", "active", "mode(0)", "mode(2)", "set(2)", "active"), hal.calls);
        assertTrue(logs.get(logs.size() - 1).contains("(빠른 길, HAL 읽기 3번, +0.30ms) · setActiveConfig 끝 +0.40ms"), logs.get(logs.size() - 1));
    }

    @Test void 번호가_달라졌으면_표를_다시_읽는다() {
        idle();
        plugAndWin();
        hal.unplug();
        tick();
        // 같은 모니터가 다른 번호로 붙었다: 2번이 이제 1080p120
        hal.table = List.of(QHD60, QHD144, FHD120, QHD120);
        hal.calls.clear();
        hal.plug();
        tick();
        assertEquals(List.of("connected", "active", "mode(0)", "mode(2)", "count", "mode(1)", "mode(2)", "mode(3)", "set(3)", "active"), hal.calls);
        assertEquals(3, hal.active);
    }

    @Test void 다른_모니터면_지난_번호를_쓰지_않는다() {
        idle();
        plugAndWin();
        hal.unplug();
        tick();
        // 선호 모드가 1080p60 인 모니터: 지난 연결의 "지금 모드"와 다르다
        HalMode fhd60 = new HalMode(1920, 1080, 16666666, false);
        hal.table = List.of(fhd60, QHD60, QHD120, FHD120);
        hal.calls.clear();
        hal.plug();
        tick();
        assertEquals(List.of("connected", "active", "mode(0)", "count", "mode(1)", "mode(2)", "mode(3)", "set(3)", "active"), hal.calls);
    }

    @Test void 상주가_뜰_때_이미_꽂혀_있으면_걸지_않고_번호만_봐_둔다() {
        hal.plug();
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertFalse(hal.calls.toString().contains("set("));
        assertEquals("이미 연결돼 있음: 지금 모드 0 = 2560x1440 60.00Hz — 이 연결은 건드리지 않는다 (연결 뒤 전환은 SF 가 모른다). "
                + "다음 연결에 모드 2 = 2560x1440 120.00Hz 를 건다", logs.get(0));
        // 뽑았다 꽂으면 빠른 길로 건다
        hal.unplug();
        tick();
        hal.calls.clear();
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, tick());
        assertEquals(List.of("connected", "active", "mode(0)", "mode(2)", "set(2)", "active"), hal.calls);
    }

    @Test void 같은_해상도에_목표가_없으면_걸지_않는다() {
        idle();
        hal.table = List.of(QHD60, QHD144, FHD120);
        hal.plug();
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertFalse(hal.calls.toString().contains("set("));
        assertTrue(warns.get(0).endsWith(" — 목표 없음: 같은 해상도에 120Hz(±1Hz) 모드가 없다 (모드 3개) — 걸지 않고 모니터의 선호 모드로 붙는다"), warns.get(0));
        assertEquals(warns.get(0), status.get(status.size() - 1), "race status 에도 같은 한 줄");
        // 이 연결에서는 다시 하지 않는다
        hal.calls.clear();
        tick();
        assertEquals(List.of("connected"), hal.calls);
    }

    @Test void 설정한_주사율의_모드가_모니터에_없으면_선호_모드로_붙는다() {
        // #389: 설정 monitorHz 가 커스텀 75 인데 DELL 표(60·144·120)에는 75±1Hz 가 없다
        RaceLoop custom = loop(75);
        custom.tick();
        now += POLL;
        hal.plug();
        custom.tick();
        assertFalse(hal.calls.toString().contains("set("));
        assertTrue(status.get(status.size() - 1).endsWith(" — 목표 없음: 같은 해상도에 75Hz(±1Hz) 모드가 없다 (모드 4개) — 걸지 않고 모니터의 선호 모드로 붙는다"),
                status.get(status.size() - 1));

        // 144 로 정하면 144 를 건다
        hal.unplug();
        hal.calls.clear();
        RaceLoop at144 = loop(144);
        at144.tick();
        now += POLL;
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, at144.tick());
        assertTrue(hal.calls.contains("set(1)"), hal.calls.toString());
    }

    @Test void 모니터가_이미_목표로_붙으면_걸지_않는다() {
        idle();
        hal.table = List.of(QHD120, QHD60);
        hal.plug();
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertEquals(List.of("connected", "active", "mode(0)"), hal.calls);
        assertTrue(logs.get(logs.size() - 1).endsWith(" — 이미 목표(120Hz)라 걸지 않는다"));
    }

    @Test void 목표를_144_로_주면_144_를_건다() {
        RaceLoop l = loop(144);
        for (int i = 0; i < 3; i++) now += l.tick();
        hal.plug();
        now += l.tick();
        assertEquals(1, hal.active);
    }

    @Test void 경주_도중_HAL_이_실패하면_바로_다시_한다() {
        idle();
        hal.plug();
        hal.failOn = "active";
        hal.failTimes = 2;
        assertEquals(0, tick());
        assertEquals(0, tick());
        assertEquals(RaceLoop.JUDGE_FIRST_NS, tick());
        assertEquals(2, hal.active);
        String line = logs.get(logs.size() - 1);
        assertTrue(line.endsWith(" · HAL 실패로 다시 2번"), line);
        // 시각은 화면을 처음 본 때부터 잰다 (다시 한 시간까지)
        assertTrue(line.contains("setActiveConfig 끝 +1.00ms"), line);
    }

    @Test void 계속_실패하면_20ms_뒤에_그만두고_이_연결에서는_다시_하지_않는다() {
        idle();
        hal.plug();
        hal.failOn = "set";
        hal.failTimes = Integer.MAX_VALUE;
        long ns;
        int tries = 0;
        do { ns = tick(); tries++; } while (ns == 0);
        assertEquals(RaceLoop.PRESENT_NS, ns);
        assertTrue(tries > 10, "20ms 동안 되풀이");
        assertTrue(warns.get(0).startsWith("실패: 가짜 실패 (단계: setActiveConfig, 20ms 동안 다시 "), warns.get(0));
        assertTrue(warns.get(0).endsWith(" · 이김 0 · 짐 0 · 실패 1"), warns.get(0));
        assertEquals(0, hal.active);
        hal.calls.clear();
        tick();
        assertEquals(List.of("connected"), hal.calls);
        // 다음 연결에는 다시 건다
        hal.unplug();
        tick();
        hal.failTimes = 0;
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, tick());
        assertEquals(2, hal.active);
    }

    @Test void 걸었는데_되읽은_모드가_다르면_알리고_판정은_한다() {
        idle();
        hal.ignoreSet = true;
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, tick());
        assertTrue(warns.get(0).startsWith("setActiveConfig 뒤에 되읽은 모드가 0 (건 것은 2) — 판정은 그대로 한다 · 연결 감지"), warns.get(0));
        // SF 도 처음 모드로 읽었다: 짐. HAL 은 이미 처음 모드라 되돌릴 것이 없다
        sfSees = sf(0, 60);
        hal.calls.clear();
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertEquals(List.of("connected", "active"), hal.calls);
        assertTrue(warns.get(1).endsWith(" · HAL 의 모드는 이미 0 · 이김 0 · 짐 1 · 실패 0"), warns.get(1));
    }

    @Test void 되읽은_모드가_달라도_SF_가_건_모드로_읽었으면_이김() {
        idle();
        hal.ignoreSet = true;
        hal.plug();
        tick();
        sfSees = sf(2, 120);
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertTrue(logs.get(logs.size() - 1).startsWith("이김: "), logs.get(logs.size() - 1));
    }

    @Test void 졌는데_HAL_의_모드가_엉뚱하면_처음_모드로_되돌린다() {
        // 걸면 3번(1080p120)으로 가 버리는 HAL: 되읽기가 건 것과 다르다
        Hal odd = new Hal() {
            @Override public boolean connected() throws HalFailure { return hal.connected(); }
            @Override public int configCount() throws HalFailure { return hal.configCount(); }
            @Override public int activeConfig() throws HalFailure { return hal.activeConfig(); }
            @Override public HalMode mode(int i) throws HalFailure { return hal.mode(i); }
            @Override public void setActiveConfig(int i) throws HalFailure { hal.setActiveConfig(i == 2 ? 3 : i); }
        };
        RaceLoop l = new RaceLoop(odd, () -> sfSees, () -> now, this::hint, new RaceLoop.Report() {
            @Override public void log(boolean warn, String line) { (warn ? warns : logs).add(line); }
            @Override public void status(String line) { status.add(line); }
        }, Backoff.none(120), 120, POLL);
        assertEquals(POLL, l.tick());
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, l.tick());
        assertEquals(3, hal.active);
        sfSees = sf(0, 60);
        assertEquals(RaceLoop.PRESENT_NS, l.tick());
        assertEquals(0, hal.active);
        assertTrue(warns.get(1).contains(" · 모드 0 로 되돌림 · "), warns.get(1));
    }

    @Test void 되읽기만_실패하면_판정으로_간다() {
        // activeConfig 는 경주에서 두 번 부른다 (지금 모드, 되읽기): 걸고 난 뒤의 것만 실패하게
        hal.failOn = "active";
        Hal failsAfterSet = new Hal() {
            @Override public boolean connected() throws HalFailure { return hal.connected(); }
            @Override public int configCount() throws HalFailure { return hal.configCount(); }
            @Override public int activeConfig() throws HalFailure { return hal.activeConfig(); }
            @Override public HalMode mode(int i) throws HalFailure { return hal.mode(i); }
            @Override public void setActiveConfig(int i) throws HalFailure { hal.setActiveConfig(i); hal.failTimes = 1; }
        };
        RaceLoop l = new RaceLoop(failsAfterSet, () -> sfSees, () -> now, this::hint, new RaceLoop.Report() {
            @Override public void log(boolean warn, String line) { (warn ? warns : logs).add(line); }
            @Override public void status(String line) { status.add(line); }
        }, Backoff.none(120), 120, POLL);
        assertEquals(POLL, l.tick());
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, l.tick());
        assertTrue(logs.get(logs.size() - 1).endsWith(" · 되읽기 못 함"), logs.get(logs.size() - 1));
        assertTrue(warns.isEmpty());
        assertEquals(2, hal.active);
    }

    @Test void 판정_전에_화면이_사라지면_폴링으로_돌아간다() {
        idle();
        hal.plug();
        tick();
        hal.unplug();
        assertEquals(POLL, tick());
        assertTrue(warns.get(0).startsWith("판정 전에 화면이 사라짐 (연결 0.7초)"), warns.get(0));
        assertEquals(0, sfAsked);
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, tick());
    }

    @Test void HAL_서비스가_없으면_1초마다_다시_보고_한_번만_알린다() {
        hal.failOn = "connected";
        hal.failTimes = 3;
        assertEquals(RaceLoop.DOWN_NS, tick());
        assertEquals(RaceLoop.DOWN_NS, tick());
        assertEquals(RaceLoop.DOWN_NS, tick());
        assertEquals(List.of("HAL 을 부르지 못함: 가짜 실패 — 1초마다 다시 본다"), warns);
        assertEquals(POLL, tick());
        // 그 사이 꽂혀 있었으면 건드리지 않는 것도 그대로다 (첫 성공이 "처음"이다)
        assertEquals(List.of("기다림: 외부 화면 없음 (목표 120Hz, 폴링 1000us, 30초 뒤 느린 폴링 · otg_speed UNKNOWN · monitor_info 빈 값)"), logs);
    }

    @Test void 연결돼_있는_동안_HAL_이_실패해도_느려지지_않는다() {
        idle();
        plugAndWin();
        hal.failOn = "connected";
        hal.failTimes = 2;
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertEquals(RaceLoop.PRESENT_NS, tick());
        assertEquals(List.of("HAL 을 부르지 못함: 가짜 실패"), warns);
    }

    @Test void 이긴_뒤_모드가_바뀌어_있으면_한_번_알린다() {
        idle();
        plugAndWin();
        // 1초 뒤부터 1초마다 본다
        hal.calls.clear();
        for (int i = 0; i < 45; i++) tick();
        assertTrue(hal.calls.contains("active"));
        assertTrue(warns.isEmpty());
        hal.active = 0;   // 화면이 다시 만들어졌는데 놓쳤다
        for (int i = 0; i < 90; i++) tick();
        assertEquals(List.of("걸어 둔 모드 2 가 0 로 바뀌어 있음 (화면이 다시 만들어진 것을 놓쳤거나 누가 바꿨다)"), warns);
    }

    @Test void 폴링_간격_0_은_쉬지_않는다() {
        RaceLoop busy = new RaceLoop(hal, () -> sfSees, () -> now, this::hint, new RaceLoop.Report() {
            @Override public void log(boolean warn, String line) { }
            @Override public void status(String line) { }
        }, Backoff.none(120), 120, 0);
        assertEquals(0, busy.tick());
        assertEquals(0, busy.tick());
    }

    // ================= 빠른 폴링과 느린 폴링 (이른 신호) =================
    static final String DELL = "DEL,0x77f1,0x41374742";

    /** 화면 없이 빠른 폴링 창(30초)이 지나 느린 폴링이 될 때까지 */
    void untilSlow() {
        long end = now + RaceLoop.FAST_WINDOW_NS + RaceLoop.MS;
        while (now < end) tick();
        assertEquals(RaceLoop.SLOW_NS, tick());
        hal.calls.clear();
    }

    /** 지금부터 30초 가까이 빠른 폴링이고 그 뒤에는 느린 폴링인가 */
    void fastFor30sThenSlow() {
        long t0 = now;
        assertEquals(POLL, tick());
        while (now - t0 < RaceLoop.FAST_WINDOW_NS - 100 * RaceLoop.MS) assertEquals(POLL, tick());
        while (now - t0 < RaceLoop.FAST_WINDOW_NS + RaceLoop.MS) tick();
        assertEquals(RaceLoop.SLOW_NS, tick());
    }

    @Test void 화면_없이_30초가_지나면_신호만_50ms_마다_읽고_HAL_은_1초에_한_번() {
        for (int i = 0; i < 5; i++) assertEquals(POLL, tick());   // 뜬 직후는 빠르게
        untilSlow();
        assertEquals("느린 폴링: 30초 동안 화면이 없어 이른 신호만 50ms 마다 읽고 HAL 에는 1초마다 묻는다 (otg_speed UNKNOWN · monitor_info 빈 값)",
                logs.get(logs.size() - 1));
        hintAsked = 0;
        long t0 = now;
        while (now - t0 < 10_000 * RaceLoop.MS) assertEquals(RaceLoop.SLOW_NS, tick());
        assertEquals(10, hal.calls.size(), hal.calls.toString());
        assertEquals(200, hintAsked, 2);
        assertTrue(warns.isEmpty());
    }

    @Test void 다시_꽂으면_otg_가_움직일_때부터_빠른_폴링이라_경주에_제때_든다() {
        // 12-05 실기의 차례: otg HIGH → 553ms 뒤 UNKNOWN → 27ms 뒤 monitor_info → 252ms 뒤 화면
        untilSlow();
        otg = "HIGH";
        assertEquals(POLL, tick());
        assertEquals("빠른 폴링 (1000us): 이른 신호가 움직임 (otg_speed HIGH · monitor_info 빈 값)", logs.get(logs.size() - 1));
        long t0 = now;
        while (now - t0 < 553 * RaceLoop.MS) assertEquals(POLL, tick());
        otg = "UNKNOWN";
        while (now - t0 < 580 * RaceLoop.MS) assertEquals(POLL, tick());
        monitorInfo = DELL;
        while (now - t0 < 832 * RaceLoop.MS) assertEquals(POLL, tick());
        plugAndWin();
        String line = logs.get(logs.size() - 2);
        assertTrue(line.startsWith("연결 감지 (직전 폴링 1.20ms 전, 그동안 가장 긴 폴링 간격 1.10ms)"), line);
        assertTrue(warns.isEmpty());
    }

    @Test void monitor_info_만_움직여도_빠른_폴링() {
        untilSlow();
        monitorInfo = DELL;
        assertEquals(POLL, tick());
        assertEquals("빠른 폴링 (1000us): 이른 신호가 움직임 (otg_speed UNKNOWN · monitor_info 있음)", logs.get(logs.size() - 1));
        for (int i = 0; i < 200; i++) assertEquals(POLL, tick());
        plugAndWin();
        assertTrue(warns.isEmpty());
    }

    @Test void 키보드만_꽂혀_otg_가_HIGH_로_남으면_30초_뒤_다시_느리게() {
        untilSlow();
        otg = "HIGH";
        fastFor30sThenSlow();
        assertEquals("느린 폴링: 30초 동안 화면이 없어 이른 신호만 50ms 마다 읽고 HAL 에는 1초마다 묻는다 (otg_speed HIGH · monitor_info 빈 값)",
                logs.get(logs.size() - 1));
        // 그대로 남아 있는 동안은 느리게
        long t0 = now;
        while (now - t0 < 60_000 * RaceLoop.MS) assertEquals(RaceLoop.SLOW_NS, tick());
        // 값이 바뀔 때만 다시 빠르게: 키보드를 뽑는 것도 바뀐 것이다
        otg = "UNKNOWN";
        fastFor30sThenSlow();
        assertTrue(warns.isEmpty());
    }

    @Test void 상주가_뜰_때_otg_가_이미_HIGH_여도_30초_뒤에는_느리게() {
        otg = "HIGH";
        fastFor30sThenSlow();
    }

    @Test void 모니터가_붙었다고_하는_동안은_화면이_없어도_계속_빠르게() {
        // 모니터는 붙어 있는데 화면이 아직 없다 (전원이 꺼졌거나 켜지는 중): 켜지는 순간을 놓치지 않게
        monitorInfo = DELL;
        long end = now + 3 * RaceLoop.FAST_WINDOW_NS;
        while (now < end) assertEquals(POLL, tick());
        plugAndWin();
        // 모니터 값이 비면 그때부터 30초
        hal.unplug();
        monitorInfo = "";
        fastFor30sThenSlow();
        assertTrue(warns.isEmpty());
    }

    @Test void 뽑은_뒤_30초는_빠르게_그_뒤_느리게() {
        otg = "HIGH";
        monitorInfo = DELL;
        idle();
        plugAndWin();
        for (int i = 0; i < 2_000; i++) tick();   // 50초 꽂혀 있었다
        hal.unplug();
        otg = "UNKNOWN";
        monitorInfo = "";
        fastFor30sThenSlow();
    }

    @Test void 신호를_못_읽으면_한_번_알리고_늘_빠른_폴링() {
        otg = null;
        monitorInfo = null;
        long end = now + 2 * RaceLoop.FAST_WINDOW_NS;
        while (now < end) assertEquals(POLL, tick());
        assertEquals(List.of("이른 신호를 읽지 못함 — 늘 빠른 폴링(1000us)으로 간다"), warns);
        assertEquals(List.of("기다림: 외부 화면 없음 (목표 120Hz, 폴링 1000us)"), logs);
        assertEquals(1, hintAsked, "더 묻지 않는다");
        plugAndWin();
        assertEquals(1, warns.size());
    }

    @Test void 한_파일만_읽혀도_신호로_쓴다() {
        otg = null;
        untilSlow();
        assertEquals("느린 폴링: 30초 동안 화면이 없어 이른 신호만 50ms 마다 읽고 HAL 에는 1초마다 묻는다 (otg_speed 못 읽음 · monitor_info 빈 값)",
                logs.get(logs.size() - 1));
        monitorInfo = DELL;
        assertEquals(POLL, tick());
        assertTrue(warns.isEmpty());
    }

    @Test void 도중에_신호를_못_읽게_되면_늘_빠른_폴링() {
        untilSlow();
        otg = null;
        monitorInfo = null;
        assertEquals(POLL, tick());
        assertEquals(List.of("이른 신호를 읽지 못하게 됨 — 늘 빠른 폴링(1000us)으로 간다"), warns);
        long end = now + 2 * RaceLoop.FAST_WINDOW_NS;
        while (now < end) assertEquals(POLL, tick());
    }

    @Test void 신호가_가만있는데_화면이_붙으면_걸기는_하고_그_뒤로는_늘_빠른_폴링() {
        untilSlow();
        hal.plug();   // 신호는 끝내 움직이지 않는다
        long ns;
        do { ns = tick(); } while (ns == RaceLoop.SLOW_NS);   // 길어야 1초 뒤 HAL 에 물어 본다
        assertEquals(RaceLoop.JUDGE_FIRST_NS, ns);
        assertEquals(2, hal.active);
        assertEquals(List.of("이른 신호가 가만있는데 화면이 붙음 — 그 신호를 믿지 않고 이제부터 늘 빠른 폴링(1000us)으로 간다"), warns);
        // 건 것이 먼저, 알림은 그 뒤
        assertTrue(logs.get(logs.size() - 1).startsWith("연결 감지 (느린 폴링, 직전 폴링 "), logs.get(logs.size() - 1));
        sfSees = sf(2, 120);
        tick();
        hal.unplug();
        long end = now + 2 * RaceLoop.FAST_WINDOW_NS;
        tick();
        while (now < end) assertEquals(POLL, tick());
    }

    @Test void 신호가_막_움직인_것이면_그대로_믿는다() {
        untilSlow();
        // HAL 에 묻는 tick 을 찾고, 다음에 묻는 차례 바로 앞까지 간다 (1초에 한 번 = 20번째 tick)
        while (hal.calls.isEmpty()) tick();
        hal.calls.clear();
        for (int i = 0; i < 19; i++) tick();
        assertTrue(hal.calls.isEmpty());
        // 조금 일찍 깼다: 신호를 읽을 차례는 아직인데 HAL 에 묻는 차례는 됐다. 그 사이에 신호도 화면도 왔다
        now -= 50_000;
        int asked = hintAsked;
        monitorInfo = DELL;
        hal.plug();
        assertEquals(RaceLoop.JUDGE_FIRST_NS, loop.tick());
        assertEquals(asked + 1, hintAsked, "건 뒤에 한 번 다시 읽어 본다");
        assertTrue(logs.get(logs.size() - 1).startsWith("연결 감지 (느린 폴링, "), logs.get(logs.size() - 1));
        assertTrue(warns.isEmpty(), warns.toString());
        // 신호를 계속 쓴다: 뽑으면 30초 뒤 다시 느려진다
        now += RaceLoop.JUDGE_FIRST_NS;
        sfSees = sf(2, 120);
        tick();
        hal.unplug();
        monitorInfo = "";
        fastFor30sThenSlow();
    }
}
