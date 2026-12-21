package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.pacesetter.SfDump;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.List;

/**
 * 예열용 가짜 연결: 진짜 {@link RaceLoop} 를 가짜 HAL·가짜 SF·가짜 시계로 꽂고 → 걸고 → 이기고 → 뽑기까지 몇 바퀴 돌린다.
 * 첫 진짜 연결의 그 몇 ms 에 경주 코드(RaceLoop·{@link ModePick}·{@link HalMode})의 클래스 읽기·검증이 끼지 않게 하려는 것이다.
 * 아무것도 건드리지 않는다: HAL 을 부르지 않고, 로그·상태 줄도 버린다.
 * <p>
 * 진짜 HAL 로는 이것을 할 수 없다: 외부 화면은 아직 없고, 내장 화면은 이 폰(S24U)의 HAL 이 {@code getActiveConfig} 부터 거절한다 (12-05 실기).
 */
final class Rehearsal {
    private Rehearsal() { }

    private static final long MS = RaceLoop.MS;

    /** 2560x1440 모니터의 표를 흉내 낸 것: 60(선호. 목표가 60 이면 120) · 144 · 목표 · 1080p 목표 */
    private static final class Table implements Hal {
        final List<HalMode> modes;
        boolean connected;
        int active;

        Table(int hz) {
            modes = List.of(new HalMode(2560, 1440, hz == 60 ? 8_333_333 : 16_666_667, false), new HalMode(2560, 1440, 6_944_444, false),
                    new HalMode(2560, 1440, 1_000_000_000 / hz, false), new HalMode(1920, 1080, 1_000_000_000 / hz, false));
        }

        @Override public boolean connected() { return connected; }
        @Override public int configCount() { return modes.size(); }
        @Override public int activeConfig() { return active; }
        @Override public HalMode mode(int index) { return index >= 0 && index < modes.size() ? modes.get(index) : null; }
        @Override public void setActiveConfig(int index) { active = index; }
    }

    /** rounds 번 꽂았다 뽑는다. 이긴 횟수 (다 이겨야 맞다) */
    @NotShown("경주의 로그와 상태 줄")
    static int run(int hz, int rounds) {
        Table hal = new Table(hz);
        try {
            // 상주가 뜰 때 이미 꽂혀 있던 연결에서 번호를 봐 두는 길
            for (int i = 0; i < rounds; i++) RaceLoop.learn(hal, hz);
        } catch (HalFailure e) {
            return -1;   // 가짜 표는 실패하지 않는다
        }
        long[] now = { 0 };
        int[] wins = { 0 };
        RaceLoop loop = new RaceLoop(hal,
                () -> new SfDump.ActiveMode(hal.active, "2560x1440", hz),
                () -> now[0] += MS / 10,
                () -> new RaceLoop.Hint.Seen(hal.connected, hal.connected ? "꽂힘" : "없음", "", null),
                new RaceLoop.Report() {
                    @Override public void log(boolean warn, String line) { }
                    @Override public void status(String line) { if (line.startsWith("이김")) wins[0]++; }
                }, Backoff.none(hz), hz, MS);
        now[0] += loop.tick();   // 화면 없음
        for (int i = 0; i < rounds; i++) {
            hal.connected = true;
            hal.active = 0;   // 새로 만든 화면은 선호 모드
            // 이른 신호가 움직인 것을 고리가 보게 한 박자 지난 뒤부터: 연결 → 걸기 → 판정
            now[0] += RaceLoop.SLOW_NS;
            for (int t = 0; t < 4; t++) now[0] += loop.tick();
            now[0] += Backoff.HOLD_NS;   // 금방 뽑은 것이 아니게 (물러나지 않게)
            hal.connected = false;
            for (int t = 0; t < 3; t++) now[0] += loop.tick();
        }
        return wins[0];
    }
}
