package io.github.gjaku1031.pocketop.vm;

import android.os.ParcelFileDescriptor;

import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.relay.TcpLink;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 가짜 AVF 와 그 안의 우분투. 제어 연결은 진짜 규약대로 답한다 */
final class FakeVm implements Hypervisor {
    /** 켜라고 한 모양들 */
    final List<VmSpec> started = new CopyOnWriteArrayList<>();
    /** 게스트가 받은 끄라는 말의 {@code force} */
    final List<Boolean> powerOffs = new CopyOnWriteArrayList<>();
    /** 게스트가 받은 시계 (폰의 ms) */
    final List<Long> clocks = new CopyOnWriteArrayList<>();
    /** 시계를 맞추라는 말에 이만큼은 답하지 않는다 */
    volatile int muteClocks;
    volatile int kills, releases;
    /** 네트워크를 달면 켜지지 않는다 */
    volatile boolean refuseNetwork;
    /** 켜지지 않는다 */
    volatile boolean refuse;
    /** 켜지지만 쓸 수 없고, 끊어도 멈춘 것을 보지 못한다 */
    volatile boolean halfStarted;
    /** 제어 포트에 걸면 뜻밖의 예외가 난다 */
    volatile boolean broken;
    /** 제어 포트가 듣기 시작했다 */
    volatile boolean booted = true;
    /** 끄라는 말을 듣고도 꺼지지 않는다 */
    volatile boolean deaf;
    /** 끊어도 멈췄다고 하지 않는다 */
    volatile boolean silentDeath;
    /** 켜지자마자 다시 시작한다: 시계를 맞추라는 말은 우분투가 답한 바로 뒤에 온다 */
    volatile boolean restless;
    /** 답하는 것이 initrd 가 아니라 디스크의 우분투다 */
    volatile boolean ubuntu;
    volatile Running now;

    @Override public Machine start(VmSpec spec, Events events) throws IOException {
        started.add(spec);
        if (refuse || refuseNetwork && spec.network()) throw new IOException("거절");
        now = new Running(events);
        if (halfStarted) throw new Left(now, new IOException("창을 받지 않음"));
        return now;
    }

    final class Running implements Machine {
        final Events events;
        private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        private final List<Socket> open = new CopyOnWriteArrayList<>();

        Running(Events events) throws IOException {
            this.events = events;
            Thread t = new Thread(this::serve, "fake-guest");
            t.setDaemon(true);
            t.start();
        }

        private void serve() {
            try {
                while (true) {
                    Socket s = server.accept();
                    open.add(s);
                    Thread t = new Thread(() -> control(s), "fake-control");
                    t.setDaemon(true);
                    t.start();
                }
            } catch (IOException e) {
                // 꺼졌다
            }
        }

        private void control(Socket s) {
            try {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                in.readLine();
                say(s, "{\"hello\":{\"proto\":1,\"relay\":\"t\",\"kernel\":\"t\",\"boot\":\"b\",\"ubuntu\":" + ubuntu + "}}");
                say(s, "{\"event\":\"boot\",\"step\":\"done\"}");
                for (String line; (line = in.readLine()) != null; ) {
                    JSONObject q = new JSONObject(line);
                    if ("time".equals(q.getString("do"))) {
                        if (restless) {
                            end(5);
                            return;
                        }
                        clocks.add(q.getLong("ms"));
                        if (clocks.size() > muteClocks) say(s, "{\"id\":" + q.getLong("id") + ",\"ok\":true,\"offset_ms\":-5000,\"set\":true}");
                    }
                    if (!"poweroff".equals(q.getString("do"))) continue;
                    powerOffs.add(q.optBoolean("force"));
                    say(s, "{\"id\":" + q.getLong("id") + ",\"ok\":true}");
                    if (!deaf) end(3);
                }
            } catch (Exception e) {
                // 끊겼다
            }
        }

        private void say(Socket s, String line) throws IOException {
            s.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
        }

        /** 우분투가 알린다 */
        void tell(String event) throws IOException { for (Socket s : open) say(s, event); }

        /** 제어 연결만 끊는다. 다시 걸면 받는다 */
        void drop() throws IOException {
            for (Socket s : open) s.close();
            open.clear();
        }

        /** 가상 머신이 멈춘다 */
        void end(int reason) {
            try {
                server.close();
                drop();
            } catch (IOException e) { throw new AssertionError(e); }
            events.stopped(reason);
        }

        void console(String text) {
            byte[] b = text.getBytes(StandardCharsets.UTF_8);
            events.console(b, b.length);
        }

        @Override public RelayLink dial(int port) throws IOException {
            if (broken) throw new IllegalStateException("뜻밖");
            if (!booted) throw new IOException("듣지 않음");
            return TcpLink.dialer(server.getInetAddress().getHostAddress(), server.getLocalPort()).dial(port);
        }

        @Override public ParcelFileDescriptor socket(int port) { return null; }

        @Override public ParcelFileDescriptor window() { return null; }

        @Override public void kill() {
            kills++;
            if (!silentDeath) end(1);
        }

        @Override public void release() { releases++; }
    }
}
