package io.github.gjaku1031.pocketop.screen.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.util.Log;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 홈 타일의 게스트 그림 (즐겨찾기 앱 타일이 그 앱의 아이콘으로 쓴다). 이름은 그림의 게스트 경로다.
 * 게스트의 프로그램이 바꿀 수 있으므로 읽을 때마다 크기와 자리를 다시 본다. 메인 스레드 전용.
 */
final class GuestPictures implements TileGrid.Pictures {
    /** 아이콘 그림의 가장 큰 변 */
    private static final int MAX = 512;
    /** 그림 파일의 상한. {@link #MAX} 안의 그림은 압축하지 않아도 이보다 훨씬 작다 */
    private static final int MOST_BYTES = 16 << 20;

    private final Handler main;
    private final Runnable loaded;
    /** 읽는 중이거나 읽지 못한 것은 null 로 든다 */
    private final Map<String, Bitmap> known = new HashMap<>();

    /** @param loaded 그림 하나를 읽었다 (다시 그린다) */
    GuestPictures(Handler main, Runnable loaded) {
        this.main = main;
        this.loaded = loaded;
    }

    @Override public Bitmap get(String path) {
        if (known.containsKey(path)) return known.get(path);
        known.put(path, null);
        new Thread(() -> {
            Bitmap b = read(path);
            if (b != null) main.post(() -> {
                known.put(path, b);
                loaded.run();
            });
        }, "pocketop-guest-picture").start();
        return null;
    }

    private static Bitmap read(String path) {
        try {
            byte[] file = Guest.get().read(path, MOST_BYTES, false);
            if (file == null) throw new IOException("없음");
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(file, 0, file.length, o);
            if (o.outWidth <= 0 || o.outWidth > MAX || o.outHeight > MAX) throw new IOException("크기 " + o.outWidth + "x" + o.outHeight);
            return BitmapFactory.decodeByteArray(file, 0, file.length);
        } catch (IOException e) {
            Log.w(PocketopActivity.TAG, "게스트의 그림을 쓸 수 없어 기본 아이콘을 그림: " + path, e);
            return null;
        }
    }
}
