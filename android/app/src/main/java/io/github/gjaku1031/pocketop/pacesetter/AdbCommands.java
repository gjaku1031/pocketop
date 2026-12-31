package io.github.gjaku1031.pocketop.pacesetter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * adb 에 넘길 인자와 그 출력 읽기 (ADR-0025). 우분투의 것(Debian 34.0.5)과 앱에 담긴 것(37.0.1, ADR-0086)이 같은 글을 낸다. 안드로이드 API 를 쓰지 않는다.
 * <p>
 * 모든 명령은 {@code -L localfilesystem:<소켓>} 의 adb 서버를 쓴다. 기본 서버 자리(TCP 127.0.0.1:5037)는
 * 폰의 다른 앱도 붙을 수 있어, 서버가 도는 동안 그 앱이 이 폰의 셸 권한을 얻는다. 소켓 파일은 앱 전용 폴더에 둔다.
 * 접속은 늘 127.0.0.1: 무선 디버깅의 adbd 는 모든 주소에서 듣는다.
 * 출력 문구는 adb 소스(client/transport_local.cpp, client/adb_wifi.cpp)와 11-30 VM 실행에서 옮겼다.
 */
final class AdbCommands {
    static final String HOST = "127.0.0.1";

    private final String server;

    /** @param socketPath adb 서버 소켓 경로 (앱 files 폴더는 게스트에서도 같은 경로다) */
    AdbCommands(String socketPath) { server = "localfilesystem:" + socketPath; }

    static String serial(int port) { return HOST + ":" + port; }

    private List<String> args(String... rest) {
        List<String> a = new ArrayList<>(Arrays.asList("-L", server));
        a.addAll(Arrays.asList(rest));
        return a;
    }

    /** 앞쪽에서 도는 서버 (자기 자신을 다시 exec 해 데몬으로 갈라지는 기본 길을 피한다: 게스트는 ld.so 로 띄운다) */
    List<String> server() { return args("server", "nodaemon"); }
    List<String> killServer() { return args("kill-server"); }
    List<String> pair(int port, String code) { return args("pair", serial(port), code); }
    List<String> connect(int port) { return args("connect", serial(port)); }
    List<String> waitForDevice(int port) { return args("-s", serial(port), "wait-for-device"); }
    List<String> state(int port) { return args("-s", serial(port), "get-state"); }
    List<String> shell(int port, String command) { return args("-s", serial(port), "shell", command); }

    // ================= 출력 읽기 =================
    /**
     * CONNECTED = TCP 가 붙음, NOT_PAIRED = adb 가 인증 실패를 말함, DROPPED = TCP 는 붙었는데 adbd 가 끊음 (키를 모르는 것일 수 있다:
     * 부르는 쪽이 한 번 더 보고 가른다), REFUSED = TCP 부터 안 붙음
     */
    enum Connect { CONNECTED, NOT_PAIRED, DROPPED, REFUSED }

    /**
     * adb 서버가 TCP 로 붙은 뒤 기기가 올라오기를 기다리는 시간 (adb 소스 transport.cpp register_socket_transport 의
     * {@code WaitForConnection(std::chrono::seconds(10))}). 이 안에 안 오면 adb 도 따옴표 없는 {@code failed to connect to %s} 를 낸다.
     * 그래서 connect 를 이보다 짧게 끊어야({@link PhoneLink#CONNECT_MS}) 그 글이 'adbd 가 끊음' 만 뜻한다 (시험이 지킨다)
     */
    static final long ADB_WAIT_FOR_CONNECTION_MS = 10_000;

    /**
     * adb connect 의 답. "connected to"·"already connected to" 는 TCP 가 붙었다는 뜻일 뿐이고
     * (TLS 인증은 그 뒤라 기기가 올라오는지는 wait-for-device 로 본다), "failed to authenticate" 는 이 키를 모른다는 뜻.
     * <p>
     * "failed to connect" 는 두 꼴이다 (Debian adb 34.0.5 의 글: {@code failed to connect to '%s:%d': %s} 와 {@code failed to connect to %s}).
     * <ul>
     *   <li>{@code failed to connect to '127.0.0.1:1': Connection refused} — 따옴표와 까닭: TCP 부터 안 붙었다 (포트가 닫힘). REFUSED.</li>
     *   <li>{@code failed to connect to 127.0.0.1:44577} — 따옴표·까닭 없음: TCP 는 붙었는데 그 뒤 TLS 에서 adbd 가 끊었다.
     *       무선 디버깅의 adbd 가 이 키를 더는 믿지 않을 때 이 꼴이다 (F-47: 12-07 실기, 페어링 7일 뒤 키가 keystore 에서 빠짐.
     *       VM 에서 받기만 하고 끊는 TCP 서버에 붙여도 같은 글). DROPPED: 무선 디버깅이 꺼지는 순간·adbd 재시작도 이 꼴일 수 있어
     *       adb 의 경합(F-47)도 이 꼴이라, {@link PhoneLink} 가 서버의 기록({@link #drop})과 다시 보기로 가른다.</li>
     * </ul>
     * adb 는 붙은 뒤 {@link #ADB_WAIT_FOR_CONNECTION_MS} 기다리다 지쳐도 따옴표 없는 꼴을 낸다. 그 전에 우리가 끊으므로
     * ({@link PhoneLink#CONNECT_MS} 가 더 짧다) 그 경우는 시간 초과로 오고 이 글은 오지 않는다.
     */
    static Connect connect(String out) {
        if (out.contains("failed to authenticate")) return Connect.NOT_PAIRED;
        if (out.contains("connected to") && !out.contains("failed")) return Connect.CONNECTED;
        if (HANDSHAKE_DROPPED.matcher(out).find()) return Connect.DROPPED;
        return Connect.REFUSED;
    }

    /** {@code failed to connect to <주소>:<포트>} 로 줄이 끝난다 (따옴표·": 까닭" 없음) */
    private static final Pattern HANDSHAKE_DROPPED = Pattern.compile("(?m)^failed to connect to [^':\\s]+:\\d+\\s*$");

    /** 붙은 뒤 끊긴 때 ({@link Connect#DROPPED} 의 까닭). IN_HANDSHAKE = TLS 악수가 끝나기 전, AFTER_HANDSHAKE = 끝난 뒤 (키 거절), UNKNOWN = 기록에 없음 */
    enum Drop { IN_HANDSHAKE, AFTER_HANDSHAKE, UNKNOWN }

    /**
     * adb 서버의 기록에서 끊긴 때를 읽는다 (adb 소스 tls/tls_connection.cpp 의 DoHandshake). 클라이언트의 글은 둘이 같다.
     * adbd 는 TLS 1.3 이라 이쪽 악수가 끝난 뒤에 키를 본다: 모르는 키면 서버가 {@code Post-handshake SSL_peek failed} 를 남긴다.
     * adb 가 STLS 답보다 악수를 먼저 보내는 경합(F-47)이면 adbd 가 바로 끊어 {@code Handshake failed in SSL_…} 다.
     * 둘 다 Debian 34.0.5 와 가짜 adbd 로 봤다 (12-12)
     */
    static Drop drop(String serverLog) {
        if (serverLog.contains("Post-handshake SSL_peek failed")) return Drop.AFTER_HANDSHAKE;
        return serverLog.contains("Handshake failed in SSL_") ? Drop.IN_HANDSHAKE : Drop.UNKNOWN;
    }

    /** get-state 의 답: 붙어서 셸을 쓸 수 있다. 끊겼으면 {@code offline} 이나 {@code error: device '…' not found} */
    static boolean deviceUp(String out) { return tail(out, 1).equals("device"); }

    enum Pair { PAIRED, WRONG_CODE, FAILED }

    /** adb pair 의 답. 닫힌 포트(페어링 창을 닫음)는 "protocol fault" 나 "Unable to start pairing client" 로 온다 */
    static Pair pair(String out) {
        if (out.contains("Successfully paired")) return Pair.PAIRED;
        if (out.contains("Wrong password")) return Pair.WRONG_CODE;
        return Pair.FAILED;
    }

    /** 알림에 넣은 페어링 입력: 코드 6자리, 자동으로 못 찾을 때 쓰는 페어링 포트 (0 = 없음) */
    record PairingInput(int port, String code) { }

    private static final Pattern DIGITS = Pattern.compile("\\d+");

    /**
     * "123456", "41235 123456", 설정 창을 옮겨 적은 "192.0.2.5:41235 123456" 을 받는다.
     * 6자리 숫자가 코드, 4~5자리(1024~65535)가 포트다. IP 의 숫자는 3자리까지라 섞이지 않는다. 코드가 없으면 null.
     */
    static PairingInput pairingInput(String text) {
        String code = null;
        int port = 0;
        // 알림 답장 칸에서 Enter 는 보내기가 아니라 줄바꿈이 들어간다 (11-30 실기): 앞뒤 공백·줄바꿈은 잘라 받는다
        Matcher m = DIGITS.matcher(text == null ? "" : text.strip());
        while (m.find()) {
            String g = m.group();
            if (g.length() == 6) code = g;
            else if (g.length() == 4 || g.length() == 5) {
                int p = Integer.parseInt(g);
                if (p >= 1024 && p <= 65535) port = p;
            }
        }
        return code == null ? null : new PairingInput(port, code);
    }

    /** sfdo 가 이 기기에 없다 (셸의 "not found", 종료 127) */
    static boolean noSfdo(int exit, String out) {
        return exit == 127 || out.contains("sfdo: not found") || out.contains("sfdo: inaccessible or not found");
    }

    /** sfdo 는 성공·실패 모두 종료 0 이라 글로 본다 (cmds/sfdo/sfdo.rs print_result) */
    static boolean sfdoOk(String out) { return out.contains("Operation successful"); }

    /** 출력의 빈 줄이 아닌 마지막 n 줄을 한 줄로 (로그·안내용) */
    static String tail(String out, int n) {
        List<String> lines = new ArrayList<>();
        for (String l : out.split("\n")) if (!l.trim().isEmpty()) lines.add(l.trim());
        return String.join(" · ", lines.subList(Math.max(0, lines.size() - n), lines.size()));
    }
}
