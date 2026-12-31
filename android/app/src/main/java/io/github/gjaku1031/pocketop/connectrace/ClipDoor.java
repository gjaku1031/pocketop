package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.ShellFiles;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 클립보드 문 (ADR-0030 개정): 셸 uid 의 상주가 Pocketop 에게서 글 하나를 받아 {@code com.android.shell} 이름으로 폰 클립보드에 넣는다.
 * 삼성 SystemUI 는 출처가 셸·SystemUI 이고 {@code SUPPRESS_CLIPBOARD_OVERLAY} 가 붙은 클립에만 '복사했어요' 팝업을 띄우지 않는다
 * (폰의 SystemUI.apk 를 읽어 확인, AOSP {@code ClipboardListener.shouldSuppressOverlay} 와 같다). 앱 이름으로는 막을 길이 없다.
 * <p>
 * 문은 127.0.0.1 TCP 이고, 상대의 uid·앱의 서명·시한으로 지킨다 ({@link DoorAuth}, ADR-0074). 서로 확인한 뒤의 말:
 * <ol>
 * <li>Pocketop → {@code <바이트 수>} 줄과 UTF-8 글. 비밀로 표시된 글이면 {@code <바이트 수> secret}. 이 말을 모르는 앞 판의 상주는 거절하고,
 *     Pocketop 은 앱 이름으로 넣는다</li>
 * <li>상주 → {@code ok} 또는 {@code err <까닭>}</li>
 * </ol>
 * 글 대신 {@value #WHO} 한 줄을 보내면 상주는 {@code me <목표Hz> <폴링us> <세대> <APK 경로>} 로 답하고 끝낸다 ({@link #ask}). Pocketop 이 모니터를 꽂을 때
 * 상주가 살아 있고 지금 설정과 같은지 셸(무선 디버깅)에 붙지 않고 보는 길이다. 이 말을 모르는 앞 판의 상주는 {@code err} 로 답해
 * Pocketop 이 예전처럼 셸로 띄운다.
 * <p>
 * {@value #WATCH} 한 줄을 보내면 그 연결은 폰 클립보드 지켜보기가 된다 ({@link ClipWatch}, ADR-0079): 앱이 뒤에 있는 동안 폰에서 복사한 글을 받는다.
 * <p>
 * {@value #QUIT} 한 줄을 보내면 상주는 {@value #BYE} 로 답한 뒤 끝난다 ({@link #quit}, ADR-0030 결정 2). 앱이 무선 디버깅을 스스로 꺼 둔 동안에는
 * 셸로 죽일 수 없어서다. 이 말을 모르는 0.7.1 까지의 상주는 {@code err} 로 답하고 그대로 돈다: Pocketop 은 셸 길로 간다.
 * <p>
 * 받는 일은 이 넷이다: 글을 클립보드에 넣는 것, 제 시작 인자를 알려 주는 것, 부탁한 동안 새로 복사한 글(비밀로 표시된 것은 빼고)을 앱에 알리는 것,
 * 스스로 끝나는 것 말고는 아무것도 하지 않는다. 안드로이드 클래스를 쓰지 않는다 (단위 시험이 스트림으로 돌린다).
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
public final class ClipDoor {
    /** 상주가 문의 포트를 적는 파일 (셸만 쓰는 폴더, 앱이 읽을 수 있게 0644) */
    public static final String PORT_FILE = ShellFiles.AT + "clip.port";
    /** 끝 숫자는 확인 방식이나 말의 꼴을 바꿀 때 올린다 (2: HMAC 토큰 → Keystore 서명, 3: 문 증명을 상주의 제 키로, ADR-0074) */
    static final String HELLO = "POCKETOPCLIP3";
    private static final String SECRET = " secret";
    /** 상주에게 시작 인자를 묻는 줄 */
    static final String WHO = "who";
    private static final String ME = "me ";
    /** 이 연결을 폰 클립보드 지켜보기로 쓰겠다는 줄 */
    static final String WATCH = "watch";
    /** {@link #serve} 의 답: 연결을 닫지 말고 {@link ClipWatch#run} 에 넘긴다 */
    static final String WATCHING = "지켜보기";
    /** 상주에게 끝나라고 하는 줄과 그 답 */
    static final String QUIT = "quit", BYE = "bye";
    /** {@link #serve} 의 답: 답은 이미 보냈다. 연결을 닫고 상주를 끝낸다 */
    static final String QUITTING = "끝내라는 말을 받음";
    /** {@code ClipDescription.EXTRA_IS_SENSITIVE} (안드로이드 13 부터 이름이 있고, 앞 판에서는 아무 뜻이 없다) */
    public static final String SENSITIVE = "android.content.extra.IS_SENSITIVE";
    /** 받는 글의 상한 (UTF-8 바이트). 클립보드 Binder 한도보다 넉넉하다: 넘으면 Pocketop 이 문을 쓰지 않는다 */
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    /** 상주 쪽: 받은 글을 클립보드에 넣는다. 넣었으면 null, 아니면 까닭 */
    public interface Setter {
        /**
         * 받은 글을 폰 클립보드에 넣는다 (상주의 문 스레드).
         *
         * @param text   받은 글 (UTF-8 로 푼 것)
         * @param secret 비밀로 표시된 글이다 (클립보드 미리보기에 내용을 보이지 않게)
         * @return 넣었으면 null, 아니면 까닭 한 줄
         */
        String set(String text, boolean secret);
    }

    private ClipDoor() { }

    /**
     * 상주 쪽: 연결 하나를 끝까지. 서명이 맞지 않거나 형식이 틀리면 글을 받지 않고 끝낸다.
     *
     * @param in     붙은 소켓에서 읽는 쪽 (시한을 건 것)
     * @param out    붙은 소켓에 쓰는 쪽
     * @param door   앱의 공개 키와 상주의 제 키
     * @param port   이 문이 듣는 포트
     * @param about  {@value #WHO} 에 답할 제 시작 인자 ({@link #describe})
     * @param setter 받은 글을 클립보드에 넣는 쪽
     * @param authed 서로 확인한 뒤에 부른다 (글을 받는 동안 시한을 늘린다)
     * @return 결과 한 줄 (로그용, 글 내용 없음). {@link #WATCHING} 이면 연결은 아직 끝나지 않았다: 부른 쪽이 {@link ClipWatch#run} 에 넘긴다.
     *         {@link #QUITTING} 이면 부른 쪽이 상주를 끝낸다
     * @throws IOException 읽거나 쓰지 못했다 (끊김, 시한 넘김, 글이 말한 길이보다 짧음)
     */
    public static String serve(InputStream in, OutputStream out, DoorAuth.Door door, int port, String about, Setter setter, Runnable authed)
            throws IOException {
        DoorAuth.Refusal no = DoorAuth.serve(in, out, door, HELLO, "", port);
        if (no == DoorAuth.Refusal.PROOF) return "거절: 앱의 서명이 아님";
        if (no != null) return "거절: 형식이 틀림";
        authed.run();
        int n;
        String size = DoorAuth.readLine(in);
        if (size.equals(WHO)) { DoorAuth.writeLine(out, ME + about); return "물음에 답함"; }
        if (size.equals(WATCH)) return WATCHING;
        if (size.equals(QUIT)) { DoorAuth.writeLine(out, BYE); return QUITTING; }
        boolean secret = size.endsWith(SECRET);
        try { n = Integer.parseInt(secret ? size.substring(0, size.length() - SECRET.length()) : size); }
        catch (NumberFormatException e) { DoorAuth.writeLine(out, "err 길이가 숫자가 아님"); return "거절: 길이가 숫자가 아님"; }
        if (n < 0 || n > MAX_BYTES) { DoorAuth.writeLine(out, "err 너무 큼"); return "거절: " + n + "바이트"; }
        byte[] b = readExactly(in, n);
        String why = setter.set(new String(b, StandardCharsets.UTF_8), secret);
        DoorAuth.writeLine(out, why == null ? "ok" : "err " + why.replace('\n', ' '));
        return why == null ? "넣음 " + (secret ? "(비밀)" : n + "바이트") : "넣지 못함 (" + why + ")";
    }

    /**
     * Pocketop 쪽: 글 하나를 넘긴다.
     *
     * @param in     상주에 붙은 소켓에서 읽는 쪽
     * @param out    상주에 붙은 소켓에 쓰는 쪽
     * @param app    앱의 서명 키와 상주의 공개 키
     * @param port   붙은 포트
     * @param text   넘길 글 (UTF-8 로 {@value #MAX_BYTES} 바이트까지, 넘으면 보내지 않고 까닭을 돌려준다)
     * @param secret 비밀로 표시된 글이다 (비밀번호 관리자에서 복사한 것 등)
     * @return 상주가 넣었으면 null, 아니면 까닭 한 줄
     * @throws IOException 읽거나 쓰지 못했다
     */
    public static String send(InputStream in, OutputStream out, DoorAuth.App app, int port, String text, boolean secret) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        if (b.length > MAX_BYTES) return "글이 커서 (" + b.length + "바이트) 문을 쓰지 않음";
        DoorAuth.Refusal no = DoorAuth.join(in, out, app, HELLO, "", port);
        if (no == DoorAuth.Refusal.NOT_DOOR) return "상주가 아닌 것이 답함 (앞 판의 상주일 수 있다)";
        if (no == DoorAuth.Refusal.NO_KEY) return "앱의 서명 키를 쓰지 못함";
        if (no != null) return "상주를 확인하지 못함 (다른 것이 포트를 잡았거나 키가 다름)";
        DoorAuth.writeLine(out, b.length + (secret ? SECRET : ""));
        out.write(b);
        out.flush();
        String r = DoorAuth.readLine(in);
        if (r.equals("ok")) return null;
        return r.startsWith("err ") ? "상주가 넣지 못함: " + r.substring(4) : "모르는 답";
    }

    /**
     * Pocketop 쪽: 상주에게 시작 인자를 묻는다. 확인이 안 되거나(서명을 받지 않았다, 다른 것이 포트를 잡았다) 앞 판이면 null.
     *
     * @param in   상주에 붙은 소켓에서 읽는 쪽
     * @param out  상주에 붙은 소켓에 쓰는 쪽
     * @param app  앱의 서명 키와 상주의 공개 키
     * @param port 붙은 포트
     * @return {@link #describe} 의 글 또는 null
     * @throws IOException 읽거나 쓰지 못했다
     */
    public static String ask(InputStream in, OutputStream out, DoorAuth.App app, int port) throws IOException {
        if (DoorAuth.join(in, out, app, HELLO, "", port) != null) return null;
        DoorAuth.writeLine(out, WHO);
        String r = DoorAuth.readLine(in);
        return r.startsWith(ME) ? r.substring(ME.length()) : null;
    }

    /**
     * Pocketop 쪽: 127.0.0.1 의 그 포트에 붙어 상주에게 끝나라고 한다. 무선 디버깅이 꺼져 있어도 된다. 막히며 돈다 (뒷 스레드에서만).
     *
     * @param port 상주가 {@link #PORT_FILE} 에 적은 포트 (못 읽었으면 -1)
     * @param app  앱의 서명 키와 상주의 공개 키
     * @return 상주가 끝난다고 답했으면 null, 아니면 까닭 한 줄 (로그용): 부른 쪽은 셸로 내린다
     */
    public static String quit(int port, DoorAuth.App app) {
        if (port <= 0) return "포트 파일 없음";
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port), ASK_CONNECT_MS);
            s.setSoTimeout(ASK_READ_MS);
            DoorAuth.Refusal no = DoorAuth.join(s.getInputStream(), s.getOutputStream(), app, HELLO, "", port);
            if (no != null) return "상주를 확인하지 못함 (" + no + ")";
            DoorAuth.writeLine(s.getOutputStream(), QUIT);
            return DoorAuth.readLine(s.getInputStream()).equals(BYE) ? null : "끝내라는 말을 모르는 앞 판의 상주";
        } catch (java.net.ConnectException e) {
            return "듣는 상주 없음";
        } catch (IOException | RuntimeException e) {
            return "답을 받지 못함";
        }
    }

    /** 앱 쪽: 지켜보는 동안 오는 것. {@link #watch} 를 부른 스레드에서 온다 */
    public interface Heard {
        /** 상주가 듣기 시작했다: 이제부터는 언제 올지 모르니 읽기 시한을 푼다 */
        void ready() throws IOException;

        /**
         * 폰 클립보드의 글 (시작할 때의 글과, 바뀔 때마다 새 글).
         *
         * @param text 글 (UTF-8 로 {@value #MAX_BYTES} 바이트까지)
         */
        void text(String text);

        /**
         * 글을 보내지 않았다.
         *
         * @param why 까닭
         */
        void skipped(Skip why);
    }

    /** 상주가 글을 보내지 않은 까닭 */
    public enum Skip {
        /** 복사한 앱이 비밀로 표시했다 */
        SECRET,
        /** 글이 {@value #MAX_BYTES} 바이트를 넘는다 */
        BIG,
        /** 상주에게는 클립보드가 비어 보인다: 정말 비었거나, 안드로이드가 셸에 읽히지 않는다 */
        NONE
    }

    /**
     * 지켜보기가 끝난 까닭.
     *
     * @param refused 상주는 살아 있는데 안드로이드가 클립보드를 읽히지 않았다 (거짓이면 상주에 닿지 못했거나 끊겼다)
     * @param why     로그 한 줄 (글 내용 없음)
     */
    public record WatchEnd(boolean refused, String why) { }

    /**
     * 앱 쪽: 이 연결로 폰 클립보드를 지켜본다. 상주나 앱이 끊을 때까지 막힌다 (뒷 스레드에서만).
     *
     * @param in    상주에 붙은 소켓에서 읽는 쪽
     * @param out   상주에 붙은 소켓에 쓰는 쪽
     * @param app   앱의 서명 키와 상주의 공개 키
     * @param port  붙은 포트
     * @param heard 온 것을 받을 쪽
     * @return 끝난 까닭
     * @throws IOException 읽거나 쓰지 못했다 (끊김)
     */
    public static WatchEnd watch(InputStream in, OutputStream out, DoorAuth.App app, int port, Heard heard) throws IOException {
        DoorAuth.Refusal no = DoorAuth.join(in, out, app, HELLO, "", port);
        if (no != null) return new WatchEnd(false, no == DoorAuth.Refusal.NO_KEY ? "앱의 서명 키를 쓰지 못함" : "상주를 확인하지 못함 (앞 판의 상주일 수 있다)");
        DoorAuth.writeLine(out, WATCH);
        String first = DoorAuth.readLine(in);
        if (!first.equals(ClipWatch.READY)) return new WatchEnd(first.startsWith(ClipWatch.DENIED), "상주가 지켜보지 못함: " + first);
        heard.ready();
        while (true) {
            String r = DoorAuth.readLine(in);
            if (r.startsWith(ClipWatch.TEXT)) {
                int n;
                try { n = Integer.parseInt(r.substring(ClipWatch.TEXT.length())); }
                catch (NumberFormatException e) { return new WatchEnd(false, "모르는 답"); }
                if (n < 0 || n > MAX_BYTES) return new WatchEnd(false, "답이 너무 큼");
                heard.text(new String(readExactly(in, n), StandardCharsets.UTF_8));
            } else if (r.startsWith(ClipWatch.SKIP)) heard.skipped(r.endsWith(ClipWatch.SECRET) ? Skip.SECRET : r.endsWith(ClipWatch.BIG) ? Skip.BIG : Skip.NONE);
            else return new WatchEnd(r.startsWith(ClipWatch.DENIED), "상주가 읽지 못함: " + r);
        }
    }

    /** 문에 붙기·답 기다리기 상한: 상주가 살아 있으면 루프백이라 곧 답한다. 넘으면 셸 길로 간다 */
    static final int ASK_CONNECT_MS = 500, ASK_READ_MS = 2_000;

    /**
     * Pocketop 쪽: 127.0.0.1 의 그 포트에 붙어 {@link #ask} 한다. 막히며 돈다 (뒷 스레드에서만).
     *
     * @param port  상주가 {@link #PORT_FILE} 에 적은 포트 (못 읽었으면 -1)
     * @param app  앱의 서명 키와 상주의 공개 키
     * @return 상주의 답, 또는 null (포트를 모름, 아무도 듣지 않음, 확인 안 됨, 앞 판의 상주, 시한 넘김)
     */
    public static String ask(int port, DoorAuth.App app) {
        if (port <= 0) return null;
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(), port), ASK_CONNECT_MS);
            s.setSoTimeout(ASK_READ_MS);
            return ask(s.getInputStream(), s.getOutputStream(), app, port);
        } catch (IOException | RuntimeException e) {
            // 상주가 죽어 포트가 닫혔다(ConnectException) 등: 셸 길로 간다
            return null;
        }
    }

    /**
     * {@link #ask} 의 답이 띄우려는 상주와 같은가: 같으면 셸로 다시 띄울 까닭이 없다 (띄워도 새것이 물러난다, {@link Residents}).
     *
     * @param about  상주의 답 (null 이면 아니다)
     * @param hz     띄우려는 목표 주사율
     * @param pollUs 띄우려는 폴링 간격 (µs)
     * @param epoch  물러난 모니터 기억의 지금 세대 (올렸으면 새 상주가 기억을 지운다, ADR-0075)
     * @param apk    지금 Pocketop APK 경로 (업데이트하면 바뀐다: 옛 코드의 상주는 갈아 치운다)
     * @return 같다
     */
    public static boolean same(String about, int hz, int pollUs, int epoch, String apk) {
        return about != null && about.equals(describe(hz, pollUs, epoch, apk));
    }

    /**
     * 상주가 {@value #WHO} 에 답할 글.
     *
     * @param hz     목표 주사율
     * @param pollUs 폴링 간격 (µs)
     * @param epoch  물러난 모니터 기억의 세대
     * @param apk    APK 경로
     * @return {@code <목표Hz> <폴링us> <세대> <APK 경로>}
     */
    public static String describe(int hz, int pollUs, int epoch, String apk) { return hz + " " + pollUs + " " + epoch + " " + apk; }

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
