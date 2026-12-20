package io.github.gjaku1031.pocketop.screen.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Wallpaper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 폰 화면의 배경 사진 (설정 › 모양). 갤러리에서 고른 사진을 작게 줄이고 흐려 앱의 폴더에 두고({@link Wallpaper#keep}), 그 이름을
 * {@link PocketopSettings#PHONE_WALLPAPER} 에 적는다. 앞의 그림은 지운다. 모니터 바탕은 KDE 의 바탕화면 설정에서 한다 (ADR-0069, PRD 결정 114).
 * 파일 일은 한 줄로 차례대로 한다: 메인 스레드에서 하지 않는다
 */
public final class PhoneWallpaper {
    private static final String TAG = "PocketopWallpaper";
    /** 읽을 때의 긴 변. 저장하는 그림은 이보다 훨씬 작다 ({@link Wallpaper}) */
    private static final int SIDE = 1024;
    private static final java.util.concurrent.ExecutorService WRITES =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-wallpaper"));

    private PhoneWallpaper() { }

    /**
     * 고른 사진을 배경으로 한다. 끝나면 설정 반영 표가 폰 화면을 다시 칠한다.
     *
     * @param c      아무 Context (앱의 것을 쓴다)
     * @param photo  사진 선택기가 준 주소. 곧 못 쓰게 되어도 된다: 바로 읽는다
     * @param failed 할 수 없었을 때 사람에게 보일 글을 받는다 (메인 스레드에서)
     */
    static void pick(Context c, Uri photo, Consumer<String> failed) {
        Context app = c.getApplicationContext();
        WRITES.execute(() -> {
            File tmp = null;
            try {
                tmp = File.createTempFile("wallpaper-", ".jpg", app.getCacheDir());
                jpeg(app, photo, tmp);
                File dir = PocketopSettings.wallpapers(app);
                String name = Wallpaper.keep(dir, tmp);
                put(app, name);
                Wallpaper.keepOnly(dir, Set.of(name));
            } catch (IOException e) {
                String why = FailureText.of(TAG, Texts.get(R.string.setting_picture_failed), e);
                new Handler(Looper.getMainLooper()).post(() -> failed.accept(why));
            } finally {
                if (tmp != null && tmp.exists() && !tmp.delete()) Log.w(TAG, "사본을 지우지 못함");
            }
        });
    }

    /**
     * 배경 사진을 없앤다: 바탕색만 칠한다.
     *
     * @param c 아무 Context
     */
    public static void clear(Context c) {
        Context app = c.getApplicationContext();
        WRITES.execute(() -> {
            put(app, "");
            Wallpaper.keepOnly(PocketopSettings.wallpapers(app), Set.of());
        });
    }

    private static void put(Context app, String name) {
        new PocketopSettings(app).setString(PocketopSettings.PHONE_WALLPAPER, name);
        new Handler(Looper.getMainLooper()).post(() -> SettingEffects.of(app).changed(PocketopSettings.PHONE_WALLPAPER));
    }

    /** 늘 다시 만든다: HEIC 와 넓은 색, 돌려 찍은 표시를 맞추고, 찍은 곳 같은 정보는 버린다 */
    private static void jpeg(Context app, Uri uri, File to) throws IOException {
        Bitmap b;
        try {
            b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.getContentResolver(), uri), (d, info, source) -> {
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                long w = info.getSize().getWidth(), h = info.getSize().getHeight(), side = Math.max(w, h);
                if (side > SIDE) d.setTargetSize((int) Math.max(1, w * SIDE / side), (int) Math.max(1, h * SIDE / side));
            });
        } catch (ImageDecoder.DecodeException e) {
            throw new ShownFailure(Texts.get(R.string.setting_picture_bad), e);
        } catch (RuntimeException e) {
            throw new IOException("그림을 준 앱의 실패", e);   // 권한이 사라졌을 때와, 그 앱이 던진 것
        }
        try (OutputStream out = new FileOutputStream(to)) {
            if (!b.compress(Bitmap.CompressFormat.JPEG, 92, out)) throw new IOException("그림을 적지 못함");
        } finally {
            b.recycle();
        }
    }
}
