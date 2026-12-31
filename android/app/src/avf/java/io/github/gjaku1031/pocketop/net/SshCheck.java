package io.github.gjaku1031.pocketop.net;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayException;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.relay.RelayProcess;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** 바깥에 열어도 되는 포트인지 우분투의 서버에 물어본다. 로그인은 우분투의 {@code pocketop-ssh-look} (vm/session/net) 이 본다 */
final class SshCheck {
    /** 서버가 로그인을 받는 꼴 */
    enum Login {
        /** 키로만 */
        KEY,
        /** 비밀번호로도 */
        PASSWORD,
        /** 묻지 않고 들인다 */
        NONE,
        /** SSH 가 아니다 */
        NOT_SSH,
        /** 우분투의 방화벽이 없다 */
        NO_FIREWALL,
        /** 알아내지 못했다 */
        UNKNOWN
    }

    /**
     * 본 것.
     *
     * @param login 로그인의 꼴
     * @param host  본 서버의 주소. 다른 주소의 같은 포트에는 다른 서버가 있을 수 있다
     */
    record Look(Login login, String host) { }

    /**
     * SSH 로 인사한 연결.
     *
     * @param link 이은 연결. 인사의 처음 몇 글자는 읽었다
     * @param read 읽은 글자들. 고치지 않는다
     * @param host 우분투 안의 주소
     */
    record Greeted(RelayLink link, byte[] read, String host) { }

    /** SSH 서버는 붙자마자 이렇게 시작하는 줄을 보낸다 (RFC 4253 4.2) */
    private static final byte[] GREETING = "SSH-".getBytes(StandardCharsets.US_ASCII);
    private static final int GREETING_MS = 10_000, GREET_TRIES = 3;
    private static final int LOOK_S = 60;
    /** 답은 한 낱말이다 (바이트) */
    private static final int MAX_SAID = 64;

    private SshCheck() { }

    /**
     * 우분투의 서버에 붙어 인사를 읽는다. sshd 는 로그인하지 않은 연결이 많으면 새 연결을 아무 말 없이 끊기도 하므로(MaxStartups) 몇 번 해 본다.
     *
     * @param relay 우분투에 닿는 길
     * @param port  우분투의 포트
     * @param from  서버에 보일 주소 ({@link Relay#tcpFramed(int, String, String)})
     * @return SSH 가 아니거나 붙여 두고 말이 없으면 null
     * @throws IOException 우분투에 닿지 못했거나, 듣는 것이 없거나, 거듭 말없이 끊음
     */
    static Greeted greet(Relay relay, int port, String from) throws IOException {
        for (int left = GREET_TRIES; ; ) {
            String host = "127.0.0.1";
            RelayLink l;
            try {
                l = relay.tcpFramed(port, host, from);
            } catch (RelayException e) {
                host = "::1";
                l = relay.tcpFramed(port, host, null);
            }
            try {
                if (!greets(l)) {
                    l.close();
                    return null;
                }
                return new Greeted(l, GREETING, host);
            } catch (IOException e) {
                l.close();
                if (--left == 0) throw e;
            }
        }
    }

    private static boolean greets(RelayLink guest) throws IOException {
        guest.readTimeout(GREETING_MS);
        try {
            for (byte want : GREETING) {
                int c = guest.input().read();
                if (c < 0) throw new IOException("서버가 인사하지 않고 끊음");
                if (c != want) return false;
            }
        } catch (SocketTimeoutException e) {
            return false;
        }
        guest.readTimeout(0);
        return true;
    }

    /**
     * 서버가 지금 로그인을 어떻게 받는지 본다. 몇 초 걸릴 수 있다.
     *
     * @param relay 우분투에 닿는 길
     * @param port  우분투의 포트
     * @return 본 것
     * @throws IOException 우분투에 닿지 못함
     */
    static Look look(Relay relay, int port) throws IOException {
        Random r = ThreadLocalRandom.current();
        // sshd 는 로그인하지 않고 끊는 주소를 한동안 막는다 (PerSourcePenalties). 볼 때마다 다른 주소로 붙는다
        Greeted g = greet(relay, port, "127." + (1 + r.nextInt(254)) + "." + r.nextInt(256) + "." + (1 + r.nextInt(254)));
        if (g == null) return new Look(Login.NOT_SSH, null);
        // 이 연결을 쥔 채로 묻는다: ssh.socket 은 첫 연결이 와야 sshd 를 띄운다
        try (RelayLink held = g.link) {
            return new Look(ask(relay, port, g.host), g.host);
        }
    }

    private static Login ask(Relay relay, int port, String host) throws IOException {
        RelayProcess p = relay.start(new RelayCommand("/run/pocketop/bin/pocketop-ssh-look", Integer.toString(port), host).user("root").mergeErrors());
        try (InputStream out = p.getInputStream()) {
            p.getOutputStream().close();
            if (!p.waitFor(LOOK_S, TimeUnit.SECONDS)) return Login.UNKNOWN;
            byte[] b = new byte[MAX_SAID];
            int n = 0;
            for (int got; n < b.length && (got = out.read(b, n, b.length - n)) > 0; ) n += got;
            return read(new String(b, 0, n, StandardCharsets.UTF_8), p.exitValue());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Login.UNKNOWN;
        } finally {
            p.destroy();
        }
    }

    /**
     * {@code pocketop-ssh-look} 의 답을 읽는다.
     *
     * @param said 찍은 것
     * @param code 끝 코드
     * @return 로그인의 꼴. 아는 낱말이 아니면 {@link Login#UNKNOWN}
     */
    static Login read(String said, int code) {
        if (code == 0) for (Login l : Login.values()) if (said.equals(l + "\n")) return l;
        return Login.UNKNOWN;
    }
}
