package io.github.gjaku1031.pocketop.mcp;

import java.io.IOException;

/**
 * 서버의 에이전트와 우분투의 Claude Code 를 MCP 에 잇는 게스트 프로그램 {@code pocketop-mcp-link} 를 띄우고 내린다 (#210, ADR-0066).
 * 개발자 옵션이 켜진 동안 {@code run} 을 띄워 두고 죽으면 늘려 가며 다시 띄운다. 끄면 내린 뒤 {@code off} 를 한 번 돌려
 * 우분투의 ~/.claude.json 과 서버에 넣은 것을 뺀다. 앱이 뜰 때 꺼져 있어도 한 번 돌린다: 앞 프로세스가 빼지 못한 것이 있을 수 있다.
 * 막는 것은 이 프로그램이 아니라 {@link McpSocket#servers} 다: 꺼져 있으면 앱이 서버의 첫 줄을 받지 않는다.
 * 상태는 이 클래스의 스레드 하나만 만진다. 폰의 것은 {@link Port} 뒤에 있어 안드로이드 없이 돈다 (단위 시험).
 */
public final class McpLink {
    /** 떠 있는 run 하나 */
    public interface Running {
        boolean alive();
        /** 내리고 끝날 때까지 잠깐 기다린다 */
        void stop();
    }

    public interface Port {
        /** 우분투를 쓸 수 있다 (깔려 있고 앱의 게스트 파일이 놓였다) */
        boolean ready();
        Running start() throws IOException;
        /** off 를 돌려 끝날 때까지 → 다 뺐나 */
        boolean off();
        long now();
    }

    /** 다시 띄우기까지의 간격: 처음 값에서 두 배씩, 상한까지. 이만큼 돌았으면 처음부터 */
    static final long FIRST_MS = 1_000, MAX_MS = 60_000, STEADY_MS = 60_000;
    /** 떠 있는지 보는 간격, 우분투를 아직 못 쓸 때 다시 보는 간격, 다 빼지 못한 off 를 다시 돌리는 간격 */
    static final long LOOK_MS = 5_000, NOT_READY_MS = 30_000, OFF_AGAIN_MS = 300_000;

    private final Port port;
    private boolean want, changed;
    // 아래는 step 만 (이 클래스의 스레드)
    private Running run;
    private long since, delay = FIRST_MS, next;
    /** 꺼진 뒤 off 를 마쳤나. 처음은 false: 앱이 뜰 때 꺼져 있으면 한 번 돌린다 */
    private boolean cleaned;
    private boolean lastWant;

    public McpLink(Port port) { this.port = port; }

    /** 스레드를 띄운다. 한 번만 */
    public void start(String name) {
        Thread t = new Thread(this::loop, name);
        t.setDaemon(true);
        t.start();
    }

    /** 개발자 옵션 (아무 스레드에서) */
    public synchronized void set(boolean on) {
        want = on;
        changed = true;
        notifyAll();
    }

    private void loop() {
        while (true) {
            long wait = step();
            synchronized (this) {
                try {
                    if (!changed) wait(Math.max(1, wait));
                } catch (InterruptedException e) {
                    return;
                }
                changed = false;
            }
        }
    }

    /** 한 번 맞춘다 → 다음까지 기다릴 ms */
    long step() {
        boolean on;
        synchronized (this) { on = want; }
        if (on != lastWant) {
            lastWant = on;
            if (on) { delay = FIRST_MS; next = 0; } else cleaned = false;
        }
        if (!on) {
            if (run != null) { run.stop(); run = null; }
            if (cleaned) return OFF_AGAIN_MS;   // 할 일이 없다: set 이 깨운다
            if (!port.ready()) return NOT_READY_MS;
            cleaned = port.off();
            return OFF_AGAIN_MS;
        }
        if (!port.ready()) return NOT_READY_MS;
        long now = port.now();
        if (run != null) {
            if (run.alive()) return LOOK_MS;
            // 죽었다: 오래 돌았으면 바로, 잇달아 죽으면 늘려 가며
            if (now - since >= STEADY_MS) delay = FIRST_MS;
            run = null;
            next = now + delay;
            delay = Math.min(delay * 2, MAX_MS);
        }
        if (now < next) return next - now;
        try {
            run = port.start();
            since = now;
        } catch (IOException e) {
            next = now + delay;
            delay = Math.min(delay * 2, MAX_MS);
            return next - now;
        }
        return LOOK_MS;
    }
}
