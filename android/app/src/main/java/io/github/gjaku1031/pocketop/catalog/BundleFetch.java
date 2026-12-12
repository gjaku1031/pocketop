package io.github.gjaku1031.pocketop.catalog;

import android.util.Log;

import io.github.gjaku1031.pocketop.guest.TarReader;
import io.github.gjaku1031.pocketop.text.NotShown;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * 목록이 고정한 커밋에서 묶음을 받아 폴더로 푼다 (규격 5.1 의 1 "받기"). 게스트에는 아무것도 하지 않는다.
 * 묶음 해시(규격 2장)가 목록과 다르면 거절하고 받은 것을 지운다. 그래서 {@link Bundle} 이 있으면 확인된 것이다.
 * GitHub 은 저장소를 통째로 묶어 주므로 흘려보내며 묶음 폴더의 파일만 쓴다.
 * TODO(#38): 풀기와 해시, extension.json 읽기가 설치 쪽(extension/Bundle, #34)에도 있다. 마켓이 둘을 잇기 전에 하나로 모은다.
 */
public final class BundleFetch {
    /** 묶음의 상한 (규격 2장). tools/ci/ext-manifest-check.py 와 같은 값이다 */
    private static final long MAX_BUNDLE = 8 << 20;
    private static final int MAX_FILES = 2000;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]+");
    /** 풀어 읽는 저장소의 상한. 끝없이 풀리는 압축 파일에서 멈추려는 것이다 */
    private static final long MAX_ARCHIVE = 1L << 30;

    /** 받아 확인한 묶음 */
    public static final class Bundle {
        /** 묶음을 푼 폴더. 쓰고 나면 부른 쪽이 {@link BundleFetch#discard} 한다 */
        public final File dir;
        public final ExtensionEntry entry;
        /** 이 폴더의 extension.json. 확인창은 목록의 것이 아니라 이것으로 만든다 */
        public final JSONObject manifest;

        Bundle(File dir, ExtensionEntry entry, JSONObject manifest) {
            this.dir = dir;
            this.entry = entry;
            this.manifest = manifest;
        }
    }

    private final CatalogSource source;
    private final File root;

    /** @param root 묶음을 풀어 둘 폴더. 이 클래스만 쓴다 */
    BundleFetch(CatalogSource source, File root) {
        this.source = source;
        this.root = root;
    }

    /** 뒷 스레드에서. 실패하면 남기는 것이 없다 */
    public synchronized Bundle fetch(ExtensionEntry e) throws IOException {
        File dir = new File(root, e.sha256);
        discard(dir);   // 지난번에 받다 만 것, 그 사이에 바뀌었을 수 있는 것
        try {
            if (!dir.mkdirs()) throw new IOException("폴더를 만들지 못함: " + dir);
            String got;
            try (InputStream in = new GZIPInputStream(new BufferedInputStream(source.archive(e.repository, e.commit)))) {
                got = unpack(in, e.path, dir);
            }
            if (!got.equals(e.sha256))
                throw new CatalogFailure(CatalogFailure.Reason.DIGEST, e + ": 묶음 해시 " + got + ", 목록은 " + e.sha256);
            return new Bundle(dir, e, manifest(dir, e));
        } catch (IOException | RuntimeException x) {
            discard(dir);
            throw x;
        }
    }

    public void discard(Bundle b) { discard(b.dir); }

    /** @return 묶음 해시 */
    private static String unpack(InputStream tarBytes, String path, File dir) throws IOException {
        TarReader tar = new TarReader(tarBytes);
        String prefix = path.isEmpty() ? "" : path + "/";
        Map<String, String> lines = new TreeMap<>();   // 이름이 ASCII 뿐이라 글자 차례가 곧 바이트 차례다
        long size = 0;
        byte[] buf = new byte[1 << 16];
        for (TarReader.Entry e; (e = tar.next()) != null; ) {
            if (e.size > MAX_ARCHIVE - tar.bytes()) throw bad("저장소가 " + MAX_ARCHIVE + " 바이트보다 큼");
            // 맨 위의 <소유자>-<이름>-<커밋>/ 은 GitHub 이 붙인 것이다
            int top = e.name.indexOf('/');
            String name = top < 0 ? "" : e.name.substring(top + 1);
            if (e.isDir() || name.isEmpty() || !name.startsWith(prefix)) continue;
            String rel = name.substring(prefix.length());
            if (!e.isFile()) throw bad(rel + ": 보통 파일이 아님 (링크는 넣을 수 없다)");
            for (String part : rel.split("/", -1))
                if (!NAME.matcher(part).matches() || part.equals(".") || part.equals("..")) throw bad("쓸 수 없는 이름: " + rel);
            if (rel.equals("assets") || rel.startsWith("assets/")) throw bad("assets 는 받은 자산의 자리라 묶음에 둘 수 없음");
            size += e.size;
            if (size > MAX_BUNDLE) throw bad("묶음이 " + MAX_BUNDLE + " 바이트보다 큼");
            if (lines.size() >= MAX_FILES) throw bad("파일이 " + MAX_FILES + " 개보다 많음");

            boolean executable = (e.mode & 0100) != 0;
            Path to = new File(dir, rel).toPath();
            Files.createDirectories(to.getParent());
            MessageDigest sha = sha256();
            try (OutputStream out = Files.newOutputStream(to, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                for (int n; (n = tar.read(buf, 0, buf.length)) >= 0; ) {
                    out.write(buf, 0, n);
                    sha.update(buf, 0, n);
                }
            }
            Files.setPosixFilePermissions(to, PosixFilePermissions.fromString(executable ? "rwxr-xr-x" : "rw-r--r--"));
            lines.put(rel, hex(sha.digest()) + " " + (executable ? "x" : "-") + " " + rel + "\n");
        }
        if (lines.isEmpty()) throw bad("저장소에 묶음 폴더가 없음: " + path);
        MessageDigest all = sha256();
        for (String line : lines.values()) all.update(line.getBytes(StandardCharsets.UTF_8));
        return hex(all.digest());
    }

    /** 해시가 맞았으니 목록을 만든 쪽이 본 그 파일이다. 그래도 목록의 항목과 다른 확장이면 깔지 않는다 */
    private static JSONObject manifest(File dir, ExtensionEntry e) throws IOException {
        File f = new File(dir, "extension.json");
        if (!f.isFile()) throw bad("extension.json 이 없음");
        try {
            JSONObject m = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (!e.id.equals(m.optString("id")) || !e.version.toString().equals(m.optString("version")))
                throw bad("extension.json 의 id·version 이 목록과 다름: " + m.optString("id") + " " + m.optString("version"));
            return m;
        } catch (JSONException x) {
            throw new CatalogFailure(CatalogFailure.Reason.BUNDLE, "extension.json 을 읽지 못함", x);
        }
    }

    /** 앱이 만든 폴더라 이름이 모두 ASCII 다 (우분투 트리가 아니다, F-30) */
    private static void discard(File f) {
        if (!f.exists()) return;
        try (Stream<Path> all = Files.walk(f.toPath())) {
            all.sorted(Comparator.reverseOrder()).forEach(p -> {
                if (!p.toFile().delete()) Log.w(Catalog.TAG, "지우지 못함: " + p.getFileName());
            });
        } catch (IOException e) {
            Log.w(Catalog.TAG, "묶음 폴더를 지우지 못함", e);
        }
    }

    private static CatalogFailure bad(@NotShown("예외의 cause") String detail) { return new CatalogFailure(CatalogFailure.Reason.BUNDLE, detail); }

    private static MessageDigest sha256() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder(b.length * 2);
        for (byte x : b) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }
}
