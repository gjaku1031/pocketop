package io.github.gjaku1031.pocketop.net;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.pacesetter.Scan;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCalls;
import io.github.gjaku1031.pocketop.relay.RelayControl;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.TcpLink;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/**
 * 시험대의 앱: 진짜 {@link PhonePorts} 를 진짜 relay 에 붙인다. 표준 입력의 한 줄이 명령 하나고 답도 한 줄이다.
 * <pre>open 22 8022 [password] · close · status · notices on|off · adbd (폰의 adbd 로 꼽은 포트들) · way app|direct|none 4|6|46|- · push app 4|6|46 (길만 다시 전한다) · reaches (앱이 나갈 수 있는 쪽) · gone (앱이 답하지 않음) · quit</pre>
 */
public final class Bench {
    private Bench() { }

    public static void main(String[] args) throws Exception {
        RelayDialer guest = TcpLink.dialer(args[0], Integer.parseInt(args[1]));
        boolean[] shows = {true};
        PhonePorts ports = new PhonePorts(guest, new PhonePorts.Phone() {
            @Override public boolean canShow() { return shows[0]; }
            @Override public void shown(List<PhonePorts.Outside> open) { System.err.println("shown " + open); }
            @Override public boolean lets(InetAddress mine) {
                try {
                    return Reach.lets(mine, List.of(), NetworkInterface.getByInetAddress(mine).getName());
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
            @Override public List<String> addresses() { return List.of(); }
            @Override public void keep(Map<Integer, PhonePorts.Allowed> chosen) { }
        }, Map.of(), 500);
        Thread t = new Thread(() -> follow(guest, ports));
        t.setDaemon(true);
        t.start();
        Relay relay = new Relay(guest);
        Outgoing outgoing = new Outgoing(new Outgoing.Phone() {
            /** 안드로이드의 해석기 대신: VPN 의 이름 서버에 TCP 로 묻는다 */
            @Override public byte[] resolve(byte[] query) throws IOException {
                try (Socket s = new Socket(args[2], 53)) {
                    DataOutputStream out = new DataOutputStream(s.getOutputStream());
                    out.writeShort(query.length);
                    out.write(query);
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    byte[] b = new byte[in.readUnsignedShort()];
                    in.readFully(b);
                    return b;
                }
            }

            @Override public boolean mine(InetAddress a) throws IOException { return NetworkInterface.getByInetAddress(a) != null; }
        });
        RelayCalls calls = new RelayCalls(guest, Map.of(Outgoing.NAME, outgoing), 16, 768, true);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        for (String line; (line = in.readLine()) != null && !line.equals("quit"); ) {
            String[] w = line.split(" ");
            try {
                switch (w[0]) {
                    case "open" -> {
                        ports.open(Integer.parseInt(w[1]), Integer.parseInt(w[2]), w.length > 3);
                        System.out.println("ok");
                    }
                    case "way" -> {
                        Way way = new Way(w[1], w[2].contains("4"), w[2].contains("6"));
                        outgoing.cut();   // 폰의 네트워크가 바뀌었다
                        relay.outgoing(way.via(), way.v4(), way.v6());
                        if (way.byApp()) calls.start();
                        System.out.println("ok");
                    }
                    case "push" -> {
                        relay.outgoing(w[1], w[2].contains("4"), w[2].contains("6"));
                        System.out.println("ok");
                    }
                    case "reaches" -> System.out.println((Outgoing.reaches(Outgoing.ANY_V4) ? "4" : "") + (Outgoing.reaches(Outgoing.ANY_V6) ? "6" : "") + "-");
                    case "gone" -> {
                        calls.stop();
                        System.out.println("ok");
                    }
                    case "notices" -> {
                        shows[0] = w[1].equals("on");
                        ports.showAgain();
                        System.out.println("ok");
                    }
                    case "adbd" -> System.out.println(Scan.now());
                    case "close" -> System.out.println(ports.shut(0));
                    default -> System.out.println(ports.inside() + " " + ports.outside());
                }
            } catch (ShownFailure e) {
                System.out.println(e.getMessage());
            }
        }
        System.exit(0);
    }

    /** {@code :vm} 이 하는 것: 제어를 잇고, 끊기면 다시 잇고, 포트를 지켜보게 한다 */
    private static void follow(RelayDialer guest, PhonePorts ports) {
        while (true) {
            CountDownLatch gone = new CountDownLatch(1);
            try (RelayControl c = RelayControl.connect(guest, "bench", new RelayControl.Listener() {
                @Override public void event(String name, JSONObject event) { if (name.equals("ports")) ports.heard(event.toString()); }
                @Override public void closed() { gone.countDown(); }
            })) {
                c.ask("ports", new JSONObject(Map.of("watch", true)), 5000);
                gone.await();
            } catch (IOException e) {
                System.err.println("control: " + e);
            } catch (InterruptedException e) {
                return;
            }
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}
