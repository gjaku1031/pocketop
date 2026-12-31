package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 이 폰의 무선 디버깅에 붙은 연결 하나. 셸 권한을 쓰는 일(기준 화면 {@link PacesetterFlow}, 한 번 셸 {@link PhoneCommand},
 * 오래 도는 셸 {@link PhoneShell})이 모두 이것을 나눠 쓴다.
 * <p>
 * <b>하나여야 하는 까닭</b>: 안드로이드는 무선으로 붙은 것을 키마다 하나로 센다 (AOSP 13·15·16 {@code AdbDebuggingManager} 의
 * {@code mWifiConnectedKeys}). 붙은 키가 없다가 생기면 "무선 디버깅 연결됨" 알림을 화면 위로 띄우고, 같은 키의 연결이 <b>하나라도</b> 끊기면
 * 다른 것이 붙어 있어도 그 키를 빼고 알림을 내린다. 그래서 오래 붙은 연결을 따로 두고 일마다 새로 붙으면 알림은 여전히 일마다 뜬다.
 * <p>
 * <b>언제 붙고 끊나</b>: 누가 쓸 때 붙는다 (스스로 붙지 않는다). 모니터가 꽂힌 동안({@link #keep})은 다 써도 끊지 않는다: 30분마다 도는
 * 메모리 정리가 알림을 다시 띄우지 않게. 그 밖에는 마지막으로 쓴 뒤 {@link #LINGER_MS} 두었다 끊어, 앱이 뜰 때 잇달아 도는 일이 한 번에 묶인다.
 * 붙지 못했거나 놓으라고 하면({@link #drop}) 바로 서버를 내린다.
 * <p>
 * 안드로이드 API 를 쓰지 않는다: adb 는 {@link Adb}, 포트 찾기는 {@link Ports}, 시계와 로그는 {@link Host} 뒤에 있다
 * (운영은 {@link PhoneLinkFeed}, 시험은 가짜). {@link #keep}·{@link #drop} 말고는 막히므로 뒷 스레드에서만 부른다.
 */
final class PhoneLink {
    /** CONNECT_MS 는 adb 안의 연결 기다림({@link AdbCommands#ADB_WAIT_FOR_CONNECTION_MS}, 10초)보다 짧아야 한다 (시험이 지킨다) */
    static final long CONNECT_MS = 6_000, READY_MS = 5_000;
    /** connect 가 키 거절로 보이면 이만큼 쉬고 한 번 더 본다 (무선 디버깅이 꺼지는 순간·adbd 재시작과 가른다) */
    static final long RECONNECT_PAUSE_MS = 1_000;
    /**
     * 악수가 끝나기 전에 끊긴 것({@link AdbCommands.Drop#IN_HANDSHAKE})은 adb 의 경합이라 (F-47) 조금 쉬고 여러 번 해 본다.
     * 바쁜 기계에서는 네 번에 세 번까지 났다 (12-12, 코어 4 arm64 서버)
     */
    static final int CONNECT_TRIES = 8;
    static final long DROPPED_PAUSE_MS = 300;
    /** 서버는 기록을 남긴 뒤에 클라이언트에 답하지만, 그 기록을 파이프에서 읽는 것은 다른 스레드라 조금 늦을 수 있다 */
    static final long LOG_SETTLE_MS = 50;
    /** 모니터가 없을 때 마지막으로 쓴 뒤 끊기까지. 앱이 뜰 때와 모니터를 뺄 때의 일들은 길어야 10초 남짓 떨어져 있다 */
    static final long LINGER_MS = 30_000;

    /** adb 한 번의 결과. timedOut 이면 프로세스를 죽였다 */
    record Run(int exit, String out, boolean timedOut) {
        static Run ok(String out) { return new Run(0, out, false); }
        /** adb 나 셸이 실패했다 (adb 의 "error: device offline" 등은 종료 1) */
        boolean failed() { return timedOut || exit != 0; }
    }

    /** adb 프로그램 (운영은 {@link LocalAdb}). 서버를 띄운 사이에만 run·spawn 을 부른다 */
    interface Adb {
        void startServer() throws IOException;
        /** 띄운 서버가 아직 살아 있다 */
        boolean serverUp();
        /** 다 쓴 뒤 내릴 서버가 있을 수 있다. 띄운 서버가 죽은 뒤에 부른 명령이 새 서버를 스스로 띄우는 adb 는 죽은 뒤에도 참이다 */
        default boolean mayLeaveServer() { return serverUp(); }
        Run run(List<String> args, long timeoutMs);
        /** 오래 도는 명령 하나: 출력은 부르는 쪽이 읽고, 끝낼 때 프로세스를 죽인다 */
        Process spawn(List<String> args) throws IOException;
        void stopServer();
        void pause(long ms);
        /** 지금 서버가 여기까지 낸 기록. 끊긴 까닭은 여기에만 있다 ({@link AdbCommands#drop}) */
        String serverLog();
    }

    /** 이 폰의 무선 디버깅(TLS) 포트. 재부팅·무선 디버깅을 껐다 켜기마다 바뀐다 */
    interface Ports {
        /** 마지막으로 붙은 포트 (없으면 0) */
        int last();
        /** 이 폰의 그 포트에서 무선 디버깅의 adbd 가 답하는가 */
        boolean answers(int port);
        /** 찾기 (느리다: 몇 초) */
        List<Integer> discover();
        void remember(int port);
    }

    interface Host {
        /** ms 뒤에 뒷 스레드에서 */
        void later(long ms, Runnable r);
        void log(@NotShown("로그") String line);
        /** 새로 붙어 봐도 되는가: 무선 디버깅이 켜졌는지 모르는 채 헛되이 붙어 본 뒤 쉬는 동안이면 false (ADR-0076) */
        default boolean mayTry() { return true; }
        /** 새로 붙어 본 결과. 쉬는 사이를 정한다 */
        default void tried(Reached r) { }
    }

    /**
     * 붙어 본 결과. port = 붙은 포트 (못 붙었으면 0), rejected = adbd 가 이 키를 모른다 (포트는 맞고 페어링이 풀렸다),
     * found = adbd 가 있다고 본 포트들 (닫힌 지난 포트는 넣지 않는다)
     */
    record Reached(int port, boolean rejected, List<Integer> found) {
        boolean ready() { return port > 0; }
        /** 이 폰의 adbd 를 찾기는 했다 */
        boolean sawPort() { return !found.isEmpty(); }
    }

    private final AdbCommands cmd;
    private final Adb adb;
    private final Ports ports;
    private final Host host;

    /** 아래 넷을 지킨다. 짧게만 쥔다: 메인 스레드도 부른다 */
    private final Object state = new Object();
    private int users;
    private boolean keep;
    /** 지금 붙어 있는 것은 더 쥐지 않는다 ({@link #drop}) */
    private boolean dropped;
    /** 닫기 예약의 번호. 그 뒤에 다시 썼으면 옛 예약은 아무것도 하지 않는다 */
    private int closing;

    /** 서버 띄우기·붙기·내리기는 하나씩. 몇 초씩 쥔다 (state 보다 먼저 쥔다) */
    private final Object gate = new Object();
    /** 붙어 있는 포트 (0 = 안 붙음). gate 를 쥐고 바꾼다 */
    private volatile int port;
    /** 붙어 보기를 시작한 횟수와 마지막 결과. gate 를 쥐고 바꾼다 */
    private volatile int attempts;
    private Reached last;

    PhoneLink(AdbCommands cmd, Adb adb, Ports ports, Host host) {
        this.cmd = cmd;
        this.adb = adb;
        this.ports = ports;
        this.host = host;
    }

    /** 쓰기 시작한다: 서버가 떠 있게 한다 (붙는 것은 {@link Use#connect}). 다 쓰면 닫는다 */
    Use use() throws IOException {
        synchronized (state) { users++; }
        try {
            synchronized (gate) { if (!adb.serverUp()) start(); }
        } catch (IOException | RuntimeException e) {
            release();
            throw e;
        }
        return new Use();
    }

    /** 모니터가 꽂힌 동안 true: 붙은 연결을 다 쓴 뒤에도 끊지 않는다. 아무 스레드 */
    void keep(boolean on) {
        synchronized (state) {
            if (keep == on) return;
            keep = on;
        }
        settle();
    }

    /**
     * 붙어 있는 것을 놓는다 (무선 디버깅이 꺼짐, 우분투를 갈아 끼움): 쓰는 일이 없으면 바로, 있으면 그 일이 끝나는 대로 서버를 내린다.
     * 그 뒤에 새로 붙은 것은 다시 {@link #keep} 을 따른다. 아무 스레드
     */
    void drop() {
        synchronized (state) { dropped = true; }
        settle();
    }

    /** 연결을 빌린 동안. 스레드 하나에서 쓴다 */
    final class Use implements AutoCloseable {
        private int at;
        private boolean closed;

        /** 붙는다. 이미 붙어 있으면 그것을 쓴다. 단계마다의 기록은 t 에 (로그용) */
        Reached connect(List<String> t) throws IOException {
            Reached r = PhoneLink.this.connect(t);
            at = r.port();
            return r;
        }

        /** 폰에서 셸 명령 하나를 끝까지. 붙은 뒤에만 */
        Run shell(String command, long timeoutMs) { return adb.run(cmd.shell(at, command), timeoutMs); }

        /** 폰에서 오래 도는 셸 명령. 붙은 뒤에만 */
        Process spawn(String command) throws IOException { return adb.spawn(cmd.shell(at, command)); }

        /** 페어링. 붙지 않아도 된다 */
        Run pair(int pairingPort, String code, long timeoutMs) { return adb.run(cmd.pair(pairingPort, code), timeoutMs); }

        void pause(long ms) { adb.pause(ms); }

        @Override public void close() {
            if (closed) return;
            closed = true;
            release();
        }
    }

    // ================= 쥐기 · 놓기 =================
    private void start() throws IOException {
        port = 0;
        adb.startServer();
        synchronized (state) { dropped = false; }
    }

    private void release() {
        synchronized (state) { users--; }
        settle();
    }

    /** 쓰는 일이 없으면 언제 닫을지 정한다 */
    private void settle() {
        int n;
        long wait;
        synchronized (state) {
            if (users > 0) return;
            n = ++closing;
            boolean alive = port > 0 && !dropped;
            if (keep && alive) return;
            wait = alive ? LINGER_MS : 0;
        }
        host.later(wait, () -> close(n));
    }

    private void close(int n) {
        synchronized (gate) {
            synchronized (state) { if (users > 0 || n != closing) return; }
            int was = port;
            port = 0;
            if (!adb.mayLeaveServer()) return;
            adb.stopServer();
            if (was > 0) host.log("무선 디버깅 연결을 닫음 (포트 " + was + ")");
        }
    }

    // ================= 붙기 =================
    private Reached connect(List<String> t) throws IOException {
        int asked = attempts;
        synchronized (gate) {
            if (port > 0 && adb.serverUp() && up(t)) {
                synchronized (state) { dropped = false; }
                return new Reached(port, false, List.of(port));
            }
            if (port > 0 || !adb.serverUp()) {
                // 끊긴 연결은 서버가 얼마 동안 제 손으로 다시 붙어 본다: 새로 붙는 것과 겹치지 않게 서버째 새로 띄운다
                if (port > 0) note(t, "붙어 있던 포트 " + port + " 이 끊김: 다시 붙는다");
                adb.stopServer();
                start();
            }
            // 기다리는 사이 다른 일이 새로 붙어 보고 실패했으면 그 결과를 같이 쓴다 (찾기가 몇 초라 줄줄이 되풀이하지 않게).
            // 내가 오기 전에 시작한 것은 쓰지 않는다: 그 사이 페어링했으면 옛 키로 받은 거절이다
            if (attempts > asked && !last.ready()) {
                note(t, "방금 다른 일이 붙어 보고 못 붙었다: 찾은 포트 " + last.found());
                return last;
            }
            // 줄 서 있던 일마다 여기서 묻는다: 앞의 일이 막 헛되이 찾았으면 뒤의 일은 찾아 나서지 않는다
            if (!host.mayTry()) {
                note(t, "무선 디버깅이 켜졌는지 모르고 얼마 전에 못 붙었다: 쉬는 중");
                return new Reached(0, false, List.of());
            }
            attempts++;
            last = reachAny(t);
            host.tried(last);
            port = last.port();
            if (port > 0) host.log("무선 디버깅에 붙음 (포트 " + port + ")");
            return last;
        }
    }

    /** 붙어 둔 연결이 아직 살아 있나 */
    private boolean up(List<String> t) {
        Run r = adb.run(cmd.state(port), READY_MS);
        if (!r.failed() && AdbCommands.deviceUp(r.out())) return true;
        note(t, "get-state " + port + " → " + (r.timedOut() ? "시간 초과" : AdbCommands.tail(r.out(), 1)));
        return false;
    }

    /** 포트 하나에 붙어 본 결과. CLOSED = adbd 가 없다 (다른 포트를 찾는다), REJECTED = 키를 모른다, DROPPED = adbd 는 있는데 거듭 끊겼다 */
    private enum Reach { READY, CLOSED, REJECTED, DROPPED }

    /**
     * 마지막 포트, 거기 adbd 가 없으면 찾은 포트들.
     * 지난 포트는 먼저 adbd 인지 묻는다: 그 사이 다른 프로그램이 그 포트를 쓰면 adb 로는 키 거절과 구별되지 않는다
     */
    private Reached reachAny(List<String> t) {
        Set<Integer> tried = new LinkedHashSet<>();
        boolean rejected = false;
        int known = ports.last();
        if (known > 0 && ports.answers(known)) {
            tried.add(known);
            Reach r = reach(t, known);
            if (r == Reach.READY) return ready(known);
            // 이 폰의 adbd 는 하나다: 찾아도 같은 포트다
            if (r != Reach.CLOSED) return new Reached(0, r == Reach.REJECTED, List.of(known));
        } else if (known > 0) {
            note(t, "지난 포트 " + known + " 에 adbd 가 없음");
        }
        List<Integer> found = ports.discover();
        note(t, "찾은 포트: " + found);
        for (int p : found) {
            if (!tried.add(p)) continue;
            Reach r = reach(t, p);
            if (r == Reach.READY) return ready(p);
            rejected |= r == Reach.REJECTED;
        }
        return new Reached(0, rejected, found);
    }

    private Reached ready(int p) {
        ports.remember(p);
        return new Reached(p, false, List.of(p));
    }

    private Reach reach(List<String> t, int p) {
        int rejected = 0;
        for (int i = 0; i < CONNECT_TRIES; i++) {
            int from = adb.serverLog().length();
            switch (connectOnce(t, p)) {
                case CONNECTED: return waitUp(t, p, from);
                case REFUSED: return Reach.CLOSED;
                case NOT_PAIRED: return Reach.REJECTED;
                case DROPPED: break;
            }
            if (dropSince(t, from) == AdbCommands.Drop.IN_HANDSHAKE) {
                adb.pause(DROPPED_PAUSE_MS);
                continue;
            }
            // 한 번으로는 키를 모른다고 정하지 않는다: 무선 디버깅이 꺼지는 순간·adbd 재시작도 같은 꼴이다
            if (++rejected == 2) return Reach.REJECTED;
            adb.pause(RECONNECT_PAUSE_MS);
        }
        return Reach.DROPPED;
    }

    /** TCP 는 붙었다. TLS 인증을 지나 기기가 올라와야 셸을 쓸 수 있다. 끝내 안 올라오면 이 키를 모르는 것이다 */
    private Reach waitUp(List<String> t, int p, int from) {
        Run w = adb.run(cmd.waitForDevice(p), READY_MS);
        if (!w.failed()) return Reach.READY;
        note(t, "wait-for-device " + p + " → " + (w.timedOut() ? "시간 초과" : AdbCommands.tail(w.out(), 1)));
        return dropSince(t, from) == AdbCommands.Drop.IN_HANDSHAKE ? Reach.DROPPED : Reach.REJECTED;
    }

    private AdbCommands.Drop dropSince(List<String> t, int from) {
        adb.pause(LOG_SETTLE_MS);
        String log = adb.serverLog();
        AdbCommands.Drop d = AdbCommands.drop(log.substring(Math.min(from, log.length())));
        note(t, "끊긴 때: " + d);
        return d;
    }

    private AdbCommands.Connect connectOnce(List<String> t, int p) {
        Run c = adb.run(cmd.connect(p), CONNECT_MS);
        note(t, "connect " + p + " → " + AdbCommands.tail(c.out(), 3));
        return AdbCommands.connect(c.out());
    }

    private static void note(List<String> t, @NotShown("단계마다의 기록: 로그로만") String line) { t.add(line); }
}
