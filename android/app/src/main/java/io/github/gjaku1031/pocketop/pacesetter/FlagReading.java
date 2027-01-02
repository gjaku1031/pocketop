package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.shellworker.WorkerOutputs;

import java.util.EnumMap;
import java.util.Map;

/**
 * 디버깅 설정 셋({@link DebugFlag})을 어디까지 아는지의 규칙 (ADR-0076, UPSTREAM.md U-69).
 * <ul>
 * <li>1 은 늘 켜짐이다: 안드로이드는 가릴 때 0 만 준다.</li>
 * <li>0 은 안드로이드 16 이하에서는 꺼짐이다. 17 이상에서는 이번에 폰을 켠 뒤 그 값이 1 로 읽힌 적이 있으면(읽히는 값이다) 꺼짐이고, 없으면 모름이다.
 *     가리기는 안드로이드 안의 스위치라 판 번호만으로 "가려졌다" 고 하지 않는다. 스위치는 폰을 다시 켤 때 바뀔 수 있어 본 적은 부팅마다 다시 센다.</li>
 * <li>모르는 값은 일꾼 상주가 셸에서 읽은 것으로 채운다. 셸에는 가리지 않는다.</li>
 * <li>상주도 없으면 붙어 보는 것이 유일한 확인이다: 붙었으면 무선 디버깅은 켜져 있고, 못 붙었으면 여전히 모른다. 되풀이는 {@link ShellTries} 가 묶는다.</li>
 * <li>설정이 바뀌었다는 소식이 오거나 상주가 사라지면 들어서 안 것을 모두 버린다.</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험, 운영은 {@link DebugFlags}). 아무 스레드에서나 부른다. {@link #sure}·{@link #refresh} 만 막힌다.
 */
final class FlagReading {
    interface Phone {
        /** 앱이 읽은 값. 읽지 못하면 null */
        Integer raw(DebugFlag f);
        /** 이 안드로이드가 값을 가릴 수 있다 (17 이상) */
        boolean mayHide();
        /** 이번에 폰을 켠 뒤 앱이 1 로 읽은 적이 있다 */
        boolean seenOn(DebugFlag f);
        void markSeenOn(DebugFlag f);
        /** 일꾼 상주가 살아 있다고 본다 (싸다) */
        boolean residentAlive();
        /** 일꾼 상주에게 묻는다 ({@link WorkerOutputs#debugFlagsBlock} 의 글). 답하지 못하면 null. 막힌다 */
        String askResident();
        /** 단조 시계 (ms) */
        long nowMs();
    }

    /** 앱이 그 값을 읽을 수 있는가 ({@code pocketop status}) */
    enum Sight { /** 읽힌다 */ READABLE, /** 켜져 있는데 앱에는 0 으로 보인다 */ HIDDEN, /** 꺼져 있거나 상주가 없어 가릴 수 없다 */ UNTOLD }

    /** 상주에게 막 들은 것은 다시 묻지 않는다: 셸 일 여럿이 한꺼번에 묻는다 */
    static final long JUST_MS = 1_000;
    /** 화면이 읽을 때 들은 지 이만큼 지났으면 다시 묻는다. 값이 가려진 폰에서 바뀜 소식이 오는지 확인하지 못해서다 */
    static final long STALE_MS = 60_000;

    private final Phone phone;
    private final ShellTries tries = new ShellTries();
    /** 상주에게 듣거나 붙어 보아 안 것 */
    private final Map<DebugFlag, Known> told = new EnumMap<>(DebugFlag.class);
    /** 마지막으로 물은 때 (바뀜 소식 뒤로 묻지 않았으면 null) */
    private Long askedAt;
    /** 바뀜 소식마다 는다: 묻는 사이 바뀌었으면 그 답은 옛것이다 */
    private int changes;
    /** 상주에게는 한 번에 하나씩 묻는다 */
    private final Object asking = new Object();

    FlagReading(Phone phone) { this.phone = phone; }

    /** 지금 아는 것. 막히지 않는다 */
    synchronized Known known(DebugFlag f) {
        Known read = read(f);
        return read != Known.UNKNOWN ? read : told.getOrDefault(f, Known.UNKNOWN);
    }

    /** 앱이 읽은 값만으로 아는 것 */
    private Known read(DebugFlag f) {
        Integer raw = phone.raw(f);
        if (raw == null) return Known.UNKNOWN;
        if (raw == 1) {
            if (phone.mayHide() && !phone.seenOn(f)) phone.markSeenOn(f);
            return Known.ON;
        }
        return !phone.mayHide() || phone.seenOn(f) ? Known.OFF : Known.UNKNOWN;
    }

    /** 모르면 살아 있는 상주에게 물어본 뒤의 것. 막힌다 */
    Known sure(DebugFlag f) {
        if (known(f) == Known.UNKNOWN) refresh();
        return known(f);
    }

    /**
     * 살아 있는 상주에게 셋을 다시 묻는다. 막힌다. 답하지 못하면 들어서 안 것을 버린다: 지난 답을 지금 것으로 쓰지 않는다. 값이 다 읽히면 묻지 않는다.
     *
     * @return 아는 것이 바뀌었다
     */
    boolean refresh() {
        if (!phone.mayHide() || !phone.residentAlive()) return false;
        synchronized (asking) {
            int before;
            synchronized (this) {
                if (allRead() || askedAt != null && phone.nowMs() - askedAt < JUST_MS) return false;
                before = changes;
            }
            Map<DebugFlag, Known> answer = parse(phone.askResident());
            synchronized (this) {
                if (before != changes) return false;
                askedAt = phone.nowMs();
                boolean changed = !told.equals(answer);
                told.clear();
                told.putAll(answer);
                return changed;
            }
        }
    }

    private boolean allRead() {
        for (DebugFlag f : DebugFlag.values()) if (read(f) == Known.UNKNOWN) return false;
        return true;
    }

    /** 화면이 읽는 김에 다시 물어볼 때인가: 앱이 읽지 못하는 값이고, 상주가 살아 있고, 물은 지 {@value #STALE_MS}ms 가 넘었다 */
    synchronized boolean stale(DebugFlag f) {
        return phone.mayHide() && phone.residentAlive() && read(f) == Known.UNKNOWN && (askedAt == null || phone.nowMs() - askedAt >= STALE_MS);
    }

    /** 상주의 답을 읽는다. 모르는 줄은 넘기고, 없는 값({@code null})은 한 번도 켜지 않은 것이라 꺼짐이다 */
    static Map<DebugFlag, Known> parse(String out) {
        Map<DebugFlag, Known> m = new EnumMap<>(DebugFlag.class);
        if (out == null) return m;
        for (String line : out.split("\n")) for (DebugFlag f : DebugFlag.values()) {
            String head = WorkerOutputs.DEBUG_HEAD + f.setting + "=";
            if (!line.startsWith(head)) continue;
            String v = line.substring(head.length()).trim();
            if (v.equals("1")) m.put(f, Known.ON);
            else if (v.equals("0") || v.equals("null")) m.put(f, Known.OFF);
        }
        return m;
    }

    // ================= 셸에 붙기 =================
    /** 셸에 붙어 볼 만한가: 켜져 있거나, 모르는데 쉬는 동안이 아니다 */
    synchronized boolean mayReach() { return known(DebugFlag.WIRELESS) != Known.OFF && mayTry(); }

    /** 지금 찾아 나서도 되는가. 켜짐·꺼짐을 알면 묶지 않는다 (예전과 같다) */
    synchronized boolean mayTry() { return known(DebugFlag.WIRELESS) != Known.UNKNOWN || tries.open(phone.nowMs()); }

    /** 이 폰의 adbd 가 무선 디버깅 포트에서 답했다: 켜져 있다 */
    synchronized void reached() {
        told.put(DebugFlag.WIRELESS, Known.ON);
        tries.reset();
    }

    /** 찾았으나 없었다: 꺼졌거나 Wi-Fi 가 없거나 아직 열리지 않았다. 켜졌다고 들은 것도 버린다 */
    synchronized void missed() {
        told.remove(DebugFlag.WIRELESS);
        tries.failed(phone.nowMs());
    }

    /** Wi-Fi 가 붙었거나 모니터가 꽂혔다 ({@link ShellTries#nudge}) */
    void nudge() { tries.nudge(phone.nowMs()); }

    /** 셋 가운데 무엇이 바뀌었다는 소식이나, 곧 바뀔 일(앱이 켬·페어링)이다: 들은 것을 버리고 바로 붙어 볼 수 있게 한다 */
    synchronized void changed() {
        changes++;
        askedAt = null;
        told.clear();
        tries.reset();
    }

    /** 상주가 사라졌다: 둘 다 꺼져 adbd 가 내려갔을 수도 있다. 들은 것을 버린다 */
    synchronized void residentGone() {
        changes++;
        askedAt = null;
        told.clear();
    }

    /** 앱이 그 값을 읽을 수 있는지. 켜져 있어야 가려졌는지 안다 */
    synchronized Sight sight(DebugFlag f) {
        if (read(f) != Known.UNKNOWN) return Sight.READABLE;
        return told.get(f) == Known.ON ? Sight.HIDDEN : Sight.UNTOLD;
    }
}
