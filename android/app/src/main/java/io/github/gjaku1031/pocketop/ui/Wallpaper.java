package io.github.gjaku1031.pocketop.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.UUID;

/**
 * 폰 화면의 배경 그림 (기획서 8.7). 넣을 때 작게 줄이고 흐려서 앱의 폴더에 둔다: 폰 화면을 세울 때 메인 스레드는 작은 파일 하나만 읽고,
 * 그림을 준 확장이 사라져도 남는다. 파일의 이름은 내용에서 나오므로 같은 그림은 같은 이름이고, 이름이 다르면 그림이 다르다.
 * 그릴 때는 글이 읽힐 만큼 바탕색을 덮는다 ({@link PocketopColors#veil})
 */
public final class Wallpaper extends Drawable {
    private static final String TAG = "Wallpaper";
    /** 저장하는 그림의 긴 변. 흐린 그림이라 화면만큼 크지 않아도 된다 */
    private static final int SIDE = 240;
    /** 흐리는 반지름. 저장하는 그림의 픽셀로 */
    private static final int BLUR = 4;
    /** 세 번 고르면 눈에는 부드러운 흐림(가우스)과 같다 */
    private static final int PASSES = 3;

    private final Bitmap picture;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF to = new RectF();

    private Wallpaper(Bitmap picture) { this.picture = picture; }

    /**
     * 저장하는 이름의 꼴. 빈 글은 '없음' 이다
     *
     * @param name 설정에 저장된 이름
     * @return UUID.png 꼴이거나 빈 글이면 참
     */
    public static boolean valid(String name) { return name.matches("([0-9a-f-]{36}\\.png)?"); }

    /**
     * 그림을 폴더에 넣는다. 메인 스레드에서 부르지 않는다
     *
     * @param folder 배경 그림 폴더
     * @param image  고른 그림 파일
     * @return 설정 {@code phoneWallpaper} 에 둘 이름
     * @throws IOException 그림을 읽지 못했거나 쓰지 못했다
     */
    public static String keep(File folder, File image) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(image.getPath(), o);
        int side = Math.max(o.outWidth, o.outHeight);
        if (side <= 0) throw new IOException("그림을 읽지 못함: " + image);
        o.inJustDecodeBounds = false;
        for (o.inSampleSize = 1; side / (o.inSampleSize * 2) >= SIDE * 2; ) o.inSampleSize *= 2;
        Bitmap read = BitmapFactory.decodeFile(image.getPath(), o);
        if (read == null) throw new IOException("그림을 읽지 못함: " + image);
        float f = Math.min(1f, (float) SIDE / Math.max(read.getWidth(), read.getHeight()));
        int w = Math.max(1, Math.round(read.getWidth() * f)), h = Math.max(1, Math.round(read.getHeight() * f));
        Bitmap small = Bitmap.createScaledBitmap(read, w, h, true);
        int[] px = new int[w * h];
        small.getPixels(px, 0, w, 0, 0, w, h);
        for (int n = 0; n < PASSES; n++) blur(px, w, h, BLUR);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, png);
        String name = UUID.nameUUIDFromBytes(png.toByteArray()) + ".png";
        Path part = Files.createDirectories(folder.toPath()).resolve("part");
        Files.write(part, png.toByteArray());
        Files.move(part, folder.toPath().resolve(name), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return name;
    }

    /**
     * 그 이름들만 남기고 지운다
     *
     * @param folder 배경 그림 폴더
     * @param names  남길 이름들
     */
    public static void keepOnly(File folder, Set<String> names) {
        File[] files = folder.listFiles((d, n) -> !names.contains(n));
        if (files != null) for (File f : files) if (!f.delete()) Log.w(TAG, "쓰지 않는 배경 그림을 지우지 못함: " + f.getName());
    }

    /**
     * 그 이름의 그림에 바탕색을 덮은 것. 없거나 읽지 못하면 null (바탕색만 칠하면 된다)
     *
     * @param folder 배경 그림 폴더
     * @param name   설정에 저장된 이름 (빈 글이면 없음)
     * @param colors 화면 색 벌 (덮을 바탕색)
     * @return 배경, 또는 null
     */
    public static Wallpaper open(File folder, String name, PocketopColors colors) {
        if (name.isEmpty() || !valid(name)) return null;
        Bitmap b = BitmapFactory.decodeFile(new File(folder, name).getPath());
        if (b == null) {
            Log.w(TAG, "배경 그림이 없음: " + name);
            return null;
        }
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        cover(px, colors);
        return new Wallpaper(Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888));
    }

    /** 글이 읽힐 만큼 바탕색을 덮는다 */
    static void cover(int[] px, PocketopColors colors) {
        int low = 0xFFFFFFFF, high = 0xFF000000;
        for (int c : px) for (int s = 16; s >= 0; s -= 8) {
            int v = c >> s & 0xFF;
            if (v < (low >> s & 0xFF)) low = low & ~(0xFF << s) | v << s;
            if (v > (high >> s & 0xFF)) high = high & ~(0xFF << s) | v << s;
        }
        int back = colors.get(PocketopColors.Shade.BACKGROUND);
        float f = colors.veil(low, high);
        for (int n = 0; n < px.length; n++) px[n] = PocketopColors.mix(px[n], back, f);
    }

    /** 가로로 한 번, 세로로 한 번 둘레의 평균으로. 가장자리 밖은 가장자리의 색이 이어진 것으로 본다. 비치는 곳은 없어진다 */
    static void blur(int[] px, int w, int h, int radius) {
        for (int y = 0; y < h; y++) line(px, y * w, 1, w, radius);
        for (int x = 0; x < w; x++) line(px, x, w, h, radius);
    }

    private static void line(int[] px, int at, int step, int n, int radius) {
        int[] from = new int[n];
        for (int i = 0; i < n; i++) from[i] = px[at + i * step];
        int size = 2 * radius + 1, r = 0, g = 0, b = 0;
        for (int i = -radius; i <= radius; i++) {
            int c = from[clamp(i, n)];
            r += c >> 16 & 0xFF; g += c >> 8 & 0xFF; b += c & 0xFF;
        }
        for (int i = 0; i < n; i++) {
            px[at + i * step] = 0xFF000000 | (r + radius) / size << 16 | (g + radius) / size << 8 | (b + radius) / size;
            int in = from[clamp(i + radius + 1, n)], out = from[clamp(i - radius, n)];
            r += (in >> 16 & 0xFF) - (out >> 16 & 0xFF); g += (in >> 8 & 0xFF) - (out >> 8 & 0xFF); b += (in & 0xFF) - (out & 0xFF);
        }
    }

    private static int clamp(int i, int n) { return Math.max(0, Math.min(n - 1, i)); }

    /** 비율을 지키며 채우고 넘치는 쪽은 자른다 */
    @Override public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height(), f = Math.max(w / picture.getWidth(), h / picture.getHeight());
        float x = picture.getWidth() * f / 2, y = picture.getHeight() * f / 2;
        to.set(getBounds().exactCenterX() - x, getBounds().exactCenterY() - y, getBounds().exactCenterX() + x, getBounds().exactCenterY() + y);
        c.save();
        c.clipRect(getBounds());
        c.drawBitmap(picture, null, to, paint);
        c.restore();
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter f) { }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
