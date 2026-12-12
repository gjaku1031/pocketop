package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 클립보드 문 (#407, ADR-0030 개정): 셸 uid 의 상주가 Deck 에게서 글 하나를 받아 {@code com.android.shell} 이름으로 폰 클립보드에 넣는다.
 * 삼성 SystemUI 는 출처가 셸·SystemUI 이고 {@code SUPPRESS_CLIPBOARD_OVERLAY} 가 붙은 클립에만 '복사했어요' 팝업을 띄우지 않는다
 * (폰의 SystemUI.apk 를 읽어 확인, AOSP {@code ClipboardListener.shouldSuppressOverlay} 와 같다). 앱 이름으로는 막을 길이 없다.
 * <p>
 * 문은 127.0.0.1 TCP 다: 셸 도메인의 유닉스 소켓에는 앱이 붙지 못한다 (AOSP sepolicy 의 connectto 는 adbd·자기 자신뿐).
 * 127.0.0.1 에는 폰의 아무 앱이나 붙을 수 있어 양쪽이 비밀(Deck 이 만들어 상주의 시작 인자로 준 토큰)을 아는지 서로 확인한다:
 * <ol>
 * <li>상주 → {@code DECKCLIP1 <상주 nonce>}</li>
 * <li>Deck → {@code <Deck nonce> <HMAC(토큰, "c" + 상주 nonce)>} — 상주가 Deck 을 확인한다 (틀리면 끊는다)</li>
 * <li>상주 → {@code <HMAC(토큰, "s" + Deck nonce)>} — Deck 이 상주를 확인한다. 상주가 죽은 뒤 그 포트를 다른 앱이 잡았으면 여기서 멈춰
 *     글을 보내지 않는다</li>
 * <li>Deck → {@code <바이트 수>} 줄과 UTF-8 글</li>
 * <li>상주 → {@code ok} 또는 {@code err <까닭>}</li>
 * </ol>
 * 토큰보다 먼저, 상주는 상대가 Deck 의 uid 인지 커널 표({@code /proc/net/tcp6}·{@code tcp})에서 본다 ({@link #peerUid}). 다른 앱이
 * 상주가 다시 뜨는 틈에 옛 포트를 잡고 Deck 과 새 상주 사이에서 말을 그대로 옮겨도(중계) 새 상주는 그 앱의 연결을 받지 않는다.
 * 연결마다 전체 시한이 있다 ({@link Deadline}): 느리게 한 바이트씩 보내는 쪽이 문을 붙잡지 못한다.
 * <p>
 * 받는 일은 이것 하나다: 글을 클립보드에 넣는 것 말고는 아무것도 하지 않는다. 안드로이드 클래스를 쓰지 않는다 (단위 시험이 스트림으로 돌린다).
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
public final class ClipDoor {
    /** 상주가 문의 포트를 적는 파일 (셸만 쓰는 폴더, 앱이 읽을 수 있게 0644) */
    public static final String PORT_FILE = "/data/local/tmp/deck-clip.port";
    static final String HELLO = "DECKCLIP1";
    /** 받는 글의 상한 (UTF-8 바이트). 클립보드 Binder 한도보다 넉넉하다: 넘으면 Deck 이 문을 쓰지 않는다 */
    public static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int NONCE_BYTES = 16, MAX_LINE = 256;

    /** 상주 쪽: 받은 글을 클립보드에 넣는다. 넣었으면 null, 아니면 까닭 */
    public interface Setter { String set(String text); }

    private ClipDoor() { }

    /** 새 토큰 (Deck 이 한 번 만들어 간직한다) */
    public static String newToken() { return hex(random(32)); }

    /**
     * 상주 쪽: 연결 하나를 끝까지. 결과 한 줄 (로그용, 글 내용 없음).
     * 토큰이 맞지 않거나 형식이 틀리면 글을 받지 않고 끝낸다
     */
    public static String serve(InputStream in, OutputStream out, String token, Setter setter, Runnable authed) throws IOException {
        String mine = hex(random(NONCE_BYTES));
        writeLine(out, HELLO + " " + mine);
        String[] a = readLine(in).split(" ");
        if (a.length != 2 || !equal(a[1], mac(token, "c" + mine))) return "거절: 토큰이 맞지 않음";
        if (!a[0].matches("[0-9a-f]{" + NONCE_BYTES * 2 + "}")) return "거절: 형식이 틀림";
        authed.run();
        writeLine(out, mac(token, "s" + a[0]));
        int n;
        try { n = Integer.parseInt(readLine(in)); }
        catch (NumberFormatException e) { writeLine(out, "err 길이가 숫자가 아님"); return "거절: 길이가 숫자가 아님"; }
        if (n < 0 || n > MAX_BYTES) { writeLine(out, "err 너무 큼"); return "거절: " + n + "바이트"; }
        byte[] b = readExactly(in, n);
        String why = setter.set(new String(b, StandardCharsets.UTF_8));
        writeLine(out, why == null ? "ok" : "err " + why.replace('\n', ' '));
        return why == null ? "넣음 " + n + "바이트" : "넣지 못함 (" + why + ")";
    }

    /** Deck 쪽: 글 하나를 넘긴다. 상주가 넣었으면 null, 아니면 까닭 한 줄 */
    public static String send(InputStream in, OutputStream out, String token, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        if (b.length > MAX_BYTES) return "글이 커서 (" + b.length + "바이트) 문을 쓰지 않음";
        String[] hello = readLine(in).split(" ");
        if (hello.length != 2 || !hello[0].equals(HELLO)) return "상주가 아닌 것이 답함";
        String mine = hex(random(NONCE_BYTES));
        writeLine(out, mine + " " + mac(token, "c" + hello[1]));
        String proof = readLine(in);
        if (!equal(proof, mac(token, "s" + mine))) return "상주를 확인하지 못함 (토큰이 다르거나 다른 것이 포트를 잡음)";
        writeLine(out, String.valueOf(b.length));
        out.write(b);
        out.flush();
        String r = readLine(in);
        if (r.equals("ok")) return null;
        return r.startsWith("err ") ? "상주가 넣지 못함: " + r.substring(4) : "모르는 답";
    }

    /**
     * {@code /proc/net/tcp6}·{@code tcp} 글에서 한 연결의 상대 쪽 소켓의 uid. 상대 쪽 줄은 local 포트가 상대 포트이고 remote 포트가
     * 내 포트인 줄이다 (둘 다 127.0.0.1 이라 포트로 가린다). 없으면 -1
     */
    public static int peerUid(String procNet, int peerPort, int myPort) {
        for (String line : procNet.split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length < 8 || !f[0].endsWith(":")) continue;   // 머리 줄
            try {
                if (port(f[1]) == peerPort && port(f[2]) == myPort) return Integer.parseInt(f[7]);
            } catch (NumberFormatException e) {
                // 모양이 다른 줄은 건너뛴다
            }
        }
        return -1;
    }

    /** {@code 0100007F:1F90} 의 포트 (16진수) */
    private static int port(String addr) {
        int i = addr.lastIndexOf(':');
        if (i < 0) throw new NumberFormatException(addr);
        return Integer.parseInt(addr.substring(i + 1), 16);
    }

    /**
     * 연결 하나의 전체 시한. 읽을 때마다 남은 시간으로 소켓의 읽기 시한을 맞춰, 조금씩 보내며 버티는 쪽도 시한에 끊긴다.
     * 인증 뒤에는 {@link #extend} 로 글을 받을 시간을 준다
     */
    public static final class Deadline {
        private final Socket socket;
        private volatile long end;

        public Deadline(Socket socket, long ms) { this.socket = socket; extend(ms); }

        /** 지금부터 ms 까지로 */
        public void extend(long ms) { end = System.nanoTime() + ms * 1_000_000L; }

        public InputStream in() throws IOException {
            InputStream raw = socket.getInputStream();
            return new InputStream() {
                @Override public int read() throws IOException { arm(); return raw.read(); }
                @Override public int read(byte[] b, int off, int len) throws IOException { arm(); return raw.read(b, off, len); }
            };
        }

        private void arm() throws IOException {
            long left = (end - System.nanoTime()) / 1_000_000L;
            if (left <= 0) throw new SocketTimeoutException("연결 시한을 넘음");
            socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, left));
        }
    }

    // ================= 바탕 =================
    static String mac(String token, String message) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return hex(m.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 없음", e);
        }
    }

    /** 걸린 시간으로 맞는 글자 수가 드러나지 않게 */
    private static boolean equal(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] random(int n) {
        byte[] b = new byte[n];
        new SecureRandom().nextBytes(b);
        return b;
    }

    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 0xf, 16)).append(Character.forDigit(x & 0xf, 16));
        return s.toString();
    }

    private static void writeLine(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** 줄 하나 (\n 앞까지). 상한을 넘거나 끝나면 IOException */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        while (true) {
            int c = in.read();
            if (c < 0) throw new IOException("줄 중간에 끝남");
            if (c == '\n') return b.toString(StandardCharsets.UTF_8.name());
            if (b.size() >= MAX_LINE) throw new IOException("줄이 너무 김");
            b.write(c);
        }
    }

    private static byte[] readExactly(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int got = 0;
        while (got < n) {
            int r = in.read(b, got, n - got);
            if (r < 0) throw new IOException("글 중간에 끝남 (" + got + "/" + n + ")");
            got += r;
        }
        return b;
    }
}
