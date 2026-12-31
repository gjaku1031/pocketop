package io.github.gjaku1031.pocketop.pacesetter;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * 폰의 {@code 127.0.0.1} 에서 우분투의 포트와 폰의 adbd 를 가른다. avf 판의 앱은 우분투의 포트를 폰의 같은 번호로 여는데(net 패키지), 우분투의 아무
 * 프로그램이나 그 번호에서 adbd 처럼 답할 수 있다. 속아서 붙으면 앱이 폰의 셸로 보내는 것이 우분투로 간다.
 * <ul>
 * <li>우리가 연 번호는 답이 맞아도 adbd 가 아니다. 닫은 뒤에도 한동안 그렇다: 닫기 직전에 들은 답을 뒤늦게 믿지 않게.</li>
 * <li>adbd 라고 믿은 번호는 이 프로세스가 사는 동안 우분투에 열지 않는다: 답을 들은 뒤와 붙기 사이에, 또 adb 가 스스로 다시 붙을 때 바뀌지 않게.</li>
 * </ul>
 * 지금 판은 우분투와 폰이 네트워크를 함께 써서 가를 수 없다. 거기서는 아무것도 적히지 않는다.
 */
public final class OwnPorts {
    /** 닫은 번호를 믿지 않는 동안 (ms). 답 하나를 기다리는 가장 긴 시간보다 훨씬 길다 */
    static final long AFTER_MS = 60_000;

    /** 앱에 하나인 것 */
    public static final OwnPorts INSTANCE = new OwnPorts(() -> System.nanoTime() / 1_000_000);

    private final LongSupplier clock;
    private final Set<Integer> open = new HashSet<>(), adbd = new HashSet<>();
    /** 닫은 때 */
    private final Map<Integer, Long> closed = new HashMap<>();

    /** @param clock 지금 (ms). 거꾸로 가지 않는다 */
    OwnPorts(LongSupplier clock) { this.clock = clock; }

    /**
     * 우분투의 것으로 이 번호를 열어도 되는지 묻고, 되면 적는다. 번호를 쥔 뒤, 연결을 받기 전에 부른다.
     *
     * @param port 폰의 포트
     * @return 폰의 adbd 라고 믿은 번호면 false. 놓아야 한다
     */
    public synchronized boolean open(int port) {
        if (adbd.contains(port)) return false;
        closed.remove(port);
        open.add(port);
        return true;
    }

    /**
     * {@link #open} 한 번호를 닫았다.
     *
     * @param port 폰의 포트
     */
    public synchronized void close(int port) {
        if (open.remove(port)) closed.put(port, clock.getAsLong());
    }

    /**
     * adbd 답게 답한 번호를 믿어도 되는지. 답을 다 들은 뒤에 부른다.
     *
     * @param port 폰의 포트
     * @return 우리가 열었거나 막 닫은 번호면 false
     */
    synchronized boolean adbd(int port) {
        long now = clock.getAsLong();
        closed.values().removeIf(at -> now - at > AFTER_MS);
        if (open.contains(port) || closed.containsKey(port)) return false;
        adbd.add(port);
        return true;
    }

    /** 적은 것을 모두 지운다. 시험이 커널이 고른 번호를 돌려 쓴다 */
    synchronized void forget() {
        open.clear();
        closed.clear();
        adbd.clear();
    }
}
