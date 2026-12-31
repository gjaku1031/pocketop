package io.github.gjaku1031.pocketop.backup;

import java.io.IOException;
import java.io.OutputStream;

/**
 * 게스트의 GNU tar 에 줄 tar 를 쓴다. 이름은 {@link TarItems} 와 같은 바이트의 글이다. 주인은 적지 않는다(0): 푸는 쪽이 {@code ubuntu} 라 쓰이지 않는다.
 * {@link Backup.Writer} 를 쓰지 않는 까닭: 그것은 크기를 8진수 11자리로만 적어 8GiB 부터 틀린다.
 */
final class TarOut {
    private final OutputStream out;

    /** @param out 받을 곳. 닫지 않는다 */
    TarOut(OutputStream out) { this.out = out; }

    /** 머리를 쓴다. size 만큼의 내용은 부른 쪽이 이어 쓰고 {@link #pad} 를 부른다 */
    void head(String name, char type, long size, int mode, long mtime, String link) throws IOException {
        byte[] n = TarItems.raw(name), l = link == null ? new byte[0] : TarItems.raw(link);
        if (n.length > 100) longText('L', n);
        if (l.length > 100) longText('K', l);
        block(n, type, size, mode, mtime, l);
    }

    void pad(long size) throws IOException { out.write(new byte[(int) Backup.pad(size)]); }

    /** 끝 표시 */
    void end() throws IOException {
        out.write(new byte[1024]);
        out.flush();
    }

    private void longText(char type, byte[] text) throws IOException {
        block(TarItems.raw("././@LongLink"), type, text.length + 1, 0644, 0, new byte[0]);
        out.write(text);
        out.write(0);
        pad(text.length + 1);
    }

    private void block(byte[] name, char type, long size, int mode, long mtime, byte[] link) throws IOException {
        byte[] h = new byte[512];
        System.arraycopy(name, 0, h, 0, Math.min(100, name.length));
        number(h, 100, 8, mode);
        number(h, 108, 8, 0);
        number(h, 116, 8, 0);
        number(h, 124, 12, size);
        number(h, 136, 12, mtime);
        java.util.Arrays.fill(h, 148, 156, (byte) ' ');
        h[156] = (byte) type;
        System.arraycopy(link, 0, h, 157, Math.min(100, link.length));
        System.arraycopy(TarItems.raw("ustar  \0"), 0, h, 257, 8);   // GNU 형식
        long sum = 0;
        for (byte b : h) sum += b & 0xff;
        number(h, 148, 7, sum);
        out.write(h);
    }

    /** 8진수로 안 들어가면 GNU 의 이진수 꼴 ({@link Backup#parseNumber} 의 짝) */
    private static void number(byte[] h, int off, int len, long v) {
        if (v >>> 3 * (len - 1) == 0) {
            Backup.Writer.octal(h, off, len, v);
            return;
        }
        for (int i = off + len - 1; i > off; i--, v >>>= 8) h[i] = (byte) v;
        h[off] = (byte) 0x80;
    }
}
