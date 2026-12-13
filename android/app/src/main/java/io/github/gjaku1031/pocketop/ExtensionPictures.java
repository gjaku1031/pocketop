package io.github.gjaku1031.pocketop;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 확장 타일의 아이콘 그림 (#40). 이름은 그림의 게스트 경로다: 설치 폴더가 판마다 달라서 올린 뒤에 앞 판의 그림이 남지 않는다.
 * 그림은 깔 때 검사했지만 깔린 뒤에 게스트의 프로그램이 바꿀 수 있으므로 읽을 때마다 크기와 자리를 다시 본다. 메인 스레드 전용.
 */
final class ExtensionPictures implements TileGrid.Pictures {
    /** 규격 2장의 아이콘 크기 ({@code Bundle.MAX_ICON}) */
    private static final int MAX = 512;

    private final Handler main;
    private final Runnable loaded;
    /** 읽는 중이거나 읽지 못한 것은 null 로 든다 */
    private final Map<String, Bitmap> known = new HashMap<>();

    /** @param loaded 그림 하나를 읽었다 (다시 그린다) */
    ExtensionPictures(Handler main, Runnable loaded) {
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
        }, "deck-ext-picture").start();
        return null;
    }

    private static Bitmap read(String path) {
        File f = new File(LinuxRuntime.root(), path);
        try {
            // 링크를 따라 게스트의 설치 폴더 밖으로 나가지 않는다. 게스트 최상단까지의 길에는 안드로이드의 링크가 있을 수 있다
            if (!f.getCanonicalPath().equals(new File(LinuxRuntime.root().getCanonicalFile(), path).getPath())) throw new IOException("링크");
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0 || o.outWidth > MAX || o.outHeight > MAX) throw new IOException("크기 " + o.outWidth + "x" + o.outHeight);
            return BitmapFactory.decodeFile(f.getPath());
        } catch (IOException e) {
            Log.w(DeckActivity.TAG, "확장의 아이콘을 쓸 수 없어 기본 아이콘을 그림: " + path, e);
            return null;
        }
    }
}
