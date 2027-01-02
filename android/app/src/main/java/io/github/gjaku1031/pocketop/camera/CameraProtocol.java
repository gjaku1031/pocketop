package io.github.gjaku1031.pocketop.camera;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * 게스트의 카메라와 앱 사이 소켓 규약의 글·머리. {@link CameraFeed} 가 쓴다. 게스트 쪽은 데몬 {@code pocketop-camera}(vm/session/camera)다.
 * 요청 줄은 {@code sizes}·{@code stream W H <프로그램>}·{@code off}, 답은 머리뿐이다 (docs/avf/PROTOCOL.md "카메라").
 * 프레임 머리 16바이트(작은 끝): 표시 "DCAM", 가로, 세로, 크기 (0 = 스트림 끝).
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class CameraProtocol {
    private CameraProtocol() { }

    /** 머리의 표시 "DCAM" (작은 끝으로 읽은 값) */
    static final int MAGIC = 0x4d414344;
    /** 머리 길이 */
    static final int HEAD = 16;
    /** 요청 줄의 최대 길이: 넘으면 망가진 연결로 본다 */
    static final int MAX_LINE = 128;

    /** 프레임 머리 (size 0 = 스트림 끝) */
    static byte[] head(int w, int h, int size) {
        return ByteBuffer.allocate(HEAD).order(ByteOrder.LITTLE_ENDIAN).putInt(MAGIC).putInt(w).putInt(h).putInt(size).array();
    }

    /** 스트림 끝 머리 */
    static byte[] endHead(int w, int h) { return head(w, h, 0); }

    /** 요청 줄 하나 (앞뒤 공백 없이). 연결 끝이면 null, {@value #MAX_LINE} 바이트를 넘으면 IOException */
    static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            b.write(c);
            if (b.size() > MAX_LINE) throw new IOException("요청 줄이 너무 김");
        }
        if (c < 0 && b.size() == 0) return null;
        return new String(b.toByteArray(), StandardCharsets.UTF_8).trim();
    }

    /**
     * 카메라를 데몬이 말한 크기로 찍어 달라는 요청.
     *
     * @param w       가로
     * @param h       세로
     * @param program 찍는 프로그램 (비면 "?")
     */
    record Stream(int w, int h, String program) { }

    /** {@code stream <가로> <세로> <프로그램>} 줄이면 그 요청, 아니면 null. 크기는 앱이 알리는 둘(1280x720, 720x1280)만 받는다 */
    static Stream stream(String line) {
        if (!line.startsWith("stream ")) return null;
        String[] p = line.split(" ", 4);
        String size = p.length < 3 ? "" : p[1] + "x" + p[2];
        boolean wide = size.equals("1280x720");
        if (!wide && !size.equals("720x1280")) return null;
        return new Stream(wide ? 1280 : 720, wide ? 720 : 1280, program(p.length < 4 ? "" : p[3]));
    }

    /** 머리줄에 보이는 프로그램 이름의 한도. 리눅스의 프로세스 이름(15글자)보다 길다 */
    private static final int MAX_PROGRAM = 24;

    /**
     * 게스트가 말한 이름에서 보여도 되는 것만. 게스트의 아무 프로그램이나 제 이름을 바꿀 수 있어 믿을 수 없는 글이다: 폰의 머리줄에 보이기만
     * 하고 이것으로 허용을 가르지 않는다.
     */
    private static String program(String s) {
        StringBuilder b = new StringBuilder();
        s.trim().codePoints().filter(c -> Character.isLetterOrDigit(c) || " ._+-:/()".indexOf(c) >= 0).limit(MAX_PROGRAM).forEach(b::appendCodePoint);
        String p = b.toString().trim();
        return p.isEmpty() ? "?" : p;
    }
}
