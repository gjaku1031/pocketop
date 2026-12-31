package io.github.gjaku1031.pocketop.clip;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.connectrace.ClipDoor;
import io.github.gjaku1031.pocketop.gui.GuiClient;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 폰의 클립보드에서 글이 아닌 것을 맡는다: 그림을 데스크탑과 주고받고, 비밀로 표시된 것은 넘기지 않는다. 글은 {@link ClipRelay} 가 한다.
 * <ul>
 * <li>폰 → 데스크탑: 앱 폴더에 PNG 로 적어 {@code :gpu} 에 이름을 넘긴다. 리눅스 프로그램은 PNG 만 받는 것이 많아 다른 종류는 바꾼다.</li>
 * <li>데스크탑 → 폰: {@code :gpu} 가 앱 폴더에 둔 파일을 {@link ClipImageProvider} 의 주소로 넣는다. 붙이는 앱은 안드로이드가 그때 읽게 해 준다.
 *     글과 달리 앱 이름으로 넣는다: 셸은 이 주소를 읽게 해 줄 권한이 없다. 삼성 폰은 "복사했어요" 를 띄운다.</li>
 * </ul>
 * 메인 스레드에서 부른다
 */
final class ClipImages {
    /** 그림을 두는 폴더 (캐시). 데스크탑의 것은 {@code :gpu} 가 적는다 */
    static final String FOLDER = "clip";
    /** 데스크탑에 넣는 가장 큰 그림. 게스트의 한도와 같다 (vm/session/clip) */
    private static final long MAX = 32 << 20;
    /** 이보다 큰 사진은 줄여서 바꾼다: 픽셀마다 3바이트라, 잘 줄지 않는 사진도 PNG 가 {@link #MAX} 안에 든다 */
    private static final double MAX_PIXELS = 8_000_000;
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    /** {@link #see} 의 답 */
    enum Seen {
        /** 글로 읽는다 */
        TEXT,
        /** 글이 아니고, 이미 본 것이거나 넘기지 않는 것이다 */
        KNOWN,
        /** 글이 아니고, 새로 복사한 것이다 */
        FRESH
    }

    private final Context ctx;
    private final GuiClient gui;
    private final ClipRelay relay;
    private final File folder;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-clip-im"));
    /** 마지막으로 본 그림: 주소와 복사한 때. 포커스를 얻을 때마다 읽으므로 같은 것을 다시 보내지 않는다 */
    private String last = "";
    /** 폰의 클립보드에 넣은 데스크탑의 그림. 없으면 null */
    private File shared;
    /** 이보다 먼저 적힌 파일은 앞의 프로세스가 남긴 것이다 */
    private final long born = System.currentTimeMillis();

    ClipImages(Context ctx, GuiClient gui, ClipRelay relay) {
        this.ctx = ctx;
        this.gui = gui;
        this.relay = relay;
        folder = new File(ctx.getCacheDir(), FOLDER);
    }

    void start() { gui.onGuestImage = this::fromDesktop; }

    void stop() {
        gui.onGuestImage = null;
        worker.shutdown();   // 바꾸던 것은 끝까지 간다
    }

    /** 폰의 클립보드를 글로 읽기 전에 본다. 새 그림이면 데스크탑에 보내기 시작한다 */
    Seen see(ClipData c) {
        ClipDescription d = c.getDescription();
        Uri uri = c.getItemAt(0).getUri();
        boolean ours = uri != null && ClipImageProvider.ours(ctx, uri);
        leave(folder, ours ? uri.getLastPathSegment() : "", shared, born);
        if (!ours) shared = null;
        if (d == null) return Seen.TEXT;
        boolean secret = d.getExtras() != null && d.getExtras().getBoolean(ClipDoor.SENSITIVE), image = uri != null && d.hasMimeType("image/*");
        if (secret || !image || ours) {
            if (!last.isEmpty()) forget("phone-", null);
            last = "";
            if (secret) Log.i(ClipboardHub.TAG, "폰 클립보드: 비밀로 표시되어 넘기지 않음");
            return secret || image ? Seen.KNOWN : Seen.TEXT;
        }
        String now = uri + " " + d.getTimestamp();
        if (now.equals(last)) return Seen.KNOWN;
        last = now;
        relay.imageShared();
        worker.execute(() -> send(uri, now));
        return Seen.FRESH;
    }

    private void send(Uri uri, String which) {
        File f = new File(folder, "phone-" + System.currentTimeMillis() + ".png");
        try {
            Files.createDirectories(folder.toPath());
            toPng(uri, f);
            long size = f.length();
            if (size > MAX) {
                f.delete();
                Log.w(ClipboardHub.TAG, "폰의 그림 " + size + "바이트: 커서 데스크탑에 넘기지 않음");
                return;
            }
            main.post(() -> {
                if (!which.equals(last)) {   // 바꾸는 사이에 다른 것을 복사했다
                    f.delete();
                    return;
                }
                Log.i(ClipboardHub.TAG, "폰의 그림 → 데스크탑 " + size + "바이트");
                gui.clipboardImage(f);
                forget("phone-", f);
            });
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            f.delete();
            Log.w(ClipboardHub.TAG, "폰의 그림을 데스크탑에 넘기지 못함: " + e.getClass().getSimpleName());   // 예외의 글에는 사진의 이름이 든다
        }
    }

    private void toPng(Uri uri, File to) throws IOException {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri); OutputStream out = Files.newOutputStream(to.toPath())) {
            if (in == null) throw new IOException("the provider gave nothing");
            byte[] part = new byte[1 << 16];
            int first = in.read(part);
            if (first >= PNG.length && Arrays.equals(Arrays.copyOf(part, PNG.length), PNG)) {
                long total = 0;
                for (int n = first; n >= 0 && total <= MAX; n = in.read(part)) {
                    out.write(part, 0, n);
                    total += n;
                }
                return;
            }
            Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.getContentResolver(), uri), (decoder, info, source) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                double w = info.getSize().getWidth(), h = info.getSize().getHeight(), shrink = Math.sqrt(MAX_PIXELS / (w * h));
                if (shrink < 1) decoder.setTargetSize(Math.max(1, (int) (w * shrink)), Math.max(1, (int) (h * shrink)));
            });
            try {
                if (!b.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("could not write a PNG");
            } finally {
                b.recycle();
            }
        }
    }

    private void fromDesktop(File image) {
        try {
            Uri uri = ClipImageProvider.uri(ctx, image);
            ctx.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newUri(ctx.getContentResolver(), "pocketop", uri));
        } catch (RuntimeException e) {
            Log.w(ClipboardHub.TAG, "데스크탑의 그림을 폰 클립보드에 넣지 못함", e);
            return;
        }
        last = "";
        shared = image;
        relay.imageShared();
        forget("phone-", null);
        Log.i(ClipboardHub.TAG, "데스크탑의 그림 → 폰 클립보드 " + image.length() + "바이트");
    }

    /**
     * 폰의 클립보드가 더는 가리키지 않는 데스크탑의 그림과, 앞의 프로세스가 남긴 것을 지운다. 방금 {@code :gpu} 가 적었고 아직 클립보드에 넣지 않은
     * 것은 둔다.
     *
     * @param onPhone 폰의 클립보드가 가리키는 파일의 이름. 우리 것이 아니면 빈 글
     * @param shared  우리가 마지막으로 넣은 것. 없으면 null
     * @param born    이 프로세스가 시작한 때
     */
    static void leave(File folder, String onPhone, File shared, long born) {
        File[] old = folder.listFiles(f -> !f.getName().equals(onPhone) && (f.equals(shared) || f.lastModified() < born));
        if (old != null) for (File o : old) o.delete();
    }

    /** 이제 쓰지 않는 그림을 지운다 */
    private void forget(String prefix, File but) {
        File[] old = folder.listFiles((d, name) -> name.startsWith(prefix) && (but == null || !name.equals(but.getName())));
        if (old != null) for (File o : old) o.delete();
    }
}
