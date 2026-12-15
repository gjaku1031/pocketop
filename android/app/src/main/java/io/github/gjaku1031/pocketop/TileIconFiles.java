package io.github.gjaku1031.pocketop;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.TileIcons;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 홈 타일의 아이콘 이미지 파일 ({@link TileIcons}, 사용자 12-15): 고른 그림의 사본을 앱 폴더에 두고, 짝을 설정에 적고, 지운다.
 * 파일과 짝을 바꾸는 일은 모두 스레드 하나({@link #WRITES})에서 차례로 한다: 고르기, 기본으로 되돌리기, 확장 제거, 앱이 뜰 때 치우기가 서로 엇갈리지 않게.
 */
public final class TileIconFiles {
    private static final String TAG = "PocketopTileIcon";
    private static final ExecutorService WRITES = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-tile-icon-write"));

    private TileIconFiles() { }

    static File dir(Context c) { return new File(c.getFilesDir(), TileIcons.DIR); }

    /**
     * 고른 그림을 그 타일의 아이콘으로. 움직이는 GIF·WebP 는 받은 그대로({@link TileIcons#MAX_BYTES} 까지), 나머지는 줄여 다시 쓴다.
     * @param tilePx 지금 타일 한 변 (모르면 0)
     * @param saved  메인 스레드에서: 바뀐 파일 이름
     * @param failed 메인 스레드에서: 사람에게 보일 까닭
     */
    static void save(Context c, String id, Uri uri, int tilePx, Consumer<String> saved, Consumer<String> failed) {
        Context app = c.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        WRITES.execute(() -> {
            try {
                String name = write(app, id, uri, tilePx);
                main.post(() -> saved.accept(name));
            } catch (IOException | RuntimeException e) {
                String why = FailureText.of(TAG, Texts.get(R.string.tile_icon_failed), e);
                main.post(() -> failed.accept(why));
            }
        });
    }

    /** 그 타일을 기본 아이콘으로. 짝이 없으면 아무 일 없다. 끝나면 메인 스레드에서 지운 파일 이름 (없었으면 null) */
    static void drop(Context c, String id, Consumer<String> dropped) {
        Context app = c.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        WRITES.execute(() -> {
            PocketopSettings s = new PocketopSettings(app);
            TileIcons now = s.tileIcons();
            String name = now.file(id);
            if (name != null) {
                s.setTileIcons(now.without(id));
                delete(new File(dir(app), name));
                Log.i(TAG, "타일 아이콘 이미지를 지움: " + id);
            }
            main.post(() -> dropped.accept(name));
        });
    }

    /** 지운 확장들의 타일 그림을 지운다. 아무 스레드에서 ({@code extension.Extensions.Port#removed}) */
    public static void dropExtensions(Context c, Collection<String> exts) {
        Context app = c.getApplicationContext();
        List<String> gone = List.copyOf(exts);
        WRITES.execute(() -> {
            PocketopSettings s = new PocketopSettings(app);
            TileIcons now = s.tileIcons(), left = now.withoutExtensions(gone);
            if (left.equals(now)) return;
            s.setTileIcons(left);
            tidy(app, s, id -> false);
            Log.i(TAG, "지운 확장의 타일 아이콘 이미지를 지움: " + gone);
        });
    }

    /**
     * 짝과 폴더를 맞춘다 ({@link TileIcons#tidy}): 앱이 뜰 때. 백업을 복원하면 앱이 다시 뜨므로 옛 백업으로 짝이 없어진 그림도 여기서 지워진다.
     * @param gone 아주 사라진 타일인가 (지운 즐겨찾기)
     */
    static void tidy(Context c, Predicate<String> gone) {
        Context app = c.getApplicationContext();
        WRITES.execute(() -> tidy(app, new PocketopSettings(app), gone));
    }

    private static void tidy(Context app, PocketopSettings s, Predicate<String> gone) {
        File dir = dir(app);
        String[] names = dir.list();
        TileIcons now = s.tileIcons();
        TileIcons.Tidy t = now.tidy(names == null ? List.of() : Arrays.asList(names), gone);
        if (!t.kept().equals(now)) {
            Log.i(TAG, "그림이 없거나 타일이 사라진 짝을 뺌: " + now.ids().size() + " → " + t.kept().ids().size());
            s.setTileIcons(t.kept());
        }
        for (String f : t.delete()) delete(new File(dir, f));
        if (!t.delete().isEmpty()) Log.i(TAG, "짝이 없는 타일 그림 " + t.delete().size() + "개를 지움");
    }

    // ================= 사본 만들기 =================
    private static String write(Context app, String id, Uri uri, int tilePx) throws IOException {
        ContentResolver cr = app.getContentResolver();
        byte[] head;
        try (InputStream in = open(cr, uri)) { head = upTo(in, TileIcons.HEAD); }
        TileIcons.Kind kind = TileIcons.Kind.sniff(head);
        File dir = dir(app);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함: " + dir);
        File part = File.createTempFile("icon", TileIcons.PART, dir);
        try {
            TileIcons.Kind saved;
            if (kind != null && kind.mayMove()) {
                byte[] all;
                try (InputStream in = open(cr, uri)) { all = upTo(in, TileIcons.MAX_BYTES + 1); }
                if (all.length > TileIcons.MAX_BYTES) throw new ShownFailure(Texts.get(R.string.tile_icon_too_big, TileIcons.MAX_BYTES >> 20));
                if (moves(all)) {
                    Files.write(part.toPath(), all);
                    saved = kind;
                } else {
                    saved = still(ImageDecoder.createSource(ByteBuffer.wrap(all)), part, tilePx);
                }
            } else {
                saved = still(ImageDecoder.createSource(cr, uri), part, tilePx);
            }
            return keep(app, id, part, saved);
        } finally {
            delete(part);
        }
    }

    private static InputStream open(ContentResolver cr, Uri uri) throws IOException {
        try {
            InputStream in = cr.openInputStream(uri);
            if (in == null) throw new IOException("그림을 준 앱이 아무것도 주지 않음");
            return in;
        } catch (SecurityException e) {
            throw new IOException("그림을 준 앱의 권한이 사라짐", e);
        }
    }

    /** 앞에서 max 바이트까지 (InputStream.readNBytes 는 안드로이드 13 부터다) */
    private static byte[] upTo(InputStream in, int max) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(Math.min(max, 1 << 16));
        byte[] buf = new byte[Math.min(max, 1 << 16)];
        int n;
        while (out.size() < max && (n = in.read(buf, 0, Math.min(buf.length, max - out.size()))) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    /** 움직이는 그림인가: 첫 장만 작게 풀어 본다 */
    private static boolean moves(byte[] all) throws IOException {
        try {
            return ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(all)), (d, info, source) -> d.setTargetSize(1, 1)) instanceof AnimatedImageDrawable;
        } catch (ImageDecoder.DecodeException e) {
            throw new ShownFailure(Texts.get(R.string.setting_picture_bad), e);
        }
    }

    /** 정지 그림을 타일에 맞게 줄여 다시 쓴다. 투명한 곳이 있으면 PNG, 아니면 JPEG */
    private static TileIcons.Kind still(ImageDecoder.Source src, File to, int tilePx) throws IOException {
        int side = TileIcons.stillSide(tilePx);
        Bitmap b;
        try {
            b = ImageDecoder.decodeBitmap(src, (d, info, source) -> {
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                int[] fit = TileIcons.fit(info.getSize().getWidth(), info.getSize().getHeight(), side);
                d.setTargetSize(fit[0], fit[1]);
            });
        } catch (ImageDecoder.DecodeException e) {
            throw new ShownFailure(Texts.get(R.string.setting_picture_bad), e);
        } catch (RuntimeException e) {
            throw new IOException("그림을 준 앱의 실패", e);   // 권한이 사라졌을 때와, 그 앱이 던진 것
        }
        TileIcons.Kind kind = b.hasAlpha() ? TileIcons.Kind.PNG : TileIcons.Kind.JPEG;
        try (OutputStream out = new FileOutputStream(to)) {
            if (!b.compress(kind == TileIcons.Kind.PNG ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 90, out)) throw new IOException("그림을 적지 못함");
        } finally {
            b.recycle();
        }
        return kind;
    }

    /** 다 쓴 사본을 제 이름으로 옮기고 짝을 적는다. 앞의 그림의 종류가 달랐으면 그 파일을 지운다 */
    private static String keep(Context app, String id, File part, TileIcons.Kind kind) throws IOException {
        PocketopSettings s = new PocketopSettings(app);
        TileIcons now = s.tileIcons(), next = now.with(id, kind);
        if (next == null) throw new ShownFailure(Texts.get(R.string.tile_icon_full));
        String name = TileIcons.fileName(id, kind), old = now.file(id);
        Files.move(part.toPath(), new File(dir(app), name).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        s.setTileIcons(next);
        if (old != null && !old.equals(name)) delete(new File(dir(app), old));
        Log.i(TAG, "타일 아이콘 이미지를 바꿈: " + id + " (" + kind.ext + ", " + new File(dir(app), name).length() + " 바이트)");
        return name;
    }

    private static void delete(File f) {
        try {
            Files.deleteIfExists(f.toPath());
        } catch (IOException e) {
            Log.w(TAG, "타일 그림을 지우지 못함: " + f.getName(), e);
        }
    }
}
