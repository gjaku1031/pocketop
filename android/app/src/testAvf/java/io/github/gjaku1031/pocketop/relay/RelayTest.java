package io.github.gjaku1031.pocketop.relay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 앱 쪽이 게스트의 답과 끊김을 제대로 다루는지, 가짜 게스트로. 진짜 relay 와 잇는 시험은 {@code vm/relay/interop} 에 있다. */
@Timeout(30)
class RelayTest {
    private final FakeGuest guest = new FakeGuest();
    private final Relay relay = new Relay(guest);

    RelayTest() throws IOException { }

    @AfterEach void stop() throws IOException { guest.close(); }

    private RelayProcess start(RelayCommand c, RelayLink[] end) throws Exception { return start(relay, c, end); }

    private RelayProcess start(Relay relay, RelayCommand c, RelayLink[] end) throws Exception {
        CompletableFuture<RelayProcess> p = CompletableFuture.supplyAsync(() -> {
            try { return relay.start(c); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        end[0] = guest.next();
        FakeGuest.line(end[0]);
        FakeGuest.say(end[0], "ok", true, "pid", 812);
        return p.get(5, TimeUnit.SECONDS);
    }

    @Test void aProgramRunsToItsEnd() throws Exception {
        RelayLink[] g = new RelayLink[1];
        RelayProcess p = start(new RelayCommand("x"), g);
        assertEquals(812, p.pid());
        assertTrue(p.isAlive());
        assertThrows(IllegalThreadStateException.class, p::exitValue);
        p.getOutputStream().write("hi".getBytes(StandardCharsets.UTF_8));
        p.getOutputStream().close();
        p.signal(2);
        Frames.Reader r = new Frames.Reader(g[0].input());
        assertEquals(Frames.STDIN, r.next());
        assertEquals(2, r.length);
        assertEquals(Frames.END, r.next());
        assertEquals(Frames.SIGNAL, r.next());
        assertEquals(2, r.body[0]);
        OutputStream out = g[0].output();
        out.write(Frames.frame(Frames.STDOUT, "out".getBytes(StandardCharsets.UTF_8)));
        out.write(Frames.frame(Frames.STDERR, "err".getBytes(StandardCharsets.UTF_8)));
        out.write(Frames.frame(42, (byte) 1));   // 모르는 틀은 넘긴다
        out.write(Frames.frame(Frames.EXIT, (byte) 3, (byte) 0, (byte) 0, (byte) 0, (byte) 0));
        assertEquals(3, p.waitFor());
        assertEquals(3, p.exitValue());
        assertEquals("out", new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        assertEquals("err", new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
        assertThrows(IOException.class, () -> p.getOutputStream().write(1));
        assertEquals(-1, g[0].input().read(), "앱이 연결을 닫아야 한다");
    }

    /** 끝 코드 없이 끊긴 것을 성공으로 읽으면 반쪽 tar 를 온전한 것으로 안다 */
    @Test void aLostConnectionIsNotASuccess() throws Exception {
        RelayLink[] g = new RelayLink[1];
        RelayProcess p = start(new RelayCommand("x"), g);
        g[0].output().write(Frames.frame(Frames.STDOUT, (byte) 'a'));
        g[0].close();
        assertEquals(RelayProcess.LOST, p.waitFor());
        assertEquals('a', p.getInputStream().read());
        assertThrows(IOException.class, () -> p.getInputStream().read());
    }

    @Test void inputWaitsForTheWindow() throws Exception {
        RelayLink[] g = new RelayLink[1];
        RelayProcess p = start(new RelayCommand("x"), g);
        CompletableFuture<Void> wrote = CompletableFuture.runAsync(() -> {
            try { p.getOutputStream().write(new byte[Frames.STDIN_WINDOW + 10]); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        Frames.Reader r = new Frames.Reader(g[0].input());
        int got = 0;
        while (got < Frames.STDIN_WINDOW) {
            assertEquals(Frames.STDIN, r.next());
            got += r.length;
        }
        assertEquals(Frames.STDIN_WINDOW, got);
        assertThrows(java.util.concurrent.TimeoutException.class, () -> wrote.get(300, TimeUnit.MILLISECONDS));
        p.resize(1, 2, 3, 4);   // 막힌 입력을 지나간다
        assertEquals(Frames.SIZE, r.next());
        g[0].output().write(Frames.frame(Frames.WINDOW, (byte) 0, (byte) 0, (byte) 1, (byte) 0));
        assertEquals(Frames.STDIN, r.next());
        assertEquals(10, r.length);
        wrote.get(5, TimeUnit.SECONDS);
    }

    /** 출력을 읽지 않은 채 끝내고 기다리는 코드가 멎지 않아야 한다 */
    @Test void destroyDoesNotWaitForUnreadOutput() throws Exception {
        RelayLink[] g = new RelayLink[1];
        RelayProcess p = start(new RelayCommand("yes"), g);
        Thread flood = new Thread(() -> {
            try {
                for (int i = 0; i < 100; i++) g[0].output().write(Frames.frame(Frames.STDOUT, new byte[60000]));
                g[0].output().write(Frames.frame(Frames.EXIT, (byte) 143, (byte) 0, (byte) 0, (byte) 0, (byte) 15));
            } catch (IOException ignored) { /* 시험이 끝났다 */ }
        });
        flood.start();
        assertFalse(p.waitFor(300, TimeUnit.MILLISECONDS));
        p.destroy();
        assertEquals(143, p.waitFor());
        assertEquals(15, p.endedBy());
    }

    /** 데스크탑을 끄면 메인 스레드가 소리 감시를 끝낸다. 거기서 던지면 꺼졌는데도 실패로 답하고, 이어서 앱이 죽는다 */
    @Test void theMainThreadCanEndAProgram() throws Exception {
        BentDialer bent = new BentDialer(guest);
        bent.mainThread = Thread.currentThread();
        RelayLink[] g = new RelayLink[1];
        RelayProcess p = start(new Relay(bent), new RelayCommand("x"), g);
        Frames.Reader r = new Frames.Reader(g[0].input());
        p.destroy();
        assertEquals(Frames.SIGNAL, r.next());
        assertEquals(15, r.body[0]);
        p.destroyForcibly();
        assertEquals(Frames.SIGNAL, r.next());
        assertEquals(9, r.body[0]);
        g[0].output().write(Frames.frame(Frames.EXIT, (byte) 137, (byte) 0, (byte) 0, (byte) 0, (byte) 9));
        assertEquals(137, p.waitFor());
        p.destroy();   // 이미 끝났으면 하는 일이 없다
    }

    @Test void aRefusalIsAnException() throws Exception {
        CompletableFuture<String> code = CompletableFuture.supplyAsync(() -> {
            try {
                relay.start(new RelayCommand("nope"));
                return "started";
            } catch (RelayException e) {
                return e.code;
            } catch (IOException e) {
                return e.toString();
            }
        });
        RelayLink g = guest.next();
        FakeGuest.line(g);
        FakeGuest.say(g, "ok", false, "error", "not-found", "message", "nope");
        assertEquals("not-found", code.get(5, TimeUnit.SECONDS));
        assertEquals(-1, g.input().read());
    }

    @Test void aShortFileIsAnError() throws Exception {
        CompletableFuture<RelayFiles.Download> d = CompletableFuture.supplyAsync(() -> {
            try { return relay.files().read("/x", null); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        RelayLink g = guest.next();
        FakeGuest.line(g);
        FakeGuest.say(g, "ok", true, "size", 5);
        g.output().write(new byte[] {1, 2});
        g.close();
        RelayFiles.Download in = d.get(5, TimeUnit.SECONDS);
        assertEquals(5, in.size());
        assertThrows(EOFException.class, in::readAllBytes);
    }

    @Test void controlSortsAnswersAndEvents() throws Exception {
        BlockingQueue<String> heard = new LinkedBlockingQueue<>();
        CompletableFuture<RelayControl> connected = CompletableFuture.supplyAsync(() -> {
            try {
                return RelayControl.connect(guest, "test", new RelayControl.Listener() {
                    @Override public void event(String name, JSONObject event) { heard.add(name + event.optInt("step")); }
                    @Override public void closed() { heard.add("closed"); }
                });
            } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        RelayLink g = guest.next();
        assertEquals(1, FakeGuest.line(g).getJSONObject("hello").getInt("proto"));
        FakeGuest.say(g, "hello", Lines.object("proto", 1, "boot", "b"));
        RelayControl c = connected.get(5, TimeUnit.SECONDS);
        assertTrue(c.sameProtocol());
        assertEquals("b", c.bootId());

        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> ask(c, "one"));
        JSONObject q1 = FakeGuest.line(g);
        CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> ask(c, "two"));
        JSONObject q2 = FakeGuest.line(g);
        FakeGuest.say(g, "event", "install", "step", 3);
        FakeGuest.say(g, "id", q2.getLong("id"), "ok", true, "n", 2);   // 거꾸로 답한다
        FakeGuest.say(g, "id", q1.getLong("id"), "ok", true, "n", 1);
        assertEquals(1, first.get(5, TimeUnit.SECONDS));
        assertEquals(2, second.get(5, TimeUnit.SECONDS));
        assertEquals("install3", heard.poll(5, TimeUnit.SECONDS));
        assertThrows(SocketTimeoutException.class, () -> c.ask("slow", null, 100));

        CompletableFuture<Integer> cut = CompletableFuture.supplyAsync(() -> ask(c, "last"));
        FakeGuest.line(g);   // slow
        FakeGuest.line(g);   // last
        g.close();
        assertEquals(-1, cut.get(5, TimeUnit.SECONDS));
        assertEquals("closed", heard.poll(5, TimeUnit.SECONDS));
        assertThrows(IOException.class, () -> c.ask("late", null, 1000));
    }

    private static int ask(RelayControl c, String what) {
        try { return c.ask(what, null, 10_000).optInt("n"); } catch (IOException e) { return -1; }
    }

    @Test void callsAreRefilled() throws Exception {
        BlockingQueue<String> got = new LinkedBlockingQueue<>();
        RelayCalls calls = new RelayCalls(guest, Map.of("command", (link, uid) -> {
            got.add("command " + uid);
            link.output().write('k');
        }), 2, 8, false);
        calls.start();
        calls.start();
        RelayLink a = guest.next();
        RelayLink b = guest.next();
        assertEquals("[\"command\"]", FakeGuest.line(a).getJSONArray("serve").toString());
        FakeGuest.line(b);
        FakeGuest.say(a, "name", "command", "uid", 1000, "pid", 5);
        assertEquals("command 1000", got.poll(5, TimeUnit.SECONDS));
        assertEquals('k', a.input().read());
        assertEquals(-1, a.input().read());
        RelayLink c = guest.next();   // 채웠다
        FakeGuest.line(c);
        b.close();                    // 게스트가 다시 떴다: 스스로 다시 건다
        RelayLink d = guest.next();
        FakeGuest.line(d);
        calls.stop();
        assertEquals(-1, c.input().read());
        assertEquals(-1, d.input().read());
    }

    /** 부름이 한도까지 차면 빈 연결을 걸지 않고, 하나가 끝나면 다시 건다 */
    @Test void callsHaveALimit() throws Exception {
        java.util.concurrent.Semaphore finish = new java.util.concurrent.Semaphore(0);
        BentDialer bent = new BentDialer(guest);
        RelayCalls calls = new RelayCalls(bent, Map.of("command", (link, uid) -> finish.acquireUninterruptibly()), 2, 3, false);
        calls.start();
        for (int i = 0; i < 3; i++) {
            RelayLink call = guest.next();
            FakeGuest.line(call);
            FakeGuest.say(call, "name", "command", "uid", 1000, "pid", i);
        }
        Thread.sleep(300);
        assertEquals(3, bent.open.get());
        finish.release();
        FakeGuest.line(guest.next());   // 하나가 끝난 만큼만
        Thread.sleep(300);
        assertEquals(3, bent.open.get());
        finish.release(2);
        FakeGuest.line(guest.next());   // 빈 것은 둘까지
        Thread.sleep(300);
        assertEquals(2, bent.open.get());
        calls.stop();
    }

    /** 가상 머신을 껐다 켜는 때처럼, 거는 데 오래 걸리는 사이에 멈췄다 다시 시작한다 */
    @Test void restartedCallsKeepTheirNumber() throws Exception {
        for (int slow : new int[] {300, 0}) {
            BentDialer bent = new BentDialer(guest);
            bent.slowMs = slow;
            RelayCalls calls = new RelayCalls(bent, Map.of("command", (link, uid) -> { }), 4, 8, false);
            calls.start();
            for (int i = 0; i < 5; i++) {
                Thread.sleep(50);
                calls.stop();
                calls.start();
            }
            Thread.sleep(2500);   // 쉬던 스레드도 깨어나 다시 거는 시간
            assertEquals(4, bent.open.get());
            calls.stop();
            Thread.sleep(500);
            assertEquals(0, bent.open.get());
        }
    }

    /** 받기만 하고 답하지 않는 게스트: 부른 쪽은 연결을 아직 받지 못해 스스로 닫을 수도 없다 */
    @Test void aSilentGuestIsGivenUp() {
        BentDialer bent = new BentDialer(guest);
        bent.hurryMs = 300;
        Relay r = new Relay(bent);
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertThrows(SocketTimeoutException.class, () -> RelayControl.connect(bent, "test", null));
            assertThrows(SocketTimeoutException.class, () -> r.start(new RelayCommand("x")));
            assertThrows(SocketTimeoutException.class, () -> r.files().write("/x", null, null, false));
        });
        assertEquals(0, bent.open.get());
    }

    /** 한도는 첫 답까지만이다: 조용한 프로그램과 사건 없는 제어 연결은 며칠이고 이어진다 */
    @Test void aQuietLinkIsKept() throws Exception {
        BentDialer bent = new BentDialer(guest);
        bent.hurryMs = 300;
        CompletableFuture<RelayLink> l = CompletableFuture.supplyAsync(() -> {
            try { return new Relay(bent).tcp(80); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        RelayLink g = guest.next();
        FakeGuest.line(g);
        FakeGuest.say(g, "ok", true);
        l.get(5, TimeUnit.SECONDS);
        assertEquals(0, bent.lastTimeout);
        BlockingQueue<String> heard = new LinkedBlockingQueue<>();
        CompletableFuture<RelayControl> c = CompletableFuture.supplyAsync(() -> {
            try {
                return RelayControl.connect(bent, "test", new RelayControl.Listener() {
                    @Override public void event(String name, JSONObject event) { }
                    @Override public void closed() { heard.add("closed"); }
                });
            } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        g = guest.next();
        FakeGuest.say(g, "hello", Lines.object("proto", 1));
        c.get(5, TimeUnit.SECONDS);
        assertEquals(null, heard.poll(1, TimeUnit.SECONDS));
    }

    /** 올리는 중에 게스트의 자리가 찼다: 쓰기가 끊김이 아니라 까닭으로 실패해야 한다 */
    @Test void aFailedUploadSaysWhy() throws Exception {
        for (boolean blind : new boolean[] {false, true}) {
            BentDialer bent = new BentDialer(guest);
            bent.blind = blind;
            CompletableFuture<RelayFiles.Upload> up = CompletableFuture.supplyAsync(() -> {
                try { return new Relay(bent).files().write("/x", null, null, false); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            });
            RelayLink g = guest.next();
            FakeGuest.line(g);
            FakeGuest.say(g, "ok", true);
            RelayFiles.Upload u = up.get(5, TimeUnit.SECONDS);
            u.write(new byte[100_000]);
            FakeGuest.say(g, "ok", false, "error", "no-space", "message", "disk full");
            if (blind) g.close();   // 읽지 않은 것이 남은 채 닫혀 앱의 쓰기가 실패한다
            RelayException e = assertThrows(RelayException.class, () -> {
                for (int i = 0; i < 20; i++) {
                    u.write(new byte[60_000]);
                    Thread.sleep(10);
                }
            });
            assertEquals("no-space", e.code);
            u.close();
        }
    }

    @Test void aFramedLinkEndsOneSide() throws Exception {
        CompletableFuture<RelayLink> l = CompletableFuture.supplyAsync(() -> {
            try { return relay.tcpFramed(80); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        RelayLink g = guest.next();
        assertTrue(FakeGuest.line(g).getBoolean("framed"));
        FakeGuest.say(g, "ok", true);
        RelayLink link = l.get(5, TimeUnit.SECONDS);
        link.output().write(new byte[] {1, 2, 3});
        link.output().close();
        Frames.Reader r = new Frames.Reader(g.input());
        assertEquals(Frames.STDIN, r.next());
        assertEquals(Frames.END, r.next());
        g.output().write(Frames.frame(Frames.STDOUT, (byte) 9, (byte) 8));
        g.output().write(Frames.frame(Frames.END));
        assertArrayEquals(new byte[] {9, 8}, assertTimeoutPreemptively(Duration.ofSeconds(5), () -> link.input().readAllBytes()));
        link.close();
    }
}
