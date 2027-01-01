package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.relay.FakeGuest;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.vm.VmClient;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 돌리기·받기·파일이 게스트에 무엇을 보내는지, 꺼진 가상 머신을 누가 켜는지. 진짜 relay 와 잇는 시험은 {@code vm/session/terminal/test.sh} */
@Timeout(30)
class RelayGuestTest {
    private static final GuestState WHOLE = new GuestState(true, null, 0, 0, null, true, false, false, null);

    private FakeMachine machine;
    private GuestState state = WHOLE;
    private RelayGuest ubuntu;

    @AfterEach void stop() throws IOException { if (machine != null) machine.close(); }

    private void machine(VmClient.State now) throws IOException {
        machine = new FakeMachine(now);
        ubuntu = new RelayGuest(new GuestLine(machine)) {
            @Override public GuestState state() { return state; }
        };
    }

    private interface Work<T> { T run() throws Exception; }

    private static <T> CompletableFuture<T> later(Work<T> w) {
        return CompletableFuture.supplyAsync(() -> {
            try { return w.run(); } catch (Exception e) { throw new java.util.concurrent.CompletionException(e); }
        });
    }

    /** 프로그램 하나를 받아 그 입력을 끝까지 읽고 code 로 끝낸다 */
    private static byte[] run(RelayLink g, int code) throws IOException {
        FakeGuest.say(g, "ok", true, "pid", 9);
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        for (int kind; (kind = g.input().read()) != 6; ) {   // 끝
            if (kind < 0) throw new IOException("끊김");
            int n = 0;
            for (int i = 0; i < 4; i++) n |= g.input().read() << 8 * i;
            for (; n > 0; n--) all.write(g.input().read());
        }
        for (int i = 0; i < 4; i++) g.input().read();
        g.output().write(new byte[] {5, 5, 0, 0, 0, (byte) code, 0, 0, 0, 0});
        return all.toByteArray();
    }

    @Test void onlyReadyTurnsTheMachineOn() throws Exception {
        machine(VmClient.State.OFF);
        assertTrue(assertThrows(ShownFailure.class, () -> ubuntu.start(new GuestCommand("/usr/bin/bash"))).getMessage().length() > 0);
        assertFalse(ubuntu.desktopUp());
        ubuntu.endMarked("X", "1");
        ubuntu.syncTimeZone();
        assertThrows(IOException.class, () -> ubuntu.read("/etc/passwd", 10, true));
        assertEquals(0, machine.starts.get());
        machine.broken = new ShownFailure("no room");
        assertFalse(ubuntu.ready());
        assertEquals("no room", assertThrows(IOException.class, () -> ubuntu.start(new GuestCommand("/usr/bin/bash"))).getMessage());
        machine.broken = null;
        assertTrue(ubuntu.ready());
        state = GuestState.NONE;
        assertFalse(ubuntu.ready());
        assertEquals(2, machine.starts.get());
    }

    @Test void closingTheDesktopWaitsForTheSessionAndSaysWhenItStays() throws Exception {
        machine(VmClient.State.UP);
        for (int code : new int[] {0, 1}) {
            CompletableFuture<Boolean> closed = later(() -> {
                ubuntu.closeDesktop();
                return true;
            });
            RelayLink g = machine.guest.next();
            JSONObject head = FakeGuest.line(g);
            assertEquals("[\"systemctl\",\"stop\",\"--quiet\",\"pocketop-desktop.service\"]", head.getJSONArray("argv").toString());
            assertEquals("root", head.getString("user"));
            FakeGuest.say(g, "ok", true, "pid", 9);
            Thread.sleep(100);
            assertFalse(closed.isDone());
            g.output().write(new byte[] {5, 5, 0, 0, 0, (byte) code, 0, 0, 0, 0});
            if (code == 0) assertTrue(closed.get(5, TimeUnit.SECONDS));
            else assertTrue(assertThrows(java.util.concurrent.ExecutionException.class, () -> closed.get(5, TimeUnit.SECONDS)).getCause() instanceof IOException);
        }
    }

    @Test void anUbuntuThatIsOffHasNoDesktopToClose() throws Exception {
        machine(VmClient.State.OFF);
        ubuntu.closeDesktop();
        assertEquals(0, machine.starts.get());
        machine.turn(VmClient.State.UP);
        CompletableFuture<Boolean> closed = later(() -> {
            ubuntu.closeDesktop();
            return true;
        });
        RelayLink g = machine.guest.next();
        FakeGuest.line(g);
        FakeGuest.say(g, "ok", true, "pid", 9);
        machine.turn(VmClient.State.STOPPING);
        g.close();
        assertTrue(closed.get(5, TimeUnit.SECONDS));
    }

    @Test void aProgramGetsWhatThisEditionGives() throws Exception {
        machine(VmClient.State.UP);
        CompletableFuture<Process> p = later(() -> ubuntu.start(new GuestCommand("/usr/bin/bash", "-c", "x y").env("LANG", "ko_KR.UTF-8").env("MARK", "1")
                .without(GuestLanguage.VARIABLE).noInput().mergeError()));
        RelayLink g = machine.guest.next();
        JSONObject head = FakeGuest.line(g);
        assertEquals("run", head.getString("open"));
        assertEquals("[\"\\/usr\\/bin\\/bash\",\"-c\",\"x y\"]".replace("\\/", "/"), head.getJSONArray("argv").toString().replace("\\/", "/"));
        assertTrue(head.getBoolean("merge"));
        JSONObject env = head.getJSONObject("env");
        assertEquals("ko_KR.UTF-8", env.getString("LANG"));
        assertEquals("1", env.getString("MARK"));
        assertEquals("/run/pocketop/bin/pocketop-open", env.getString("BROWSER"));
        assertFalse(env.has(GuestLanguage.VARIABLE));
        assertEquals(0, run(g, 3).length);
        assertEquals(3, p.get(5, TimeUnit.SECONDS).waitFor());
    }

    @Test void anotherNameGoesThroughAShell() {
        java.util.List<String> argv = RelayGuest.argv(new GuestCommand("/usr/bin/bash", "-i").named("-bash"));
        assertEquals(java.util.List.of("/usr/bin/bash", "-c", "exec -a \"$0\" \"$@\"", "-bash", "/usr/bin/bash", "-i"), argv);
    }

    @Test void aNewUbuntuIsANewGeneration() throws Exception {
        machine(VmClient.State.OFF);
        state = GuestState.NONE;
        assertEquals(0, ubuntu.generation());
        state = WHOLE;
        assertEquals(1, ubuntu.generation());
        assertEquals(1, ubuntu.generation());
    }

    /** 켤 때마다 비밀을 먼저 두고, 그 뒤에 문을 연다 */
    @Test void theSecretComesBeforeTheDoorAtEveryBoot() throws Exception {
        machine(VmClient.State.OFF);
        ubuntu.secret("pocketop.token", "abc\n".getBytes(StandardCharsets.UTF_8));
        ubuntu.listen("Test", "pocketop", s -> {
            s.out().write(s.in().read());
            s.endOutput();
        });
        Thread.sleep(300);
        assertEquals(0, machine.starts.get());
        for (int boot = 0; boot < 2; boot++) {
            machine.turn(VmClient.State.UP);
            RelayLink put = machine.guest.next();
            JSONObject head = FakeGuest.line(put);
            assertEquals("root", head.getString("user"));
            assertTrue(head.getJSONArray("argv").getString(4).endsWith("/pocketop.token"));
            assertArrayEquals("abc\n".getBytes(StandardCharsets.UTF_8), run(put, 0));
            RelayLink a = machine.guest.next(), b = machine.guest.next();
            for (RelayLink l : new RelayLink[] {a, b}) {
                JSONObject serve = FakeGuest.line(l);
                assertEquals("[\"pocketop\"]", serve.getJSONArray("serve").toString());
                assertTrue(serve.getBoolean("framed"));
            }
            FakeGuest.say(a, "name", "pocketop", "uid", 1000, "pid", 3);
            a.output().write(new byte[] {1, 1, 0, 0, 0, 'q'});
            byte[] back = new byte[11];
            for (int i = 0; i < back.length; i++) back[i] = (byte) a.input().read();
            assertEquals('q', back[5]);
            assertEquals(6, back[6]);   // 앱의 말이 끝났다는 틀
            FakeGuest.line(machine.guest.next());   // 채운 것
            machine.turn(VmClient.State.OFF);
            Thread.sleep(300);
        }
    }

    /** 카메라의 장은 네이티브가 소켓에 바로 쓴다: 바이트가 틀 없이 그대로 오간다 */
    @Test void theCameraIsNotFramed() throws Exception {
        machine(VmClient.State.UP);
        ubuntu.listen("Test", "camera", s -> {
            s.out().write(s.in().read());
            s.in().read();
        });
        RelayLink a = machine.guest.next(), b = machine.guest.next();
        for (RelayLink l : new RelayLink[] {a, b}) {
            JSONObject serve = FakeGuest.line(l);
            assertEquals("[\"camera\"]", serve.getJSONArray("serve").toString());
            assertFalse(serve.has("framed"));
        }
        FakeGuest.say(a, "name", "camera", "uid", 0, "pid", 3);
        a.output().write('q');
        assertEquals('q', a.input().read());
    }

    @Test void aMissingFileIsNull() throws Exception {
        machine(VmClient.State.UP);
        CompletableFuture<byte[]> got = later(() -> ubuntu.read("/home/ubuntu/none", 10, true));
        RelayLink g = machine.guest.next();
        assertEquals("get", FakeGuest.line(g).getString("do"));
        FakeGuest.say(g, "ok", false, "error", "not-found", "message", "x");
        assertNull(got.get(5, TimeUnit.SECONDS));
    }
}
