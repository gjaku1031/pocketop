package io.github.gjaku1031.pocketop.net;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.relay.RelayProcess;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 바깥에 열어도 되는 포트인지 우분투의 서버에 물어본다 */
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
        /** 알아내지 못했다 */
        UNKNOWN
    }

    /** SSH 서버는 붙자마자 이렇게 시작하는 줄을 보낸다 (RFC 4253 4.2) */
    private static final byte[] GREETING = "SSH-".getBytes(StandardCharsets.US_ASCII);
    private static final int GREETING_MS = 10_000;
    /** {@code ssh} 가 찍은 것을 이만큼만 본다 (바이트) */
    private static final int MAX_SAID = 8192;
    private static final Pattern REFUSED = Pattern.compile("Permission denied \\(([^)]*)\\)");
    /** {@code timeout} 과 셸이 제 까닭으로 내는 끝 코드의 처음과 끝, {@code ssh} 가 이어지지 못했을 때의 것 */
    private static final int OWN_FIRST = 124, OWN_LAST = 137, SSH_FAILED = 255;

    private SshCheck() { }

    /**
     * 서버의 인사를 읽는다.
     *
     * @param guest 막 이은 연결
     * @return 읽은 바이트. SSH 가 아니거나 말이 없으면 null
     */
    static byte[] greeting(RelayLink guest) {
        byte[] b = new byte[GREETING.length];
        try {
            guest.readTimeout(GREETING_MS);
            for (int n = 0; n < b.length; n++) {
                int c = guest.input().read();
                if (c != GREETING[n]) return null;
                b[n] = (byte) c;
            }
            guest.readTimeout(0);
            return b;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 아무 자격 없이 로그인해 보고 서버가 바라는 것을 읽는다. 설정 파일을 읽지 않는 까닭: 어느 설정으로 뜬 서버인지, OpenSSH 인지도 알 수 없다.
     *
     * @param relay 우분투에 닿는 길
     * @param port  우분투의 포트
     * @return 로그인의 꼴
     * @throws IOException 우분투에 닿지 못함
     */
    static Login login(Relay relay, int port) throws IOException {
        try (RelayLink l = relay.tcpFramed(port)) {
            if (greeting(l) == null) return Login.NOT_SSH;
        }
        RelayProcess p = relay.start(new RelayCommand("timeout", "-k", "2", "20", "ssh", "-F", "none", "-o", "BatchMode=yes", "-o", "PreferredAuthentications=none",
                "-o", "StrictHostKeyChecking=no", "-o", "UserKnownHostsFile=/dev/null", "-o", "GlobalKnownHostsFile=/dev/null", "-o", "LogLevel=ERROR",
                "-o", "ConnectTimeout=10", "-p", Integer.toString(port), "ubuntu@localhost", "true").env("LC_ALL", "C").mergeErrors());
        try (InputStream out = p.getInputStream()) {
            p.getOutputStream().close();
            ByteArrayOutputStream said = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = out.read(b)) > 0; ) if (said.size() < MAX_SAID) said.write(b, 0, n);
            return read(said.toString(StandardCharsets.UTF_8.name()), p.waitFor());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Login.UNKNOWN;
        } finally {
            p.destroy();
        }
    }

    /**
     * {@code ssh} 의 답을 읽는다.
     *
     * @param said 찍은 것
     * @param code 끝 코드. 들어갔으면 우분투에서 돈 명령의 것
     * @return 로그인의 꼴
     */
    static Login read(String said, int code) {
        if (code == RelayProcess.LOST || code >= OWN_FIRST && code <= OWN_LAST) return Login.UNKNOWN;
        if (code != SSH_FAILED) return Login.NONE;
        Matcher m = REFUSED.matcher(said);
        if (!m.find()) return Login.UNKNOWN;
        // 비밀번호를 묻는 PAM 은 keyboard-interactive 로 온다
        return m.group(1).contains("password") || m.group(1).contains("keyboard-interactive") ? Login.PASSWORD : Login.KEY;
    }
}
