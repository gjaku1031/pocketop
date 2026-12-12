package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * tar 스트림을 게스트 rootfs 에 푼다 (#230). 폰에서 adb·toybox tar 없이 앱이 직접 풀려고 만든 읽기 전용 tar 리더다
 * (ustar, pax 확장 헤더, GNU 긴 이름). 압축은 부르는 쪽이 푼다 (base 는 GZIPInputStream, 데스크탑 팩은 게스트 zstd 의 출력).
 *
 * Android 앱 데이터 폴더에 맞춘 규칙:
 *  - 하드링크: 앱은 하드링크를 못 만든다 (SELinux). 대상 파일을 가리키는 상대 심링크로 바꾼다.
 *  - 절대 경로 심링크: 커널은 폰의 / 에서 찾으므로 rootfs 안 상대 경로로 바꾼다. 호스트를 그대로 봐야 하는 곳({@link #HOST})은 둔다.
 *    상대 경로라 rootfs 폴더 이름이 바뀌어도(풀 때는 linuxfs.new) 깨지지 않는다.
 *  - 장치 파일·FIFO: 만들 수 없어 건너뛴다 (게스트의 /dev 는 호스트 것을 본다).
 *  - 소유자: 전부 앱 uid 가 된다 (게스트 안에서는 훅이 uid 0 으로 보여 준다). setuid·sticky 비트는 버린다.
 * 파일은 임시 이름으로 쓴 뒤 바꿔 넣어, 도중에 끊겨도 반쯤 쓰인 파일이 제 이름으로 남지 않는다.
 */
public final class TarExtract {
    /** 심링크가 이 아래를 가리키면 호스트(폰)의 것을 보라는 뜻이라 절대 경로로 둔다 (tools/rootfs/prep_rootfs.py 와 같은 목록) */
    @android.annotation.SuppressLint("SdCardPath")   // 폰의 저장소를 여는 경로가 아니라, 게스트 심링크의 대상 문자열과 견주는 목록이다
    static final String[] HOST = {"/proc", "/dev", "/sys", "/sdcard", "/storage", "/data", "/system", "/vendor", "/apex",
            "/system_ext", "/product", "/odm", "/linkerconfig", "/mnt"};
    private static final String TMP = ".deck-tar.tmp";

    /** 항목마다 어디에 풀지 정한다 */
    public interface Rule {
        /** @return 풀 곳 (rootfs 기준 상대 경로, 보통 path 그대로). null 이면 건너뛴다 */
        String map(String path, boolean dir);
    }

    public interface Progress {
        /** 가끔 불린다 (항목 수백 개마다): 지금까지 읽은 tar 바이트와 푼 항목 수 */
        void at(long tarBytes, long entries);
    }

    public static final class Result {
        /** 만든 파일·심링크·폴더 수 */
        public long written;
        /** 이미 있어서 그대로 둔 항목 수 (keepExisting) */
        public long kept;
        /** 규칙이 뺀 항목과 장치 파일 수 */
        public long skipped;
        /** 읽은 tar 바이트 */
        public long tarBytes;
        @Override public String toString() { return Texts.get(R.string.install_extracted, written, kept, skipped); }
    }

    private final InputStream in;
    private final Path root;
    private final boolean keepExisting;
    private final Rule rule;
    private final Progress progress;
    private final Result result = new Result();
    private final byte[] block = new byte[512];
    private final byte[] buf = new byte[1 << 16];
    /** 폴더의 권한·시각은 안의 파일을 다 쓴 뒤에 맞춘다 (쓰는 동안 시각이 바뀌고, 쓰기 권한이 없는 폴더도 있다) */
    private final List<Object[]> dirs = new ArrayList<>();
    /** rootfs 밖으로 새지 않는다고 확인한 폴더 (심링크를 거쳐 밖에 쓰는 tar 를 막는다) */
    private final Set<Path> checked = new HashSet<>();
    private final Path realRoot;

    private TarExtract(InputStream in, File root, boolean keepExisting, Rule rule, Progress progress) throws IOException {
        this.in = in;
        this.root = root.toPath();
        this.keepExisting = keepExisting;
        this.rule = rule;
        this.progress = progress;
        Files.createDirectories(this.root);
        this.realRoot = this.root.toRealPath();
    }

    /**
     * @param keepExisting 참이면 이미 있는 파일·심링크는 덮지 않는다 (데스크탑 팩을 쓰고 있는 rootfs 위에 풀 때).
     *                     거짓이면 덮는다 (새 폴더에 base 를 풀 때)
     * @param rule null 이면 전부 제자리에
     */
    public static Result extract(InputStream tar, File root, boolean keepExisting, Rule rule, Progress progress) throws IOException {
        TarExtract t = new TarExtract(tar, root, keepExisting, rule, progress);
        t.run();
        return t.result;
    }

    private void run() throws IOException {
        String longName = null, longLink = null;
        Map<String, String> pax = new HashMap<>(), global = new HashMap<>();
        long entries = 0;
        boolean ended = false;
        while (readBlock()) {
            if (allZero(block)) { ended = true; break; }   // 끝 표시 (빈 블록 둘)
            checksum();
            char type = (char) (block[156] & 0xff);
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
            if (pax.containsKey("size")) size = Long.parseLong(pax.get("size"));
            long mtime = pax.containsKey("mtime") ? (long) Double.parseDouble(pax.get("mtime")) : number(136, 12);
            int mode = (int) number(100, 8) & 0777;
            longName = null; longLink = null; pax.clear();
            entry(type, name, link, size, mode, mtime);
            if ((++entries & 0xff) == 0 && progress != null) progress.at(result.tarBytes, entries);
        }
        // 끝 표시 없이 끝났으면 잘린 것이다: 압축을 풀어 주던 프로세스(게스트 zstd)가 항목 사이에서 죽어도 다 푼 것으로 보지 않는다
        if (!ended) throw new EOFException("tar 가 끝 표시 없이 끊김");
        // 깊은 폴더부터: 바깥 폴더의 시각을 안쪽 작업이 다시 바꾸지 않게
        for (int i = dirs.size() - 1; i >= 0; i--) {
            Object[] d = dirs.get(i);
            Path p = (Path) d[0];
            try {
                // 폴더에는 늘 소유자 rwx: 0555 로 온 폴더(/proc 등) 안에 나중에 못 쓰게 되면 안 된다
                Files.setPosixFilePermissions(p, perms((Integer) d[1] | 0700));
                Files.setLastModifiedTime(p, FileTime.fromMillis((Long) d[2] * 1000));
            } catch (IOException | UnsupportedOperationException ignored) { }
        }
        if (progress != null) progress.at(result.tarBytes, entries);
    }

    private void entry(char type, String name, String link, long size, int mode, long mtime) throws IOException {
        boolean isDir = type == '5' || (name.endsWith("/") && (type == '0' || type == 0));
        String rel = clean(name);
        String mapped = rel.isEmpty() ? null : rule == null ? rel : rule.map(rel, isDir);
        if (mapped != null) mapped = clean(mapped);
        if (mapped == null || mapped.isEmpty()) {
            if (!rel.isEmpty()) result.skipped++;
            skip(padded(isData(type) ? size : 0));
            return;
        }
        Path dest = root.resolve(mapped);
        if (isDir) {
            Path parent = dest.getParent();
            if (parent != null) safeDir(parent);
            if (Files.isDirectory(dest, LinkOption.NOFOLLOW_LINKS)) {
                if (!keepExisting) dirs.add(new Object[]{dest.toRealPath(), mode, mtime});
            } else if (Files.exists(dest, LinkOption.NOFOLLOW_LINKS)) {
                // 폴더 자리에 다른 것(예: usr-merge 뒤의 심링크 lib -> usr/lib)이 있으면 그것을 따른다
                if (!Files.isDirectory(dest)) throw new IOException("폴더 자리에 파일이 있음: " + mapped);
            } else {
                Files.createDirectory(dest);
                dirs.add(new Object[]{dest.toRealPath(), mode, mtime});   // 윗폴더인 심링크가 나중에 바뀌어도 방금 만든 이 폴더다
                result.written++;
            }
            skip(padded(isData(type) ? size : 0));
            return;
        }
        if (type == '3' || type == '4' || type == '6') {   // 문자·블록 장치, FIFO
            result.skipped++;
            return;
        }
        if (type != '0' && type != 0 && type != '7' && type != '1' && type != '2')
            throw new IOException("모르는 tar 항목 종류 '" + type + "': " + name);
        Path parent = dest.getParent();
        safeDir(parent);
        boolean exists = Files.exists(dest, LinkOption.NOFOLLOW_LINKS);
        if (exists && (keepExisting || Files.isDirectory(dest, LinkOption.NOFOLLOW_LINKS))) {
            // 폴더는 어느 쪽이든 파일로 바꾸지 않는다 (안의 것이 사라진다)
            result.kept++;
            skip(padded(isData(type) ? size : 0));
            return;
        }
        if (type == '2' || type == '1') {
            String target = type == '1' ? relative(root.resolve(clean(link)), parent) : symlinkTarget(link, parent);
            Path tmp = parent.resolve(TMP);
            Files.deleteIfExists(tmp);
            if (exists) checked.clear();   // 확인해 둔 심링크가 다른 곳을 가리키게 될 수 있다
            Files.createSymbolicLink(tmp, tmp.getFileSystem().getPath(target));
            Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            result.written++;
            return;
        }
        Path tmp = parent.resolve(TMP);
        Files.deleteIfExists(tmp);
        try (OutputStream out = Files.newOutputStream(tmp)) {
            long left = size;
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n < 0) throw new EOFException("tar 가 중간에 끊김: " + name);
                out.write(buf, 0, n);
                left -= n;
                result.tarBytes += n;
            }
        }
        skip(padded(size) - size);
        try {
            Files.setPosixFilePermissions(tmp, perms(mode | 0600));
            Files.setLastModifiedTime(tmp, FileTime.fromMillis(mtime * 1000));
        } catch (UnsupportedOperationException ignored) { }
        Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        result.written++;
    }

    /** 내용 블록이 따라오는 종류인가 (링크·폴더·장치는 size 칸이 있어도 내용이 없다) */
    private static boolean isData(char type) { return type == '0' || type == 0 || type == '7'; }

    /** 절대 경로 심링크를 rootfs 안 상대 경로로. 상대 경로와 {@link #HOST} 아래는 그대로 */
    private String symlinkTarget(String target, Path parent) throws IOException {
        if (!target.startsWith("/")) return target;
        for (String h : HOST) if (target.equals(h) || target.startsWith(h + "/")) return target;
        return relative(root.resolve(clean(target)), parent);
    }

    private static String relative(Path target, Path fromDir) {
        String r = fromDir.relativize(target).toString();
        return r.isEmpty() ? "." : r;
    }

    /**
     * 풀 곳의 폴더를 만들고, 심링크를 따라가도 rootfs 안인지 확인한다.
     * (tar 가 밖을 가리키는 심링크를 먼저 만들고 그 아래에 파일을 쓰게 하는 것을 막는다)
     * 윗폴더부터 한 칸씩 한다: 한 번에 만들고 나서 보면 그때는 이미 밖에 빈 폴더가 생겨 있다
     */
    private void safeDir(Path dir) throws IOException {
        if (checked.contains(dir)) return;
        if (!dir.equals(root)) {
            safeDir(dir.getParent());
            if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(dir);
            else if (!Files.isDirectory(dir)) throw new IOException("폴더 자리에 파일이 있음: " + root.relativize(dir));
        }
        if (!dir.toRealPath().startsWith(realRoot)) throw new IOException("rootfs 밖으로 나가는 경로: " + root.relativize(dir));
        checked.add(dir);
    }

    /** "./a/b/" → "a/b". 위로 올라가는 ".." 는 받지 않는다 */
    static String clean(String name) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (String part : name.split("/")) {
            if (part.isEmpty() || part.equals(".")) continue;
            if (part.equals("..")) throw new IOException("tar 항목 이름에 '..': " + name);
            if (sb.length() > 0) sb.append('/');
            sb.append(part);
        }
        return sb.toString();
    }

    private static Set<PosixFilePermission> perms(int mode) {
        Set<PosixFilePermission> s = EnumSet.noneOf(PosixFilePermission.class);
        PosixFilePermission[] all = {PosixFilePermission.OTHERS_EXECUTE, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_READ,
                PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_READ,
                PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_READ};
        for (int i = 0; i < 9; i++) if ((mode & (1 << i)) != 0) s.add(all[i]);
        return s;
    }

    // ---- tar 형식 ----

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
        result.tarBytes += 512;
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
        if (size > (1 << 20)) throw new IOException("tar 확장 헤더가 너무 큼: " + size);
        byte[] data = new byte[(int) padded(size)];
        int got = 0;
        while (got < data.length) {
            int n = in.read(data, got, data.length - got);
            if (n < 0) throw new EOFException("tar 확장 헤더가 중간에 끊김");
            got += n;
        }
        result.tarBytes += got;
        return data;
    }

    private void skip(long n) throws IOException {
        result.tarBytes += n;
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
            if (len <= 0 || p + len > data.length) throw new IOException("pax 헤더 길이가 맞지 않음");
            String rec = new String(data, sp + 1, p + len - sp - 2, StandardCharsets.UTF_8);
            int eq = rec.indexOf('=');
            if (eq > 0) out.put(rec.substring(0, eq), rec.substring(eq + 1));
            p += len;
        }
    }
}
