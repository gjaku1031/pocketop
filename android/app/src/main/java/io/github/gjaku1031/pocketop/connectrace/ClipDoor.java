package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 클립보드 문 (#407, ADR-0030 개정): 셸 uid 의 상주가 Pocketop 에게서 글 하나를 받아 {@code com.android.shell} 이름으로 폰 클립보드에 넣는다.
 * 삼성 SystemUI 는 출처가 셸·SystemUI 이고 {@code SUPPRESS_CLIPBOARD_OVERLAY} 가 붙은 클립에만 '복사했어요' 팝업을 띄우지 않는다
 * (폰의 SystemUI.apk 를 읽어 확인, AOSP {@code ClipboardListener.shouldSuppressOverlay} 와 같다). 앱 이름으로는 막을 길이 없다.
 * <p>
 * 문은 127.0.0.1 TCP 이고, 상대의 uid·토큰·시한으로 지킨다 ({@link DoorAuth}). 서로 확인한 뒤의 말:
 * <ol>
 * <li>Pocketop → {@code <바이트 수>} 줄과 UTF-8 글. 비밀로 표시된 글이면 {@code <바이트 수> secret} (#160). 이 말을 모르는 앞 판의 상주는 거절하고,
 *     Pocketop 은 앱 이름으로 넣는다</li>
 * <li>상주 → {@code ok} 또는 {@code err <까닭>}</li>
 * </ol>
 * <p>
 * 받는 일은 이것 하나다: 글을 클립보드에 넣는 것 말고는 아무것도 하지 않는다. 안드로이드 클래스를 쓰지 않는다 (단위 시험이 스트림으로 돌린다).
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
public final class ClipDoor {
    /** 상주가 문의 포트를 적는 파일 (셸만 쓰는 폴더, 앱이 읽을 수 있게 0644) */
    public static final String PORT_FILE = "/data/local/tmp/pocketop-clip.port";
    static final String HELLO = "POCKETOPCLIP1";
    private static final String SECRET = " secret";
    /** {@code ClipDescription.EXTRA_IS_SENSITIVE} (안드로이드 13 부터 이름이 있고, 앞 판에서는 아무 뜻이 없다) */
    public static final String SENSITIVE = "android.content.extra.IS_SENSITIVE";
    /** 받는 글의 상한 (UTF-8 바이트). 클립보드 Binder 한도보다 넉넉하다: 넘으면 Pocketop 이 문을 쓰지 않는다 */
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    /** 상주 쪽: 받은 글을 클립보드에 넣는다. 넣었으면 null, 아니면 까닭 */
    public interface Setter { String set(String text, boolean secret); }

    private ClipDoor() { }

    /**
     * 상주 쪽: 연결 하나를 끝까지. 결과 한 줄 (로그용, 글 내용 없음).
     * 토큰이 맞지 않거나 형식이 틀리면 글을 받지 않고 끝낸다
     */
    public static String serve(InputStream in, OutputStream out, String token, Setter setter, Runnable authed) throws IOException {
        DoorAuth.Refusal no = DoorAuth.serve(in, out, token, HELLO, "");
        if (no == DoorAuth.Refusal.TOKEN) return "거절: 토큰이 맞지 않음";
        if (no != null) return "거절: 형식이 틀림";
        authed.run();
        int n;
        String size = DoorAuth.readLine(in);
        boolean secret = size.endsWith(SECRET);
        try { n = Integer.parseInt(secret ? size.substring(0, size.length() - SECRET.length()) : size); }
        catch (NumberFormatException e) { DoorAuth.writeLine(out, "err 길이가 숫자가 아님"); return "거절: 길이가 숫자가 아님"; }
        if (n < 0 || n > MAX_BYTES) { DoorAuth.writeLine(out, "err 너무 큼"); return "거절: " + n + "바이트"; }
        byte[] b = readExactly(in, n);
        String why = setter.set(new String(b, StandardCharsets.UTF_8), secret);
        DoorAuth.writeLine(out, why == null ? "ok" : "err " + why.replace('\n', ' '));
        return why == null ? "넣음 " + n + "바이트" : "넣지 못함 (" + why + ")";
    }

    /** Pocketop 쪽: 글 하나를 넘긴다. 상주가 넣었으면 null, 아니면 까닭 한 줄 */
    public static String send(InputStream in, OutputStream out, String token, String text, boolean secret) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        if (b.length > MAX_BYTES) return "글이 커서 (" + b.length + "바이트) 문을 쓰지 않음";
        DoorAuth.Refusal no = DoorAuth.join(in, out, token, HELLO, "");
        if (no == DoorAuth.Refusal.NOT_DOOR) return "상주가 아닌 것이 답함";
        if (no != null) return "상주를 확인하지 못함 (토큰이 다르거나 다른 것이 포트를 잡음)";
        DoorAuth.writeLine(out, b.length + (secret ? SECRET : ""));
        out.write(b);
        out.flush();
        String r = DoorAuth.readLine(in);
        if (r.equals("ok")) return null;
        return r.startsWith("err ") ? "상주가 넣지 못함: " + r.substring(4) : "모르는 답";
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
