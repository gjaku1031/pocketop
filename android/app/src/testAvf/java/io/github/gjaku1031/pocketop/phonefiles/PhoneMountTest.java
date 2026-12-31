package io.github.gjaku1031.pocketop.phonefiles;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayControl;
import io.github.gjaku1031.pocketop.relay.TcpLink;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/** 폰의 파일을 우분투에 붙이는 차례 */
class PhoneMountTest {
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private final ServerSocket relay = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
    /** hello 의 뒷부분 */
    private volatile String ubuntu = ",\"ubuntu\":true";
    /** 우분투가 붙이지 못한다고 답한다 */
    private volatile boolean refuses;
    private final PhoneMount mount = new PhoneMount(new PhoneMount.Binding() {
        @Override public void bind(PhoneMount to) { seen.add("bind"); }
        @Override public void unbind() { seen.add("unbind"); }
    });
    private final PhoneMount.Guest guest = port -> {
        seen.add("connect " + port);
        return null;
    };
    private RelayControl wire;

    PhoneMountTest() throws IOException { }

    @BeforeEach void setUp() throws IOException {
        wire = connect();
    }

    private RelayControl connect() throws IOException {
        Thread t = new Thread(this::answer);
        t.setDaemon(true);
        t.start();
        return RelayControl.connect(TcpLink.dialer(relay.getInetAddress().getHostAddress(), relay.getLocalPort()), "t", new RelayControl.Listener() {
            @Override public void event(String name, JSONObject e) { }
            @Override public void closed() { }
        });
    }

    @AfterEach void tearDown() throws IOException {
        wire.close();
        relay.close();
    }

    private void answer() {
        try (Socket s = relay.accept()) {
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            in.readLine();
            say(s, "{\"hello\":{\"proto\":1,\"relay\":\"t\",\"kernel\":\"t\",\"boot\":\"b\"" + ubuntu + "}}");
            for (String line; (line = in.readLine()) != null; ) {
                JSONObject q = new JSONObject(line);
                seen.add(q.getString("do") + " " + q.getString("options"));
                say(s, "{\"id\":" + q.getLong("id") + (refuses ? ",\"ok\":false,\"error\":\"failed\"}" : ",\"ok\":true}"));
            }
        } catch (Exception e) {
            // 끊겼다
        }
    }

    private static void say(Socket s, String line) throws IOException {
        s.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
    }

    private void server() { mount.server(fd -> seen.add("serve")); }

    private void await(BooleanSupplier done) throws InterruptedException {
        long by = System.nanoTime() + 5_000_000_000L;
        while (!done.getAsBoolean()) {
            if (System.nanoTime() > by) throw new AssertionError("오지 않음: " + seen);
            Thread.sleep(2);
        }
    }

    private int mounts() { return (int) seen.stream().filter(s -> s.startsWith("mount")).count(); }

    @Test void mountsWhenBothSidesAreThere() throws Exception {
        mount.on(guest, wire);
        assertEquals(List.of("bind"), seen);
        server();
        await(() -> mounts() == 1);
        assertEquals(List.of("bind", "connect " + Relay.PHONE_FILES, "serve", "mount " + PhoneMount.OPTIONS), seen);
        mount.off();
        assertEquals("unbind", seen.get(4));
    }

    @Test void mountsAgainWhenTheServerComesBack() throws Exception {
        mount.on(guest, wire);
        server();
        await(() -> mounts() == 1);
        mount.server(null);
        server();
        await(() -> mounts() == 2);
    }

    @Test void aRefusalIsTriedAgainOnTheNextConnection() throws Exception {
        refuses = true;
        mount.on(guest, wire);
        server();
        await(() -> mounts() == 1);
        refuses = false;
        mount.on(guest, wire);
        await(() -> mounts() == 2);
        assertEquals(1, seen.stream().filter("bind"::equals).count());
    }

    /** 까는 중의 initrd 는 제 파일을 모두 지우며 우분투로 넘어간다. 폰의 사진이 거기 붙어 있으면 안 된다 */
    @Test void nothingIsEverMountedUnlessTheGuestSaysItIsUbuntu() throws Exception {
        for (String other : new String[] {",\"ubuntu\":false", "", ",\"ubuntu\":\"true\"", ",\"ubuntu\":1", ",\"ubuntu\":null"}) {
            ubuntu = other;
            wire.close();
            wire = connect();
            mount.on(guest, wire);
            server();
            Thread.sleep(50);
            assertEquals(List.of(), seen, other);
        }
        ubuntu = ",\"ubuntu\":true";
        wire.close();
        wire = connect();
        mount.on(guest, wire);
        server();
        await(() -> mounts() == 1);
        // 우분투였다가 다시 initrd 가 답한다. 내는 쪽이 새로 떠도 붙이지 않는다
        ubuntu = "";
        wire.close();
        wire = connect();
        mount.on(guest, wire);
        server();
        Thread.sleep(50);
        assertEquals(1, mounts());
    }

    @Test void nothingAfterTheMachineIsOff() throws Exception {
        mount.on(guest, wire);
        mount.off();
        server();
        Thread.sleep(50);
        assertEquals(List.of("bind", "unbind"), seen);
        mount.off();
        assertEquals(2, seen.size());
    }
}
