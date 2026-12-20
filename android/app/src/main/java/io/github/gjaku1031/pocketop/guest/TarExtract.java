package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * tar 스트림을 게스트 rootfs 에 푼다. 폰에서 adb·toybox tar 없이 앱이 직접 푼다. 형식은 {@link TarReader} 가 읽는다.
 * 압축은 부르는 쪽이 푼다 (base 는 GZIPInputStream, 데스크탑 팩은 게스트 zstd 의 출력).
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
    public static final String[] HOST = {"/proc", "/dev", "/sys", "/sdcard", "/storage", "/data", "/system", "/vendor", "/apex",
            "/system_ext", "/product", "/odm", "/linkerconfig", "/mnt"};
    private static final String TMP = ".pocketop-tar.tmp";

    /** 항목마다 어디에 풀지 정한다 */
    public interface Rule {
        /**
         * 항목 하나를 풀 곳을 정한다.
         *
         * @param path tar 안의 경로 (정리한 상대 경로)
         * @param dir  폴더 항목이면 true
         * @return 풀 곳 (rootfs 기준 상대 경로, 보통 path 그대로). null 이면 건너뛴다
         */
        String map(String path, boolean dir);
    }

    /** 푸는 양을 듣는 쪽 (설치 진행률) */
    public interface Progress {
        /**
         * 가끔 불린다 (항목 수백 개마다). 푸는 스레드에서.
         *
         * @param tarBytes 지금까지 읽은 tar 바이트
         * @param entries  지금까지 본 항목 수
         */
        void at(long tarBytes, long entries);
    }

    /** 푼 결과의 수들 (설치 로그에 한 줄로) */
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

    private final TarReader tar;
    private final Path root;
    private final boolean keepExisting;
    private final Rule rule;
    private final Progress progress;
    private final Result result = new Result();
    private final byte[] buf = new byte[1 << 16];
    /** 폴더의 권한·시각은 안의 파일을 다 쓴 뒤에 맞춘다 (쓰는 동안 시각이 바뀌고, 쓰기 권한이 없는 폴더도 있다) */
    private final List<Object[]> dirs = new ArrayList<>();
    /** rootfs 밖으로 새지 않는다고 확인한 폴더 (심링크를 거쳐 밖에 쓰는 tar 를 막는다) */
    private final Set<Path> checked = new HashSet<>();
    private final Path realRoot;

    private TarExtract(InputStream in, File root, boolean keepExisting, Rule rule, Progress progress) throws IOException {
        this.tar = new TarReader(in);
        this.root = root.toPath();
        this.keepExisting = keepExisting;
        this.rule = rule;
        this.progress = progress;
        Files.createDirectories(this.root);
        this.realRoot = this.root.toRealPath();
    }

    /**
     * tar 흐름을 rootfs 에 끝까지 푼다 (위의 규칙대로). 부른 스레드를 막는다. 흐름은 닫지 않는다.
     *
     * @param tar          압축을 푼 tar 흐름
     * @param root         풀 곳 (없으면 만든다)
     * @param keepExisting 참이면 이미 있는 파일·심링크는 덮지 않는다 (데스크탑 팩을 쓰고 있는 rootfs 위에 풀 때).
     *                     거짓이면 덮는다 (새 폴더에 base 를 풀 때)
     * @param rule         null 이면 전부 제자리에
     * @param progress     푸는 양을 들을 쪽
     * @return 푼 수들
     * @throws IOException tar 가 틀렸거나 끊겼거나, rootfs 밖에 쓰려 했거나, 쓰지 못했다
     */
    public static Result extract(InputStream tar, File root, boolean keepExisting, Rule rule, Progress progress) throws IOException {
        TarExtract t = new TarExtract(tar, root, keepExisting, rule, progress);
        t.run();
        return t.result;
    }

    private void run() throws IOException {
        long entries = 0;
        for (TarReader.Entry e; (e = tar.next()) != null; ) {
            entry(e);
            result.tarBytes = tar.bytes();
            if ((++entries & 0xff) == 0 && progress != null) progress.at(result.tarBytes, entries);
        }
        result.tarBytes = tar.bytes();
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

    private void entry(TarReader.Entry e) throws IOException {
        boolean isDir = e.isDir();
        String rel = clean(e.name);
        String mapped = rel.isEmpty() ? null : rule == null ? rel : rule.map(rel, isDir);
        if (mapped != null) mapped = clean(mapped);
        if (mapped == null || mapped.isEmpty()) {
            if (!rel.isEmpty()) result.skipped++;
            return;
        }
        Path dest = root.resolve(mapped);
        if (isDir) {
            Path parent = dest.getParent();
            if (parent != null) safeDir(parent);
            if (Files.isDirectory(dest, LinkOption.NOFOLLOW_LINKS)) {
                if (!keepExisting) dirs.add(new Object[]{dest.toRealPath(), e.mode, e.mtime});
            } else if (Files.exists(dest, LinkOption.NOFOLLOW_LINKS)) {
                // 폴더 자리에 다른 것(예: usr-merge 뒤의 심링크 lib -> usr/lib)이 있으면 그것을 따른다
                if (!Files.isDirectory(dest)) throw new IOException("폴더 자리에 파일이 있음: " + mapped);
            } else {
                Files.createDirectory(dest);
                dirs.add(new Object[]{dest.toRealPath(), e.mode, e.mtime});   // 윗폴더인 심링크가 나중에 바뀌어도 방금 만든 이 폴더다
                result.written++;
            }
            return;
        }
        if (e.type == '3' || e.type == '4' || e.type == '6') {   // 문자·블록 장치, FIFO
            result.skipped++;
            return;
        }
        if (!e.isFile() && e.type != '1' && e.type != '2') throw new IOException("모르는 tar 항목 종류 '" + e.type + "': " + e.name);
        Path parent = dest.getParent();
        safeDir(parent);
        boolean exists = Files.exists(dest, LinkOption.NOFOLLOW_LINKS);
        if (exists && (keepExisting || Files.isDirectory(dest, LinkOption.NOFOLLOW_LINKS))) {
            // 폴더는 어느 쪽이든 파일로 바꾸지 않는다 (안의 것이 사라진다)
            result.kept++;
            return;
        }
        if (!e.isFile()) {
            String target = e.type == '1' ? relative(root.resolve(clean(e.link)), parent) : symlinkTarget(e.link, parent);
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
            for (int n; (n = tar.read(buf, 0, buf.length)) >= 0; ) out.write(buf, 0, n);
        }
        try {
            Files.setPosixFilePermissions(tmp, perms(e.mode | 0600));
            Files.setLastModifiedTime(tmp, FileTime.fromMillis(e.mtime * 1000));
        } catch (UnsupportedOperationException ignored) { }
        Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        result.written++;
    }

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
}
