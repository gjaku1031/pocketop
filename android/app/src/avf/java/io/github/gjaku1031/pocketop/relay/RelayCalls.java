package io.github.gjaku1031.pocketop.relay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 게스트가 앱을 부르는 것을 받는다. vsock 은 앱만 걸 수 있어, 빈 연결 몇 개를 미리 걸어 두고 게스트가 쓰면 채운다.
 * 게스트의 프로그램은 {@code /run/pocketop/<이름>.sock} 에 붙는다. 이름은 여기서 정하면 게스트에 생긴다. 프로세스마다 제 이름으로 따로 둘 수 있다.
 */
public final class RelayCalls {
    /** 부름 하나를 맡는 쪽 */
    public interface Handler {
        /**
         * 부름 하나를 처리한다. 부름마다의 스레드에서 불리고, 돌아오면 연결을 닫는다.
         *
         * @param link 게스트의 프로그램과 이어진 연결
         * @param uid  붙은 프로그램의 게스트 uid (relay 가 root 와 {@code ubuntu} 만 들인다)
         * @throws IOException 주고받다 끊겼다 (넘긴다)
         */
        void handle(RelayLink link, int uid) throws IOException;
    }

    /** 게스트가 꺼져 있거나 아직 뜨는 중일 때 다시 걸어 보는 틈 (ms) */
    private static final long RETRY_MS = 1000;

    private final RelayDialer dialer;
    private final Map<String, Handler> handlers;
    private final int spare;
    private final int most;
    private final boolean framed;
    private final Set<RelayLink> parked = new HashSet<>();
    private boolean running;
    /** 몇 번째 {@link #start} 인지. 멈춘 사이에 걸거나 쉬던 옛 스레드가 다시 시작한 것에 끼지 않게 가른다 */
    private int round;
    /** 이번 {@link #start} 의 스레드 가운데 빈 연결을 쥐었거나 걸고 있는 것 */
    private int idle;
    /** 지금 맡고 있는 부름. 앞의 {@link #start} 에서 온 것도 센다 */
    private int busy;

    /**
     * 받을 이름을 정한다. 거는 것은 {@link #start} 에서.
     *
     * @param dialer   게스트에 붙는 길
     * @param handlers 이름({@code [a-z][a-z0-9-]*}, 32글자까지)마다 맡는 쪽
     * @param spare    걸어 둘 빈 연결의 수. 이만큼은 동시에 와도 기다리지 않는다
     * @param most     동시에 맡을 부름의 한도 (spare 이상). 다 차면 하나가 끝날 때까지 빈 연결을 걸지 않는다: 그사이의 부름은 게스트에서
     *                 5초 기다리다 답 없이 끊긴다
     * @param framed   바이트를 틀에 쌀지. 그러면 {@code output().close()} 로 앱의 말만 끝내고 더 들을 수 있다. 소켓의 fd 를 네이티브에
     *                 넘기는 이름(카메라)은 false
     */
    public RelayCalls(RelayDialer dialer, Map<String, Handler> handlers, int spare, int most, boolean framed) {
        this.dialer = dialer;
        this.handlers = Map.copyOf(handlers);
        this.spare = spare;
        this.most = most;
        this.framed = framed;
    }

    /** 걸기 시작한다. 여러 번 불러도 한 번. 게스트가 꺼지면 다시 켜질 때까지 스스로 되풀이해 건다 */
    public synchronized void start() {
        if (running) return;
        running = true;
        round++;
        idle = 0;
        refill();
    }

    /** 빈 연결을 거둔다. 이미 온 부름은 끝까지 간다 */
    public synchronized void stop() {
        running = false;
        notifyAll();
        for (RelayLink l : parked) closeQuietly(l);
        parked.clear();
    }

    /** 빈 연결을 한도 안에서 채운다. 자물쇠를 쥔 채 부른다 */
    private void refill() {
        int mine = round;
        while (running && idle < spare && idle + busy < most) {
            idle++;
            Thread t = new Thread(() -> park(mine), "relay-call");
            t.setDaemon(true);
            t.start();
        }
    }

    /** 스레드 하나가 빈 연결 하나를 쥔다. 부름이 오면 제 자리를 새 스레드에 넘기고 부름을 맡는다 */
    private void park(int mine) {
        while (true) {
            RelayLink link = null;
            JSONObject call = null;
            try {
                link = dialer.dial(Relay.CALL);
                if (!keep(link, mine)) return;
                Lines.write(link.output(), Lines.object("serve", new JSONArray(handlers.keySet()), "framed", framed ? true : null));
                call = Lines.read(link.input());
            } catch (IOException ignored) {
                // 게스트가 없거나 다시 뜨는 중이다. 아래에서 쉬고 다시 건다
            }
            Handler handler = call == null ? null : handlers.get(call.optString("name"));
            synchronized (this) {
                parked.remove(link);
                if (handler != null) {
                    busy++;
                    if (round == mine) idle--;
                    refill();
                }
            }
            if (handler != null) {
                try {
                    handler.handle(framed ? new FramedLink(link) : link, call.optInt("uid"));
                } catch (IOException ignored) {
                    // 부른 프로그램이 먼저 갔다
                } finally {
                    closeQuietly(link);
                    synchronized (this) {
                        busy--;
                        refill();
                    }
                }
                return;
            }
            closeQuietly(link);
            if (!rest(mine)) return;
        }
    }

    private synchronized boolean current(int mine) { return running && round == mine; }

    private synchronized boolean keep(RelayLink link, int mine) {
        if (current(mine)) parked.add(link);
        else closeQuietly(link);
        return current(mine);
    }

    private synchronized boolean rest(int mine) {
        long end = System.nanoTime() + RETRY_MS * 1_000_000;
        try {
            for (long left; current(mine) && (left = (end - System.nanoTime()) / 1_000_000) > 0; ) wait(left);
        } catch (InterruptedException e) {
            return false;
        }
        return current(mine);
    }

    private static void closeQuietly(RelayLink link) {
        try {
            if (link != null) link.close();
        } catch (IOException ignored) {
            // 닫기 실패로 바뀌는 것이 없다
        }
    }
}
