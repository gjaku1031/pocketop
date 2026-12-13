package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.Fetch;
import io.github.gjaku1031.pocketop.guest.GuestManifest;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 확장이 묶음 밖에서 받는 큰 파일 (규격 3.10 의 {@code assets}, ADR-0059). 사람이 허용한 뒤에 받고, 앱의 임시 폴더에서만 다룬다:
 * 크기와 sha256 이 manifest 와 같은 것만 제 이름을 얻고, 하나라도 안 되면 일이 끝날 때 폴더째 지워진다. 게스트에 놓는 것은 엔진이고, 놓으며 한 번 더 견준다.
 * manifest 는 허용받은 묶음 해시에 든 것이므로, 여기 적힌 sha256 과 같은 파일은 곧 허용받은 파일이다.
 */
final class Assets {
    /** 파일을 받는 길. 운영은 {@link Fetch}: 이어받기, 크기의 상한, sha256 이 거기 있다 */
    interface Source { void download(GuestManifest.Pin pin, File to, Fetch.Stop stop) throws IOException; }

    /** 받을 파일 하나. 이름은 경로로 쓰기 전에 다시 본다 */
    private record Asset(String name, String url, String sha256, long size) { }

    private Assets() { }

    private static List<Asset> of(Manifest m) throws BadManifestException {
        List<Asset> out = new ArrayList<>();
        for (Map<String, Object> a : m.items("assets")) {
            String name = (String) a.get("name");
            Bundle.checkFileName(name);
            out.add(new Asset(name, (String) a.get("url"), (String) a.get("sha256"), (Long) a.get("size")));
        }
        return out;
    }

    static boolean any(Manifest m) { return !m.items("assets").isEmpty(); }

    /** 받는 동안과 놓는 동안 드는 자리: 놓은 것이 다시 한 벌이다 */
    static long room(Manifest m) {
        long total = 0;
        for (Map<String, Object> a : m.items("assets")) total = Math.addExact(total, Math.multiplyExact(2L, (Long) a.get("size")));   // 32개 × 2 GiB 라 넘치지 않는다
        return total;
    }

    static void needRoom(long need, long free) throws ShownFailure {
        if (free < need) throw new ShownFailure(Texts.get(R.string.install_no_space, (need >> 20) + 1, free >> 20));
    }

    /**
     * 모두 받아 into 에 둔다. 하나라도 안 되면 던진다.
     *
     * @param into 없는 폴더. 다 되면 자산만 들어 있다
     * @param part 받는 동안의 자리. 자산의 이름과 섞이지 않게 into 밖이다: "a" 와 "a.part" 가 함께 있을 수 있다
     * @param have 같은 파일이 이미 있을 수 있는 폴더 (깔려 있는 판의 것, 폰에 둔 것). 내용이 같을 때만 쓴다
     */
    static void receive(Manifest m, File into, File part, List<File> have, Source source, Fetch.Stop stop) throws IOException {
        Files.createDirectories(into.toPath());
        for (Asset a : of(m)) {
            File to = new File(into, a.name);
            if (found(a, have, to, stop)) continue;
            // 앞의 것을 받다 만 것 뒤에 이어 받지 않게. 이어받기는 한 파일을 받는 동안에만 한다
            for (String left : new String[] {"", Fetch.PART}) Files.deleteIfExists(new File(part.getPath() + left).toPath());
            source.download(new GuestManifest.Pin(a.name, a.url, a.sha256, a.size), part, stop);
            Files.move(part.toPath(), to.toPath());
        }
    }

    private static boolean found(Asset a, List<File> have, File to, Fetch.Stop stop) throws IOException {
        for (File dir : have) {
            Path from = new File(dir, a.name).toPath();
            if (!Files.isRegularFile(from, LinkOption.NOFOLLOW_LINKS) || Files.size(from) != a.size) continue;
            if (copy(a, from, to.toPath(), stop)) return true;
            Log.i(Extensions.TAG, "있던 자산이 달라 새로 받음: " + a.name);
        }
        return false;
    }

    /** 받아 둔 것을 폰의 묶음 곁으로 베낀다. 베낀 것이 manifest 의 것이 아니면 던진다 */
    static void place(Manifest m, File from, File into) throws IOException {
        Files.createDirectories(into.toPath());
        for (Asset a : of(m))
            if (!copy(a, new File(from, a.name).toPath(), new File(into, a.name).toPath(), () -> false)) throw new ShownFailure(Texts.get(R.string.ext_why_changed));
    }

    /** 베끼며 센다: 먼저 보고 나중에 베끼면 그 사이에 바뀐 것을 놓친다. 다르면 남기지 않는다 */
    private static boolean copy(Asset a, Path from, Path to, Fetch.Stop stop) throws IOException {
        MessageDigest sha;
        try { sha = MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        long left = a.size;
        boolean same = false;
        try (InputStream in = Files.newInputStream(from, LinkOption.NOFOLLOW_LINKS); OutputStream out = Files.newOutputStream(to, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) >= 0 && (left -= n) >= 0; ) {
                if (stop.stopped()) throw new BundleArchive.Stopped();
                sha.update(buf, 0, n);
                out.write(buf, 0, n);
            }
            same = left == 0 && Bundle.hex(sha.digest()).equals(a.sha256);
        } finally {
            if (!same) Files.deleteIfExists(to);
        }
        return same;
    }
}
