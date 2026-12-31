package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

/**
 * 고정값({@link GuestManifest.Pin})의 파일을 받는다: 이어받기 + sha256 확인.
 * 받는 중인 것은 "이름.part" 에 쌓고, 크기와 sha256 이 고정값과 같을 때만 제 이름으로 바꾼다 — 제 이름의 파일은 늘 확인된 것이다.
 * 끊기면 .part 뒤에 이어 받는다 (HTTP Range). 서버가 Range 를 무시하면(200) 처음부터 다시 받는다.
 * 주소가 여럿이면 차례로 해 본다: 파일이 없다고 하면(404·410) 바로, 다른 실패와 다른 내용이면 할 만큼 해 보고 다음 것으로.
 * 어느 주소든 내용이 같으므로 받던 .part 는 그대로 이어받는다.
 */
public final class Fetch {
    private static final String TAG = "PocketopGuestInstall";
    private Fetch() { }

    /** 진전 없이 이어서 실패해도 되는 횟수 (조금이라도 받았으면 다시 센다) */
    static final int RETRIES = 5;
    /** 받는 중인 파일의 이름 꼬리 */
    public static final String PART = ".part";
    private static final int CONNECT_MS = 20_000, READ_MS = 30_000;

    /** 받는 양을 듣는 쪽 (설치 진행률) */
    public interface Progress {
        /**
         * 받은 양. 0.25초마다, 그리고 끝에 한 번. 받는 스레드에서 불린다.
         *
         * @param done  받은 바이트 (이어받은 것 포함)
         * @param total 전체 바이트 (고정값의 크기)
         */
        void at(long done, long total);
    }

    /** 사용자가 멈춤 */
    public static final class Cancelled extends IOException {
        @NotShown("부르는 쪽이 잡아 제 글로 바꾼다")
        Cancelled() { super("받기를 멈춤"); }
    }

    /** 다 받았는데 고정값과 다름: 받은 것은 지웠다. 글은 사용자 말 */
    public static final class Mismatch extends ShownFailure {
        Mismatch(String m) { super(m); }
    }

    /** 받는 곳에 그 파일이 없다: 다시 해도 같으므로 바로 다음 주소로 간다. 글은 사용자 말 */
    static final class Gone extends ShownFailure {
        Gone(String host, int code) { super(() -> Texts.get(R.string.fetch_gone, host, code)); }
    }

    /** 받기를 멈추라는 말이 왔는지 묻는 길 */
    public interface Stop {
        /**
         * 멈추라는 말이 왔는지. 받는 중에 자주 묻는다.
         *
         * @return 멈춰야 하면 true ({@link Cancelled} 로 끝난다)
         */
        boolean stopped();
    }

    /**
     * 받은 파일을 둘 이름: 고정값의 sha256 앞 16자를 넣는다. 고정값을 바꾼 APK 가 예전 판의 파일·.part(크기가 같을 수도 있다)를
     * 제 것으로 알고 쓰거나 이어받지 않게 — 이름이 같으면 내용도 같은 고정값의 것이다
     */
    static File file(File dir, GuestManifest.Pin pin, String ext) {
        return new File(dir, pin.name + "-" + pin.sha256.substring(0, 16) + ext);
    }

    /** dir 에서 지금 고정값들({@link #file} 이름) 것이 아닌 파일을 지운다: 예전 판을 받다 만 .part·받아 두고 못 쓴 파일 */
    static List<String> prune(File dir, GuestManifest.Pin... keep) {
        List<String> gone = new ArrayList<>();
        File[] all = dir.listFiles();
        if (all == null) return gone;
        for (File f : all) {
            boolean ours = false;
            for (GuestManifest.Pin p : keep) if (f.getName().startsWith(p.name + "-" + p.sha256.substring(0, 16) + ".")) ours = true;
            if (!ours && f.isFile() && f.delete()) gone.add(f.getName());
        }
        return gone;
    }

    /**
     * 고정값의 파일을 받아 sha256 을 확인한다. 받다 만 .part 가 있으면 이어받는다. 부른 스레드를 막는다.
     *
     * @param pin         받을 파일의 주소·크기·sha256
     * @param dest        다 받아 확인한 파일이 놓일 곳 ({@link #file} 이름). 이미 있으면(예전에 확인한 것) 다시 받지 않는다
     * @param progress    받는 양을 들을 쪽 (null 이면 알리지 않는다)
     * @param stop        멈추라는 말을 물을 곳 (null 이면 묻지 않는다)
     * @param retryWaitMs 실패 뒤 다시 붙기까지 기다리는 시간 (시험에서는 0)
     * @throws IOException 받지 못했다. 멈췄으면 {@link Cancelled}, 받은 것이 고정값과 다르면 {@link Mismatch}
     */
    public static void download(GuestManifest.Pin pin, File dest, Progress progress, Stop stop, long retryWaitMs) throws IOException {
        if (dest.isFile() && dest.length() == pin.size) {
            if (progress != null) progress.at(pin.size, pin.size);
            return;
        }
        File dir = dest.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함: " + dir);
        File part = new File(dest.getPath() + PART);
        if (part.length() > pin.size) delete(part);   // 고정값보다 크면 다른 판의 찌꺼기다
        if (pin.urls.isEmpty()) throw new IOException("받을 곳이 없음: " + pin.name);
        for (int i = 0; ; i++) {
            boolean last = i == pin.urls.size() - 1;
            try {
                from(pin, pin.urls.get(i), part, progress, stop, retryWaitMs);
                break;
            } catch (Cancelled | InterruptedIOException e) {
                throw e;
            } catch (IOException e) {
                if (last) throw e;
                Log.w(TAG, pin.name + ": " + (i + 1) + "번째 주소에서 받지 못해 다음 주소로", e);
            }
        }
        if (!part.renameTo(dest)) throw new IOException("이름을 바꾸지 못함: " + dest);
        if (progress != null) progress.at(pin.size, pin.size);
    }

    /** 한 주소에서 .part 를 끝까지 채우고 내용이 고정값과 같은지 본다 */
    private static void from(GuestManifest.Pin pin, String url, File part, Progress progress, Stop stop, long retryWaitMs) throws IOException {
        int failures = 0;
        while (part.length() < pin.size) {
            if (stop != null && stop.stopped()) throw new Cancelled();
            long before = part.length();
            try {
                once(pin, new URL(url), part, progress, stop);
            } catch (Cancelled e) {
                throw e;
            } catch (IOException e) {
                if (part.length() > before) failures = 0;
                if (e instanceof Gone || ++failures > RETRIES) throw new ShownFailure(() -> Texts.get(R.string.fetch_failed, pin.name, FailureText.text(e)), e);
                sleep(retryWaitMs * failures);
            }
        }
        String got = sha256(part, stop);
        if (!got.equals(pin.sha256)) {
            delete(part);
            Log.w(TAG, "받은 파일이 고정값과 다름 (" + pin.name + "): sha256 " + got + ", 고정값 " + pin.sha256);
            throw new Mismatch(Texts.get(R.string.fetch_mismatch, pin.name));
        }
    }

    /** 한 번 붙어서 받을 수 있는 만큼 .part 뒤에 붙인다 */
    private static void once(GuestManifest.Pin pin, URL url, File part, Progress progress, Stop stop) throws IOException {
        long have = part.length();
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        try {
            c.setConnectTimeout(CONNECT_MS);
            c.setReadTimeout(READ_MS);
            c.setRequestProperty("User-Agent", "Pocketop");
            // gzip 으로 다시 싸서 주면 크기·Range 가 어긋난다
            c.setRequestProperty("Accept-Encoding", "identity");
            if (pin.head) c.setRequestProperty("Range", "bytes=" + have + "-" + (pin.size - 1));
            else if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
            int code = c.getResponseCode();
            if (code == 416) {   // 범위가 맞지 않음: .part 가 서버 파일과 다르다
                delete(part);
                throw new ShownFailure(() -> Texts.get(R.string.fetch_range));
            }
            if (code == 404 || code == 410) throw new Gone(url.getHost(), code);
            if (code != 200 && code != 206) throw new ShownFailure(() -> Texts.get(R.string.fetch_http, code));
            boolean append = code == 206;
            if (!append) have = 0;
            byte[] buf = new byte[1 << 16];
            long last = 0;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part, append)) {
                int n;
                while (have < pin.size && (n = in.read(buf)) > 0) {
                    if (have + n > pin.size) {
                        if (!pin.head) throw new ShownFailure(() -> Texts.get(R.string.fetch_too_big));
                        n = (int) (pin.size - have);   // Range 를 모르는 서버가 파일을 통째로 준다: 앞부분만 쓰고 끊는다
                    }
                    out.write(buf, 0, n);
                    have += n;
                    long now = System.nanoTime();
                    if (progress != null && now - last > 250_000_000L) { last = now; progress.at(have, pin.size); }
                    if (stop != null && stop.stopped()) throw new Cancelled();
                }
            }
            if (have < pin.size) throw new ShownFailure(() -> Texts.get(R.string.fetch_dropped));
        } finally {
            c.disconnect();
        }
    }

    static String sha256(File f, Stop stop) throws IOException {
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        byte[] buf = new byte[1 << 16];
        try (InputStream in = new FileInputStream(f)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
                if (stop != null && stop.stopped()) throw new Cancelled();
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static void delete(File f) throws IOException {
        if (f.exists() && !f.delete()) throw new IOException("지우지 못함: " + f);
    }

    private static void sleep(long ms) throws IOException {
        if (ms <= 0) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
    }
}
