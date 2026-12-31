package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.relay.FakeGuest;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmClient;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** 터미널이 가상 머신을 언제 켜고, 붙기 전에 친 것과 바꾼 크기가 어떻게 가는지 */
@Timeout(30)
class RelayPtyTest {
    private static final int STDIN = 0, STDOUT = 1, SIZE = 3, SIGNAL = 4, EXIT = 5;

    private FakeMachine machine;
    private RelayPty pty;

    @AfterEach void stop() throws IOException {
        if (pty != null) pty.destroy();
        machine.close();
    }

    private GuestLine machine(VmClient.State now) throws IOException {
        machine = new FakeMachine(now);
        return new GuestLine(machine);
    }

    private void open(GuestLine line) { pty = new RelayPty(line, new RelayCommand("bash"), 80, 24, 0, 0); }

    /** 셸을 띄우라는 말을 받고 됐다고 답한다. 답은 머리 줄 */
    private JSONObject accept(RelayLink g) throws IOException {
        JSONObject head = FakeGuest.line(g);
        FakeGuest.say(g, "ok", true, "pid", 7);
        return head;
    }

    private void waitText(String part) throws IOException {
        StringBuilder seen = new StringBuilder();
        while (seen.indexOf(part) < 0) {
            int c = pty.getInputStream().read();
            if (c < 0) throw new AssertionError("끝났다: " + seen);
            seen.append((char) c);
        }
    }

    /** 터미널이 찍는 것은 영어뿐이다 */
    private void waitSaid(int text) throws IOException {
        String s = Texts.inTerminal(() -> Texts.get(text));
        StringBuilder seen = new StringBuilder();
        byte[] want = s.getBytes(StandardCharsets.UTF_8);
        String latin = new String(want, StandardCharsets.ISO_8859_1);
        while (seen.indexOf(latin) < 0) {
            int c = pty.getInputStream().read();
            if (c < 0) throw new AssertionError("끝났다: " + seen);
            seen.append((char) c);
        }
    }

    private static void frame(RelayLink g, int kind, byte... body) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(5 + body.length).order(ByteOrder.LITTLE_ENDIAN);
        g.output().write(b.put((byte) kind).putInt(body.length).put(body).array());
    }

    private static byte[] take(RelayLink g, int kind) throws IOException {
        assertEquals(kind, g.input().read());
        int n = ByteBuffer.wrap(exactly(g, 4)).order(ByteOrder.LITTLE_ENDIAN).getInt();
        return exactly(g, n);
    }

    private static byte[] exactly(RelayLink g, int n) throws IOException {
        byte[] b = new byte[n];
        for (int at = 0; at < n; at++) b[at] = (byte) g.input().read();
        return b;
    }

    private void type(String s) throws IOException { pty.getOutputStream().write(s.getBytes(StandardCharsets.UTF_8)); }

    @Test void theMachineIsTurnedOnWhenTheTerminalIsFirstShown() throws Exception {
        open(machine(VmClient.State.OFF));
        waitSaid(R.string.terminal_off);
        Thread.sleep(300);
        assertEquals(0, machine.starts.get());   // 앱이 만들어 두기만 했다
        pty.resize(100, 30, 800, 600);
        RelayLink g = machine.guest.next();
        waitSaid(R.string.terminal_starting);
        type("ls\n");              // 켜지는 동안 친 것
        JSONObject head = accept(g);
        assertEquals("pty", head.getString("open"));
        assertEquals(100, head.getJSONArray("size").getInt(0));
        assertEquals("ls\n", new String(take(g, STDIN), StandardCharsets.UTF_8));
        frame(g, STDOUT, (byte) '$');
        waitText("$");
        assertEquals(1, machine.starts.get());
    }

    @Test void aMachineTurnedOffStaysOffUntilAKey() throws Exception {
        GuestLine line = machine(VmClient.State.UP);
        open(line);
        RelayLink g = machine.guest.next();
        accept(g);
        frame(g, STDOUT, (byte) '$');
        waitText("$");
        machine.turn(VmClient.State.OFF);
        g.close();
        assertEquals(-1, pty.getInputStream().read());
        assertEquals(-1, pty.waitFor());

        open(line);                // 앱이 끝난 셸을 다시 띄운다
        waitSaid(R.string.terminal_off);
        pty.resize(90, 20, 0, 0);  // 폰을 돌린 것으로는 켜지 않는다
        Thread.sleep(300);
        assertEquals(0, machine.starts.get());
        type("x");
        g = machine.guest.next();
        assertEquals(1, machine.starts.get());
        accept(g);
        frame(g, STDOUT, (byte) '#');
        waitText("#");
        type("y");
        assertArrayEquals(new byte[] {'y'}, take(g, STDIN));   // 켜라고 누른 키는 가지 않았다
    }

    @Test void aMachineTurnedOnElsewhereNeedsNoKey() throws Exception {
        GuestLine line = machine(VmClient.State.UP);
        line.up();
        machine.turn(VmClient.State.DIED);
        open(line);
        waitSaid(R.string.terminal_off);
        machine.turn(VmClient.State.UP);
        accept(machine.guest.next());
        assertEquals(0, machine.starts.get());
    }

    @Test void aFailureIsToldAndTriedAgain() throws Exception {
        GuestLine line = machine(VmClient.State.OFF);
        machine.broken = new ShownFailure("no room");
        open(line);
        waitSaid(R.string.terminal_off);
        type(" ");
        waitText("no room");
        machine.broken = null;
        type(" ");
        accept(machine.guest.next());
        assertEquals(2, machine.starts.get());
    }

    /** 디스크를 오래 살피는 부팅에서는 initrd 가 먼저 답한다. 거기에 붙지 않고, 우분투가 뜨면 키 없이 붙는다 */
    @Test void theInitrdIsNotUbuntu() throws Exception {
        GuestLine line = machine(VmClient.State.OFF);
        machine.slow = true;
        open(line);
        pty.resize(100, 30, 0, 0);
        waitSaid(R.string.terminal_checking);
        assertFalse(line.up());
        assertThrows(ShownFailure.class, () -> line.dial(7003));
        assertEquals(0, line.boots());
        machine.turn(VmClient.State.UP);
        accept(machine.guest.next());
        assertEquals(1, line.boots());
        assertEquals(1, machine.starts.get());
    }

    /** 다른 길로 켜져 살피는 중이면 꺼졌다고 하지 않는다 */
    @Test void aCheckStartedElsewhereIsJoined() throws Exception {
        GuestLine line = machine(VmClient.State.UP);
        line.up();
        machine.turn(VmClient.State.OFF);
        machine.slow = true;
        open(line);
        waitSaid(R.string.terminal_off);
        machine.turnInitrd();
        waitSaid(R.string.terminal_checking);
        machine.turn(VmClient.State.UP);
        accept(machine.guest.next());
    }

    /** 살피는 중인 것을 보고 켜라고 하는 사이에 다 살폈다 */
    @Test void aCheckThatEndsAsTheTerminalJoinsIsSeen() throws Exception {
        GuestLine line = machine(VmClient.State.UP);
        line.up();
        machine.turn(VmClient.State.OFF);
        machine.slow = true;
        machine.turningOn = () -> machine.turn(VmClient.State.UP);
        open(line);
        waitSaid(R.string.terminal_off);
        machine.turnInitrd();
        accept(machine.guest.next());
    }

    /** 우분투 안에서 껐다. 꺼지는 동안 붙지 못해 키를 기다리던 터미널이 가상 머신을 되살리지 않는다 */
    @Test void aMachineTurnedOffFromInsideIsNotRevived() throws Exception {
        open(machine(VmClient.State.UP));
        RelayLink g = machine.guest.next();
        FakeGuest.line(g);
        FakeGuest.say(g, "ok", false, "error", "failed", "message", "shutting down");
        waitText("press any key to try again");
        machine.turn(VmClient.State.OFF);
        Thread.sleep(300);
        assertEquals(0, machine.starts.get());
        type(" ");
        accept(machine.guest.next());
        assertEquals(1, machine.starts.get());
    }

    /** 살피다 꺼지면 오래 기다리지 않는다 */
    @Test void aMachineThatDiesWhileCheckingIsToldAtOnce() throws Exception {
        GuestLine line = machine(VmClient.State.OFF);
        machine.slow = true;
        open(line);
        pty.resize(100, 30, 0, 0);
        waitSaid(R.string.terminal_checking);
        machine.turn(VmClient.State.DIED);
        waitText("press any key to try again");
    }

    @Test void aRefusalSaysWhy() throws Exception {
        open(machine(VmClient.State.UP));
        RelayLink g = machine.guest.next();
        FakeGuest.line(g);
        FakeGuest.say(g, "ok", false, "error", "no-user", "message", "ubuntu");
        waitSaid(R.string.relay_no_user);
    }

    @Test void aTerminalClosedWhileWaitingEnds() throws Exception {
        GuestLine line = machine(VmClient.State.UP);
        line.up();
        machine.turn(VmClient.State.OFF);
        open(line);
        waitSaid(R.string.terminal_off);
        assertThrows(IllegalThreadStateException.class, pty::exitValue);
        pty.destroy();
        assertEquals(-1, pty.waitFor());
        assertEquals(-1, pty.getInputStream().read());
        assertThrows(IOException.class, () -> type("x"));
        machine.turn(VmClient.State.UP);
        Thread.sleep(200);
        assertEquals(0, machine.starts.get());
    }

    @Test void sizeAndSignalsArrive() throws Exception {
        open(machine(VmClient.State.UP));
        RelayLink g = machine.guest.next();
        FakeGuest.line(g);
        pty.resize(100, 30, 800, 600);   // 머리에 적은 뒤, 붙기 전에 바뀌었다
        FakeGuest.say(g, "ok", true, "pid", 7);
        assertArrayEquals(new byte[] {100, 0, 30, 0, 0x20, 3, 0x58, 2}, take(g, SIZE));
        frame(g, STDOUT, (byte) '$');
        waitText("$");
        pty.resize(90, 20, 0, 0);
        type("z");
        assertArrayEquals(new byte[] {90, 0, 20, 0, 0, 0, 0, 0}, take(g, SIZE));   // 크기가 먼저
        assertArrayEquals(new byte[] {'z'}, take(g, STDIN));
        pty.signal(2);
        assertArrayEquals(new byte[] {2}, take(g, SIGNAL));
        frame(g, EXIT, (byte) 137, (byte) 0, (byte) 0, (byte) 0, (byte) 9);
        assertEquals(-9, pty.waitFor());
        assertEquals(-1, pty.getInputStream().read());
        assertFalse(pty.isAlive());
    }

    @Test void closingTheTerminalCutsTheLink() throws Exception {
        open(machine(VmClient.State.UP));
        RelayLink g = machine.guest.next();
        accept(g);
        frame(g, STDOUT, (byte) '$');
        waitText("$");
        pty.destroy();
        assertEquals(-1, g.input().read());
        assertEquals(-1, pty.waitFor());
    }
}
