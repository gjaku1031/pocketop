package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.guest.TarReader;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.zip.GZIPInputStream;

/**
 * tar.gz 에서 묶음 폴더 하나를 푼다. 묶음이 앱에 들어오는 길은 이것뿐이다: 목록의 것(GitHub 이 저장소를 통째로 묶어 준 것)도, 파일에서 고른 것과 디버그 명령으로 넣은 것도.
 * 흘려보내며 그 폴더의 보통 파일만 쓴다. 링크는 만들지 않고 이름은 경로로 쓰기 전에 보므로, 폴더 밖에는 빈 폴더 하나도 생기지 않는다.
 */
@NotShown("틀린 곳을 적는 로그")
final class BundleArchive {
    /** 풀어 읽는 양의 상한. 저장소에는 묶음 밖의 것도 들어 있어 묶음의 상한보다 크다. 작은 압축 파일이 끝없이 풀릴 때 멈추려는 것이다 */
    static final long MAX_ARCHIVE = 1L << 30;

    /** 사람이 그만둬 받기를 멈췄다 */
    static final class Stopped extends IOException {
        Stopped() { super("받기를 멈춤"); }
    }

    private BundleArchive() { }

    /**
     * @param path    압축 파일의 맨 위 폴더에서 묶음 폴더까지. 맨 위 폴더가 묶음이면 ""
     * @param into    비어 있는 앱 폴더. 묶음 폴더가 된다
     * @param stopped 읽을 때마다 묻는다. 참이면 {@link Stopped}
     */
    static Bundle unpack(InputStream gz, String path, File into, BooleanSupplier stopped) throws IOException { return unpack(gz, path, into, stopped, MAX_ARCHIVE); }

    static Bundle unpack(InputStream gz, String path, File into, BooleanSupplier stopped, long max) throws IOException {
        TarReader tar = new TarReader(new Watched(new OneMember(new BufferedInputStream(gz)), stopped, max));
        String prefix = path.isEmpty() ? "" : path + "/";
        int files = 0;
        long size = 0;
        byte[] buf = new byte[1 << 16];
        for (TarReader.Entry e; (e = tar.next()) != null; ) {
            // 맨 위 폴더는 묶은 쪽이 붙인 것이다: GitHub 은 <소유자>-<이름>-<커밋>/, 손으로 묶은 것은 폴더의 이름이나 "./"
            int top = e.name.indexOf('/');
            String name = top < 0 ? "" : e.name.substring(top + 1);
            if (e.isDir() || name.isEmpty() || !name.startsWith(prefix)) continue;
            String rel = Bundle.checkName(name.substring(prefix.length()));
            if (!e.isFile()) throw Bundle.notFile(rel);
            if (++files > Bundle.MAX_FILES) throw Bundle.tooMany();
            if (e.size > Bundle.MAX_BYTES - size) throw Bundle.tooBig();   // 더한 뒤에 보면 tar 에 적힌 큰 수가 넘친다
            size += e.size;
            Path to = new File(into, rel).toPath();
            try {
                Files.createDirectories(to.getParent());
                try (OutputStream out = Files.newOutputStream(to, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    for (int n; (n = tar.read(buf, 0, buf.length)) >= 0; ) out.write(buf, 0, n);
                }
            } catch (FileAlreadyExistsException x) {
                throw new BadManifestException("bundle", rel + ": 같은 이름이 두 번 있거나, 파일과 폴더의 이름이 같음");
            }
            Files.setPosixFilePermissions(to, PosixFilePermissions.fromString((e.mode & 0100) != 0 ? "rwxr-xr-x" : "rw-r--r--"));
        }
        if (files == 0) throw new BadManifestException("bundle", "압축 파일의 맨 위 폴더 아래에 묶음 폴더가 없음: '" + path + "'");
        return Bundle.open(into);
    }

    /** 묶음 폴더들: 맨 위("")나 세 단계 안에서 extension.json 이 있는 곳. 묶음 안에 든 것은 보지 않는다 (규격 2장. tools/ci/ext-index.py 의 bundles 와 같은 답을 낸다) */
    static List<String> folders(InputStream gz, BooleanSupplier stopped) throws IOException {
        TarReader tar = new TarReader(new Watched(new OneMember(new BufferedInputStream(gz)), stopped, MAX_ARCHIVE));
        List<String> found = new ArrayList<>();
        for (TarReader.Entry e; (e = tar.next()) != null; ) {
            int top = e.name.indexOf('/');
            String name = e.name.substring(top + 1);
            if (top < 0 || !e.isFile() || !("/" + name).endsWith("/" + Bundle.MANIFEST)) continue;
            String folder = name.substring(0, Math.max(0, name.length() - Bundle.MANIFEST.length() - 1));
            if (depth(folder) <= 3) found.add(folder);
        }
        found.sort(Comparator.comparingInt(BundleArchive::depth).thenComparing(Comparator.naturalOrder()));
        List<String> out = new ArrayList<>();
        for (String f : found) if (out.stream().noneMatch(o -> o.isEmpty() || f.equals(o) || f.startsWith(o + "/"))) out.add(f);
        return out;
    }

    private static int depth(String folder) { return folder.isEmpty() ? 0 : folder.split("/", -1).length; }

    /**
     * 조각 하나짜리 gzip 만 읽는다. 자바의 것은 조각이 끝나면 제 read 를 다시 불러 다음 조각으로 넘어간다: 빈 조각을 이어 붙인 작은 파일이
     * 푼 양은 0 인 채로 스택을 넘치게 한다 (StackOverflowError 는 아무도 잡지 않아 앱이 꺼진다). 묶는 도구들은 조각 하나로 낸다
     */
    private static final class OneMember extends GZIPInputStream {
        private boolean reading;

        OneMember(InputStream in) throws IOException { super(in); }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (reading) throw new BadManifestException("bundle", "gzip 조각이 둘 이상임");
            reading = true;
            try { return super.read(b, off, len); } finally { reading = false; }
        }
    }

    /** 푼 양을 세고, 그만뒀는지 묻는다. 항목 사이에서만 보면 큰 파일을 건너뛰거나 끝없는 헤더를 읽는 동안 멈추지 못한다 */
    private static final class Watched extends FilterInputStream {
        private final BooleanSupplier stopped;
        private final long max;
        private long left;

        Watched(InputStream in, BooleanSupplier stopped, long max) {
            super(in);
            this.stopped = stopped;
            this.max = max;
            left = max;
        }

        private int count(int n) throws IOException {
            if (stopped.getAsBoolean()) throw new Stopped();
            if (n > 0 && (left -= n) < 0) throw new BadManifestException.TooBig("풀면 " + max + " 바이트가 넘음");
            return n;
        }

        @Override public int read() throws IOException {
            int b = super.read();
            if (b >= 0) count(1);
            return b;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException { return count(super.read(b, off, len)); }
    }
}
