package io.github.gjaku1031.pocketop.guest;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * tar 스트림을 항목 하나씩 읽는다 (ustar, pax 확장 헤더, GNU 긴 이름). 압축은 부르는 쪽이 푼다.
 * 여기는 형식만 안다: 어디에 무엇으로 쓸지는 쓰는 쪽이 정한다 (우분투는 {@link TarExtract}, 확장 묶음은 extension/BundleArchive).
 * 헤더의 체크섬이 틀리거나 끝 표시(빈 블록) 없이 끝나면 예외다: 잘린 tar 를 다 읽은 것으로 보지 않는다.
 */
public final class TarReader {
    /** 항목 하나. 내용은 {@link #read} 로 읽는다 (안 읽은 것은 {@link #next} 가 건너뛴다) */
    public static final class Entry {
        /** tar 의 종류 글자: '0' 파일, '1' 하드링크, '2' 심링크, '5' 폴더 … */
        public final char type;
        /** tar 에 적힌 그대로 (앞의 "./", 폴더 끝의 "/" 도) */
        public final String name, link;
        /** 따라오는 내용의 바이트 수. 링크·폴더·장치는 0 */
        public final long size;
        /** 권한 9 비트 */
        public final int mode;
        /** 초 */
        public final long mtime;

        Entry(char type, String name, String link, long size, int mode, long mtime) {
            this.type = type;
            this.name = name;
            this.link = link;
            this.size = size;
            this.mode = mode;
            this.mtime = mtime;
        }

        /**
         * 폴더 항목인지 (옛 tar 는 보통 파일 종류에 '/' 로 끝나는 이름으로 적는다).
         *
         * @return 폴더면 true
         */
        public boolean isDir() { return type == '5' || (type == '0' && name.endsWith("/")); }
        /**
         * 내용이 따라오는 보통 파일인지.
         *
         * @return 보통 파일이면 true
         */
        public boolean isFile() { return (type == '0' || type == '7') && !isDir(); }
    }

    private final InputStream in;
    private final byte[] block = new byte[512];
    private final byte[] buf = new byte[1 << 16];
    private final Map<String, String> global = new HashMap<>();
    /** 지금 항목의 남은 내용과, 그 뒤 512 배수까지의 채움 */
    private long left, pad;
    private long bytes;

    /**
     * 흐름을 쥔다. 닫는 것은 부른 쪽이다.
     *
     * @param in 압축을 푼 tar 흐름
     */
    public TarReader(InputStream in) { this.in = in; }

    /**
     * 지금까지 읽은 tar 바이트 (진행률용).
     *
     * @return 바이트
     */
    public long bytes() { return bytes; }

    /**
     * 다음 항목으로 간다. 지금 항목의 읽지 않은 내용은 건너뛴다. GNU 긴 이름과 pax 헤더를 풀어 담는다.
     *
     * @return 다음 항목. 끝 표시를 만났으면 null
     * @throws IOException 헤더가 틀렸거나 끝 표시 없이 끊겼다
     */
    public Entry next() throws IOException {
        skip(left + pad);
        left = 0;
        pad = 0;
        String longName = null, longLink = null;
        Map<String, String> pax = new HashMap<>();
        while (readBlock()) {
            if (allZero(block)) return null;   // 끝 표시 (빈 블록 둘)
            checksum();
            char type = (char) (block[156] & 0xff);
            if (type == 0) type = '0';   // 옛 tar 의 보통 파일
            long size = number(124, 12);
            if (type == 'L' || type == 'K') {   // GNU 긴 이름·긴 링크 대상: 내용이 다음 항목의 것
                String v = cstring(readData(size), 0, (int) size);
                if (type == 'L') longName = v; else longLink = v;
                continue;
            }
            if (type == 'x' || type == 'g') {   // pax 확장 헤더: x 는 다음 항목, g 는 이후 전부
                parsePax(readData(size), type == 'x' ? pax : global);
                continue;
            }
            String name = longName != null ? longName : pax.containsKey("path") ? pax.get("path")
                    : global.containsKey("path") ? global.get("path") : headerName();
            String link = longLink != null ? longLink : pax.containsKey("linkpath") ? pax.get("linkpath") : cstring(block, 157, 100);
            long mtime = number(136, 12);
            try {
                if (pax.containsKey("size")) size = Long.parseLong(pax.get("size"));
                if (pax.containsKey("mtime")) mtime = (long) Double.parseDouble(pax.get("mtime"));
            } catch (NumberFormatException e) {
                throw new IOException("pax 헤더의 크기나 때가 수가 아님: " + name, e);
            }
            // 512 배수로 올리면 넘치는 크기도: 넘쳐서 음수가 되면 내용을 건너뛰지 않고 지나간다
            if (size < 0 || padded(size) < 0) throw new IOException("tar 항목의 크기가 맞지 않음: " + name);
            // 내용 블록이 따라오는 종류만 (링크·폴더·장치는 size 칸이 있어도 내용이 없다)
            left = type == '0' || type == '7' ? size : 0;
            pad = padded(left) - left;
            return new Entry(type, name, link, left, (int) number(100, 8) & 0777, mtime);
        }
        // 압축을 풀어 주던 프로세스(게스트 zstd)가 항목 사이에서 죽어도, 받다가 끊겨도 다 읽은 것으로 보지 않는다
        throw new EOFException("tar 가 끝 표시 없이 끊김");
    }

    /**
     * 지금 항목의 내용을 읽는다.
     *
     * @param b   담을 곳
     * @param off b 안에서 담기 시작할 곳
     * @param len 많아야 이만큼
     * @return 읽은 바이트 수. 항목의 내용을 다 읽었으면 -1
     * @throws IOException 내용 중간에 끊겼다
     */
    public int read(byte[] b, int off, int len) throws IOException {
        if (left == 0) return -1;
        int n = in.read(b, off, (int) Math.min(len, left));
        if (n < 0) throw new EOFException("tar 가 중간에 끊김");
        left -= n;
        bytes += n;
        return n;
    }

    private boolean readBlock() throws IOException {
        int got = 0;
        while (got < 512) {
            int n = in.read(block, got, 512 - got);
            if (n < 0) {
                if (got == 0) return false;
                throw new EOFException("tar 헤더가 중간에 끊김");
            }
            got += n;
        }
        bytes += 512;
        return true;
    }

    private static boolean allZero(byte[] b) {
        for (byte x : b) if (x != 0) return false;
        return true;
    }

    /** 헤더가 깨졌으면(압축이 덜 풀렸거나 tar 가 아님) 엉뚱한 곳에 쓰기 전에 멈춘다 */
    private void checksum() throws IOException {
        long want = number(148, 8), sum = 0;
        for (int i = 0; i < 512; i++) sum += (i >= 148 && i < 156) ? ' ' : (block[i] & 0xff);
        if (sum != want) throw new IOException("tar 헤더 체크섬이 맞지 않음");
    }

    /** 8진수 글자, 또는 첫 비트가 서 있으면 2진수 (GNU, 8 GB 넘는 크기) */
    private long number(int off, int len) {
        if ((block[off] & 0x80) != 0) {
            long v = block[off] & 0x7f;
            for (int i = 1; i < len; i++) v = (v << 8) | (block[off + i] & 0xff);
            return v;
        }
        int i = off, end = off + len;
        while (i < end && block[i] == ' ') i++;   // 앞을 빈칸으로 채운 tar 도 있다
        long v = 0;
        for (; i < end; i++) {
            int c = block[i] & 0xff;
            if (c < '0' || c > '7') break;   // 끝은 NUL 이나 빈칸
            v = (v << 3) | (c - '0');
        }
        return v;
    }

    private String headerName() {
        String name = cstring(block, 0, 100);
        boolean ustar = block[257] == 'u' && block[258] == 's' && block[259] == 't' && block[260] == 'a' && block[261] == 'r';
        String prefix = ustar ? cstring(block, 345, 155) : "";
        return prefix.isEmpty() ? name : prefix + "/" + name;
    }

    private static String cstring(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8);
    }

    private static long padded(long size) { return (size + 511) & ~511L; }

    private byte[] readData(long size) throws IOException {
        if (size < 0 || size > (1 << 20)) throw new IOException("tar 확장 헤더가 너무 큼: " + size);
        byte[] data = new byte[(int) padded(size)];
        int got = 0;
        while (got < data.length) {
            int n = in.read(data, got, data.length - got);
            if (n < 0) throw new EOFException("tar 확장 헤더가 중간에 끊김");
            got += n;
        }
        bytes += got;
        return data;
    }

    private void skip(long n) throws IOException {
        bytes += n;
        while (n > 0) {
            int r = in.read(buf, 0, (int) Math.min(buf.length, n));
            if (r < 0) throw new EOFException("tar 가 중간에 끊김");
            n -= r;
        }
    }

    /** pax 기록: "길이 키=값\n" 이 이어진다. 길이는 그 기록 전체(길이 글자 포함)의 바이트 수 */
    private static void parsePax(byte[] data, Map<String, String> out) throws IOException {
        int p = 0;
        while (p < data.length && data[p] != 0) {
            int sp = p;
            while (sp < data.length && data[sp] != ' ') sp++;
            if (sp >= data.length) break;
            int len;
            try {
                len = Integer.parseInt(new String(data, p, sp - p, StandardCharsets.US_ASCII));
            } catch (NumberFormatException e) {
                throw new IOException("pax 헤더를 읽지 못함");
            }
            if (len <= 0 || p + len > data.length || p + len - sp - 2 < 0) throw new IOException("pax 헤더 길이가 맞지 않음");
            String rec = new String(data, sp + 1, p + len - sp - 2, StandardCharsets.UTF_8);
            int eq = rec.indexOf('=');
            if (eq > 0) out.put(rec.substring(0, eq), rec.substring(eq + 1));
            p += len;
        }
    }
}
