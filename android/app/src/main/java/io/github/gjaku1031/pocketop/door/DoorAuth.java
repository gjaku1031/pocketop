package io.github.gjaku1031.pocketop.door;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 셸 uid 프로세스가 여는 문에서 서로를 확인하는 법 (ADR-0030 결정 2, ADR-0037). 클립보드 문({@code connectrace.ClipDoor})과 입력 문
 * ({@code shellinput.InputDoor})이 같이 쓴다.
 * <p>
 * 문은 127.0.0.1 TCP 다: 셸 도메인의 유닉스 소켓에는 앱이 붙지 못한다 (AOSP sepolicy 의 connectto 는 adbd·자기 자신뿐).
 * 127.0.0.1 에는 폰의 아무 앱이나 붙을 수 있어 세 가지로 막는다.
 * <ol>
 * <li>문 쪽은 말을 섞기 전에 상대 소켓의 uid 를 커널 표({@code /proc/net/tcp6}·{@code tcp})에서 본다 ({@link #peerUid}). 다른 앱이
 *     문이 다시 뜨는 틈에 옛 포트를 잡고 앱과 새 문 사이에서 말을 그대로 옮겨도(중계) 새 문은 그 앱의 연결을 받지 않는다.
 *     표의 줄은 주소와 포트를 모두 견줘 고른다: 다른 앱이 127.0.0.2 같은 다른 루프백 주소에서 앱의 연결과 같은 포트 번호로 붙어도
 *     앱의 줄이 대신 잡히지 않는다.</li>
 * <li>앱이 Android Keystore 의 서명 키(내보낼 수 없음)로 서명해 앱임을 보인다 ({@link #serve}·{@link #join}, ADR-0074):
 *     문 → {@code <hello> <문 nonce>} · 앱 → {@code <앱 nonce> <서명(bind|c|문 nonce|앱 nonce|포트)>} ·
 *     문 → {@code <상주 키의 서명(bind|s|앱 nonce|포트)>}.
 *     문은 공개 키로 확인한다 ({@link Verifier}, 공개 키는 앱의 ContentProvider 에서 binder 로 받는다: {@code DoorKeys}).
 *     포트는 앱이 붙은 포트이자 문이 듣는 포트다: 문이 죽은 뒤 그 포트를 잡은 것이 앱과 새 문 사이에서 말을 나르면 포트가 달라 맞지 않는다.
 *     앱의 서명 키는 앱의 파일에도 상주의 시작 인자에도 없다.</li>
 * <li>문은 상주가 뜰 때 메모리에서 만든 EC 키로 서명해 제가 그 상주임을 보인다. 공개 키는 포트 파일 옆({@code .pub})에 적는다:
 *     셸만 쓰는 폴더라 앱 uid(게스트 포함)는 읽기만 한다. 비밀 키는 셸 uid 의 상주 메모리에만 있어, 상주가 죽어 빈 포트를 다른 앱이나
 *     게스트가 잡아도 서명하지 못한다. 앱은 여기서 멈추고 부탁(클립보드 글 포함)을 보내지 않는다 ({@code DoorKeys.residentKey}).</li>
 * <li>연결마다 전체 시한이 있다 ({@link Deadline}): 느리게 한 바이트씩 보내는 쪽이 문을 붙잡지 못한다.</li>
 * </ol>
 * 앱과 uid 가 같은 게스트는 1 을 지난다. 2 는 게스트가 keystore2 에 binder 로 직접 말하지 않는 한 지나지 못한다 (ADR-0074 의 남는 것).
 * 앞 판의 HMAC 토큰 확인은 앞 판 상주를 끝낼 때만 쓴다 ({@link #joinLegacy}).
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험이 스트림으로 돌린다).
 */
public final class DoorAuth {
    private static final int NONCE_BYTES = 16, MAX_LINE = 256;

    /** 앱 쪽: 문의 확인 글에 서명한다 (Android Keystore, 시험은 소프트웨어 키) */
    public interface Signer {
        /**
         * 글에 서명한다. 문의 확인 중에 소켓 스레드에서 부른다.
         *
         * @param message 서명할 글 (UTF-8)
         * @return 서명 (base64, 줄바꿈 없음)
         * @throws IOException 서명하지 못했다 (키를 쓰지 못함)
         */
        String sign(String message) throws IOException;
    }

    /** 문 쪽: 앱의 서명을 공개 키로 확인한다 */
    public interface Verifier {
        /**
         * 서명을 확인한다. 꼴이 틀린 서명도 예외 없이 거짓이다.
         *
         * @param message 서명된 글
         * @param signature 앱이 보낸 서명 (base64)
         * @return 앱의 키로 서명했다
         */
        boolean verify(String message, String signature);
    }

    /** 확인이 안 된 까닭 */
    public enum Refusal {
        /** 상대의 서명이 앱의 키로 한 것이 아니다 (문 쪽이 본 것) */
        PROOF,
        /** 상대의 nonce 모양이 틀렸다 (문 쪽이 본 것) */
        FORMAT,
        /** 첫 줄이 이 문의 것이 아니다 (앱 쪽이 본 것) */
        NOT_DOOR,
        /** 문이라고 답한 쪽이 제 증명을 하지 못했다: 다른 것이 포트를 잡았거나, 키가 다르다 (앱 쪽이 본 것) */
        IMPOSTOR,
        /** 서명하지 못했다 (앱 쪽: Keystore 를 쓰지 못함, 문 쪽: 제 키로 서명하지 못함) */
        NO_KEY
    }

    /**
     * 문 쪽이 쥐는 것.
     *
     * @param verifier 앱의 공개 키 (앱의 서명 확인)
     * @param self     상주가 뜰 때 만든 제 키 (제가 그 상주임을 보이는 데)
     */
    public record Door(Verifier verifier, Signer self) { }

    /**
     * 앱 쪽이 쥐는 것.
     *
     * @param signer   앱의 서명 키
     * @param resident 상주가 적어 둔 공개 키 (문을 확인하는 데)
     */
    public record App(Signer signer, Verifier resident) { }

    /**
     * 문이 서명하는 글.
     *
     * @param bind     문의 이름
     * @param appNonce 앱이 만든 nonce
     * @param port     문이 듣는 포트
     * @return 서명할 글
     */
    static String doorText(String bind, String appNonce, int port) { return bind + "|s|" + appNonce + "|" + port; }

    private DoorAuth() { }

    /**
     * 서명하는 글. bind 는 문의 이름이다: 한 문에서 엿본 서명을 다른 문에 쓰지 못한다 (클립보드 문은 빈 글).
     *
     * @param bind      문의 이름
     * @param doorNonce 문이 보낸 nonce
     * @param appNonce  앱이 만든 nonce
     * @param port      앱이 붙은 포트 = 문이 듣는 포트
     * @return 서명할 글
     */
    public static String proofText(String bind, String doorNonce, String appNonce, int port) {
        return bind + "|c|" + doorNonce + "|" + appNonce + "|" + port;
    }

    /**
     * 문 쪽: 붙은 쪽이 앱의 키로 서명하는지 확인한다. 됐으면 null 이고 제 키로 증명을 보낸다.
     *
     * @param in       붙은 소켓에서 읽는 쪽 (보통 {@link Deadline#in()} 으로 시한을 건 것)
     * @param out      붙은 소켓에 쓰는 쪽
     * @param door     앱의 공개 키와 상주의 제 키
     * @param hello    문의 첫 줄 머리
     * @param bind     문의 이름
     * @param port     이 문이 듣는 포트
     * @return 거절의 까닭, 됐으면 null
     * @throws IOException 줄을 읽거나 쓰지 못했다 (끊김, 시한 넘김, 줄이 {@value #MAX_LINE} 바이트를 넘음)
     */
    public static Refusal serve(InputStream in, OutputStream out, Door door, String hello, String bind, int port) throws IOException {
        String mine = hex(random(NONCE_BYTES));
        writeLine(out, hello + " " + mine);
        String[] a = readLine(in).split(" ");
        if (a.length != 2 || !a[0].matches("[0-9a-f]{" + NONCE_BYTES * 2 + "}")) return Refusal.FORMAT;
        if (!door.verifier().verify(proofText(bind, mine, a[0], port), a[1])) return Refusal.PROOF;
        String proof;
        try {
            proof = door.self().sign(doorText(bind, a[0], port));
        } catch (IOException e) {
            return Refusal.NO_KEY;
        }
        writeLine(out, proof);
        return null;
    }

    /**
     * 앱 쪽: 문의 nonce 에 서명해 앱임을 보인다. 됐으면 null. 확인 전에는 아무것도 보내지 않게 부른 쪽이 이 답을 본다.
     *
     * @param in     문에 붙은 소켓에서 읽는 쪽
     * @param out    문에 붙은 소켓에 쓰는 쪽
     * @param app    앱의 서명 키와 상주의 공개 키
     * @param hello  문의 첫 줄 머리
     * @param bind   문의 이름
     * @param port   붙은 포트
     * @return 거절의 까닭, 됐으면 null
     * @throws IOException 줄을 읽거나 쓰지 못했다 (끊김, 시한 넘김, 줄이 너무 긺)
     */
    public static Refusal join(InputStream in, OutputStream out, App app, String hello, String bind, int port) throws IOException {
        String[] h = readLine(in).split(" ");
        if (h.length != 2 || !h[0].equals(hello) || !h[1].matches("[0-9a-f]{" + NONCE_BYTES * 2 + "}")) return Refusal.NOT_DOOR;
        String mine = hex(random(NONCE_BYTES));
        String sig;
        try {
            sig = app.signer().sign(proofText(bind, h[1], mine, port));
        } catch (IOException e) {
            return Refusal.NO_KEY;
        }
        writeLine(out, mine + " " + sig);
        return app.resident().verify(doorText(bind, mine, port), readLine(in)) ? null : Refusal.IMPOSTOR;
    }

    /**
     * 앞 판(HMAC 토큰)의 문에 붙는다: 앱을 올린 뒤 무선 디버깅이 꺼져 있어 셸로 갈아 끼울 수 없을 때, 앞 판 상주에게 끝내라고만 한다.
     *
     * @param in    문에 붙은 소켓에서 읽는 쪽
     * @param out   문에 붙은 소켓에 쓰는 쪽
     * @param token 앞 판이 쓰던 토큰 (prefs 에 남은 것)
     * @param hello 앞 판 문의 첫 줄 머리
     * @param bind  문의 이름
     * @return 거절의 까닭, 됐으면 null
     * @throws IOException 줄을 읽거나 쓰지 못했다
     */
    public static Refusal joinLegacy(InputStream in, OutputStream out, String token, String hello, String bind) throws IOException {
        String[] h = readLine(in).split(" ");
        if (h.length != 2 || !h[0].equals(hello)) return Refusal.NOT_DOOR;
        String mine = hex(random(NONCE_BYTES));
        writeLine(out, mine + " " + mac(token, bind + "c" + h[1]));
        return equal(readLine(in), mac(token, bind + "s" + mine)) ? null : Refusal.IMPOSTOR;
    }

    // ================= 상대의 uid =================
    /**
     * {@code /proc/net/tcp6}·{@code tcp} 글에서 한 연결의 상대 쪽 소켓의 uid. 상대 쪽 줄은 local 이 상대의 주소·포트이고 remote 가
     * 내 주소·포트인 줄이다. 주소까지 견준다: 포트 번호만 같은 다른 연결(다른 루프백 주소에서 붙은 것)의 줄을 고르지 않는다.
     *
     * @param procNet  표의 글 전체 (머리 줄 포함)
     * @param peerAddr 상대 주소의 바이트 ({@code InetAddress.getAddress}: IPv4 넷, IPv6 열여섯)
     * @param peerPort 상대 포트
     * @param myAddr   내 주소의 바이트 (peerAddr 와 같은 꼴)
     * @param myPort   내 포트 (문이 듣는 포트)
     * @return 상대 소켓의 uid, 맞는 줄이 없으면 -1
     */
    public static int peerUid(String procNet, byte[] peerAddr, int peerPort, byte[] myAddr, int myPort) {
        java.util.List<String> peer = procForms(peerAddr), mine = procForms(myAddr);
        for (String line : procNet.split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length < 8 || !f[0].endsWith(":")) continue;   // 머리 줄
            try {
                if (port(f[1]) == peerPort && port(f[2]) == myPort && peer.contains(addr(f[1])) && mine.contains(addr(f[2]))) return Integer.parseInt(f[7]);
            } catch (NumberFormatException e) {
                // 모양이 다른 줄은 건너뛴다
            }
        }
        return -1;
    }

    /**
     * 받은 연결의 상대 쪽 소켓 uid (커널 표, 셸은 읽을 수 있다). tcp6 표를 먼저, 없으면 tcp 표를 본다.
     *
     * @param s 문이 받은 연결
     * @return 상대의 uid, 표를 읽지 못했거나 줄이 없으면 -1
     */
    public static int peerUid(Socket s) {
        for (String f : new String[]{"/proc/net/tcp6", "/proc/net/tcp"}) {
            try {
                int uid = peerUid(new String(Files.readAllBytes(new File(f).toPath()), StandardCharsets.UTF_8),
                        s.getInetAddress().getAddress(), s.getPort(), s.getLocalAddress().getAddress(), s.getLocalPort());
                if (uid >= 0) return uid;
            } catch (IOException | RuntimeException e) {
                // 다음 표를 본다
            }
        }
        return -1;
    }

    /**
     * 커널 표가 그 주소를 적는 꼴들. 네 바이트씩 이 기계의 바이트 순서(안드로이드가 도는 CPU 는 모두 little-endian)로 읽은 수를 16진수로 적는다:
     * 127.0.0.1 은 {@code 0100007F}. IPv4 는 tcp 표에 여덟 자, tcp6 표에 {@code ::ffff:} 를 붙인 서른두 자로 나온다 (자바 소켓은 뒤쪽)
     *
     * @param addr 주소의 바이트 (넷 또는 열여섯)
     * @return 표에 나올 수 있는 16진수 꼴들 (대문자)
     */
    static java.util.List<String> procForms(byte[] addr) {
        StringBuilder hex = new StringBuilder();
        for (int word = 0; word + 4 <= addr.length; word += 4)
            for (int i = 3; i >= 0; i--) hex.append(String.format("%02X", addr[word + i] & 0xff));
        return addr.length == 4 ? java.util.List.of(hex.toString(), "0000000000000000FFFF0000" + hex) : java.util.List.of(hex.toString());
    }

    /** {@code 0100007F:1F90} 의 포트 (16진수) */
    private static int port(String addr) {
        int i = addr.lastIndexOf(':');
        if (i < 0) throw new NumberFormatException(addr);
        return Integer.parseInt(addr.substring(i + 1), 16);
    }

    /** {@code 0100007F:1F90} 의 주소 부분 (대문자로) */
    private static String addr(String addr) { return addr.substring(0, addr.lastIndexOf(':')).toUpperCase(java.util.Locale.ROOT); }

    // ================= 포트 파일 =================
    /**
     * 문의 포트를 옆 파일에 쓰고 이름을 바꾼다 (읽는 쪽이 반쪽을 보지 않게). 앱이 읽게 0644.
     *
     * @param file 포트 파일의 경로 (옆에 {@code .tmp} 를 잠깐 만든다)
     * @param port 문이 듣는 포트
     * @throws IOException 쓰기·권한 바꾸기·이름 바꾸기 가운데 하나가 안 됐다
     */
    public static void writePort(String file, int port) throws IOException {
        Path tmp = new File(file + ".tmp").toPath();
        Files.write(tmp, (port + "\n").getBytes(StandardCharsets.UTF_8));
        Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-r--r--"));
        Files.move(tmp, new File(file).toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * 포트 파일에서 포트를 읽는다.
     *
     * @param file 포트 파일의 경로 ({@link #writePort} 가 쓴 것)
     * @return 1 ~ 65535 의 포트, 파일이 없거나 숫자가 아니거나 범위 밖이면 -1
     */
    public static int readPort(String file) {
        try {
            int port = Integer.parseInt(new String(Files.readAllBytes(new File(file).toPath()), StandardCharsets.UTF_8).trim());
            return port > 0 && port < 65536 ? port : -1;
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    // ================= 시한 =================
    /**
     * 연결 하나의 전체 시한. 읽을 때마다 남은 시간으로 소켓의 읽기 시한을 맞춰, 조금씩 보내며 버티는 쪽도 시한에 끊긴다.
     * 인증 뒤에는 {@link #extend} 로 다음 일을 할 시간을 준다
     */
    public static final class Deadline {
        private final Socket socket;
        private volatile long end;

        /**
         * 시한을 지금부터 잡는다.
         *
         * @param socket 시한을 걸 받은 연결
         * @param ms     지금부터의 시한 (밀리초)
         */
        public Deadline(Socket socket, long ms) { this.socket = socket; extend(ms); }

        /**
         * 시한을 지금부터 다시 잡는다 (앞의 남은 시간은 버린다). 다른 스레드에서 불러도 다음 읽기부터 보인다.
         *
         * @param ms 지금부터의 시한 (밀리초)
         */
        public void extend(long ms) { end = System.nanoTime() + ms * 1_000_000L; }

        /**
         * 읽을 때마다 남은 시간으로 소켓 읽기 시한을 맞추는 스트림. 시한이 지났으면 읽기가 {@link SocketTimeoutException} 을 던진다.
         *
         * @return 소켓의 입력을 감싼 스트림 (닫으면 소켓 입력도 닫히지는 않는다: close 를 넘기지 않는다)
         * @throws IOException 소켓의 입력을 얻지 못했다 (닫힌 소켓)
         */
        public InputStream in() throws IOException {
            InputStream raw = socket.getInputStream();
            return new InputStream() {
                @Override public int read() throws IOException { arm(); return raw.read(); }
                @Override public int read(byte[] b, int off, int len) throws IOException { arm(); return raw.read(b, off, len); }
            };
        }

        private void arm() throws IOException {
            long left = (end - System.nanoTime()) / 1_000_000L;
            if (left <= 0) throw new SocketTimeoutException("door deadline passed");
            socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, left));
        }
    }

    // ================= 바탕 =================
    /** 앞 판의 HMAC ({@link #joinLegacy}, 시험이 앞 판 문을 흉내 낼 때도) */
    static String mac(String token, String message) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(m.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("no HmacSHA256", e);
        }
    }

    /** 걸린 시간으로 맞는 글자 수가 드러나지 않게 */
    private static boolean equal(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    static byte[] random(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16));
        return s.toString();
    }

    /**
     * 줄 하나를 쓰고 내보낸다 (문의 말은 모두 \n 으로 끝나는 UTF-8 줄).
     *
     * @param out  쓸 곳
     * @param line 줄바꿈 없는 글 (끝에 \n 을 붙인다)
     * @throws IOException 쓰지 못했다
     */
    public static void writeLine(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /**
     * 줄 하나를 읽는다 (\n 앞까지, UTF-8).
     *
     * @param in 읽을 곳
     * @return 줄바꿈을 뺀 글
     * @throws IOException 줄이 끝나기 전에 스트림이 끝났거나 {@value #MAX_LINE} 바이트를 넘었다
     */
    public static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        while (true) {
            int c = in.read();
            if (c < 0) throw new IOException("stream ended mid-line");
            if (c == '\n') return b.toString(StandardCharsets.UTF_8.name());
            if (b.size() >= MAX_LINE) throw new IOException("line too long");
            b.write(c);
        }
    }
}
