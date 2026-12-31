import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCalls;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayControl;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayException;
import io.github.gjaku1031.pocketop.relay.RelayFiles;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.relay.RelayProcess;
import io.github.gjaku1031.pocketop.relay.TcpLink;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 앱의 진짜 자바 코드를 진짜 relay(-tags bench)에 붙여 본다. test.sh 가 부른다.
 * 인자: 주소, 7000 을 대신하는 포트, relay 의 --run-dir, relay 의 실행 파일
 */
public final class Interop {
    private static int failed;

    private static void check(String what, Object got, Object want) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": " + got + " ≠ " + want));
    }

    private static String text(InputStream in) throws Exception { return new String(in.readAllBytes(), StandardCharsets.UTF_8); }

    public static void main(String[] a) throws Exception {
        RelayDialer dialer = TcpLink.dialer(a[0], Integer.parseInt(a[1]));
        Relay relay = new Relay(dialer);
        String dir = a[2];

        RelayProcess p = relay.start(new RelayCommand("sh", "-c", "cat; echo e >&2; exit 4"));
        p.getOutputStream().write("한글".getBytes(StandardCharsets.UTF_8));
        p.getOutputStream().close();
        check("stdout", text(p.getInputStream()), "한글");
        check("stderr", text(p.getErrorStream()), "e\n");
        check("exit", p.waitFor(), 4);
        p = relay.start(new RelayCommand("sh", "-c", "echo a; echo b >&2").mergeErrors());
        check("merged", text(p.getInputStream()), "a\nb\n");
        try {
            relay.start(new RelayCommand("no-such-program"));
            check("missing program", "started", "refused");
        } catch (RelayException e) {
            check("missing program", e.code, "not-found");
        }

        p = relay.start(new RelayCommand("sh", "-c", "stty size; trap 'stty size; exit 6' WINCH; echo ready; while :; do sleep 0.05; done")
                .terminal(120, 40, 1920, 1080));
        StringBuilder seen = new StringBuilder();
        while (seen.indexOf("ready") < 0) seen.append((char) p.getInputStream().read());
        p.resize(200, 50, 0, 0);
        check("resized exit", p.waitFor(), 6);
        check("sizes", (seen + text(p.getInputStream())).replace("\r", ""), "40 120\nready\n50 200\n");
        p = relay.start(new RelayCommand("sleep", "60"));
        p.destroy();
        check("destroy", p.waitFor() + "/" + p.endedBy(), "143/15");
        p = relay.start(new RelayCommand("yes"));
        p.destroyForcibly();   // 출력을 한 바이트도 읽지 않았다
        check("destroyForcibly", p.waitFor(), 137);

        byte[] big = new byte[8 << 20];
        new Random(1).nextBytes(big);
        RelayProcess cat = relay.start(new RelayCommand("cat"));
        Thread feed = new Thread(() -> {
            try (var in = cat.getOutputStream()) { in.write(big); } catch (Exception e) { e.printStackTrace(); }
        });
        feed.start();
        check("8 MB through cat", Arrays.equals(cat.getInputStream().readAllBytes(), big), true);

        RelayFiles files = relay.files();
        try (RelayFiles.Upload up = files.write(dir + "/a/b.bin", null, "0600", true)) {
            up.write(big);
            up.commit();
        }
        try (RelayFiles.Upload up = files.write(dir + "/a/b.bin", null, null, false)) {
            up.write(1);   // commit 하지 않는다
        }
        RelayFiles.Entry e = files.stat(dir + "/a/b.bin", null);
        check("stat", e.type() + e.size() + e.mode(), "file" + big.length + "0600");
        try (RelayFiles.Download d = files.read(dir + "/a/b.bin", null, 1000, 5000)) {
            check("part of a file", Arrays.equals(d.readAllBytes(), Arrays.copyOfRange(big, 1000, 6000)), true);
        }
        check("list", files.list(dir + "/a", null).entries().stream().map(RelayFiles.Entry::name).toList(), List.of("b.bin"));

        try (ServerSocket s = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread server = new Thread(() -> {
                try (Socket c = s.accept()) {   // 끝까지 받은 뒤에야 답한다: 한쪽만 끝내기가 닿아야 한다
                    byte[] all = c.getInputStream().readAllBytes();
                    c.getOutputStream().write(("got " + all.length).getBytes(StandardCharsets.UTF_8));
                } catch (Exception x) { x.printStackTrace(); }
            });
            server.start();
            RelayLink l = relay.tcpFramed(s.getLocalPort());
            l.output().write(big, 0, 1 << 20);
            l.output().close();
            check("half close over tcp", text(l.input()), "got " + (1 << 20));
            l.close();
        }

        BlockingQueue<String> events = new LinkedBlockingQueue<>();
        RelayControl control = RelayControl.connect(dialer, "interop", new RelayControl.Listener() {
            @Override public void event(String name, JSONObject o) { events.add(name + ":" + o.optString("phase")); }
            @Override public void closed() { events.add("closed"); }
        });
        check("protocol", control.sameProtocol(), true);
        check("status", control.ask("status", null, 5000).optLong("mem_total_kb") > 0, true);
        check("event command", new ProcessBuilder(a[3], "--run-dir", dir, "event", "boot", "phase=ready").inheritIO().start().waitFor(), 0);
        check("event", events.poll(5, TimeUnit.SECONDS), "boot:ready");

        RelayCalls calls = new RelayCalls(dialer, Map.of("command", (link, uid) -> {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            for (int b; (b = link.input().read()) != '\n' && b >= 0; ) line.write(b);
            link.output().write(("you said " + line).getBytes(StandardCharsets.UTF_8));
            link.output().close();
            link.input().readAllBytes();   // 앱의 말은 끝났어도 게스트가 닫을 때까지 듣는다
        }), 4, 32, true);
        calls.start();
        for (int i = 0; i < 100 && control.ask("status", null, 5000).optJSONObject("calls").optInt("command") < 4; i++) Thread.sleep(20);
        List<Thread> callers = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            String word = "w" + i;
            Thread t = new Thread(() -> {
                try (var c = java.nio.channels.SocketChannel.open(java.net.StandardProtocolFamily.UNIX)) {
                    c.connect(java.net.UnixDomainSocketAddress.of(dir + "/command.sock"));
                    c.write(java.nio.ByteBuffer.wrap((word + "\n").getBytes(StandardCharsets.UTF_8)));
                    check("call " + word, text(java.nio.channels.Channels.newInputStream(c)), "you said " + word);
                } catch (Exception x) { check("call " + word, x.toString(), "answered"); }
            });
            t.start();
            callers.add(t);
        }
        for (Thread t : callers) t.join();
        calls.stop();
        control.close();
        check("closed", events.poll(5, TimeUnit.SECONDS), "closed");
        System.out.println(failed == 0 ? "INTEROP PASS" : "INTEROP FAIL " + failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
