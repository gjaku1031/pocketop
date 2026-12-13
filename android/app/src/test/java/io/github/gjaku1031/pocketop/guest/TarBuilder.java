package io.github.gjaku1031.pocketop.guest;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 시험용 tar 만들기 (ustar). TarReader 가 읽는 종류를 손으로 짓는다 (TarExtract·extension/BundleArchive 시험도 쓴다) */
public final class TarBuilder {
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    public TarBuilder dir(String name, int mode) { return entry(name, '5', mode, "", new byte[0]); }
    public TarBuilder file(String name, int mode, String content) { return entry(name, '0', mode, "", content.getBytes(StandardCharsets.UTF_8)); }
    public TarBuilder symlink(String name, String target) { return entry(name, '2', 0777, target, new byte[0]); }
    public TarBuilder hardlink(String name, String target) { return entry(name, '1', 0644, target, new byte[0]); }
    public TarBuilder device(String name) { return entry(name, '3', 0600, "", new byte[0]); }

    /** GNU 긴 이름: 'L' 항목의 내용이 다음 항목의 이름 */
    public TarBuilder gnuLongName(String longName) {
        return entry("././@LongLink", 'L', 0, "", (longName + "\0").getBytes(StandardCharsets.UTF_8));
    }

    /** pax 확장 헤더: 'x' 항목의 기록이 다음 항목에 적용된다 */
    public TarBuilder pax(String key, String value) {
        String body = " " + key + "=" + value + "\n";
        int len = body.length() + 1;
        while (String.valueOf(len).length() + body.getBytes(StandardCharsets.UTF_8).length != len) len = String.valueOf(len).length() + body.getBytes(StandardCharsets.UTF_8).length;
        return entry("PaxHeaders/x", 'x', 0644, "", (len + body).getBytes(StandardCharsets.UTF_8));
    }

    public TarBuilder entry(String name, char type, int mode, String link, byte[] data) {
        byte[] h = new byte[512];
        put(h, 0, name, 100);
        put(h, 100, String.format("%07o", mode), 8);
        put(h, 108, "0000000", 8);
        put(h, 116, "0000000", 8);
        put(h, 124, String.format("%011o", data.length), 12);
        put(h, 136, String.format("%011o", 1_700_000_000L), 12);
        h[156] = (byte) type;
        put(h, 157, link, 100);
        put(h, 257, "ustar", 6);
        put(h, 263, "00", 2);
        for (int i = 148; i < 156; i++) h[i] = ' ';
        long sum = 0;
        for (byte b : h) sum += b & 0xff;
        put(h, 148, String.format("%06o", sum), 7);
        h[155] = ' ';
        out.write(h, 0, 512);
        out.write(data, 0, data.length);
        int pad = (512 - data.length % 512) % 512;
        out.write(new byte[pad], 0, pad);
        return this;
    }

    private static void put(byte[] h, int off, String s, int max) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(b, 0, h, off, Math.min(b.length, max));
    }

    public byte[] bytes() {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] body = out.toByteArray();
        all.write(body, 0, body.length);
        all.write(new byte[1024], 0, 1024);   // 끝 표시
        return all.toByteArray();
    }

    public InputStream stream() { return new ByteArrayInputStream(bytes()); }
}
