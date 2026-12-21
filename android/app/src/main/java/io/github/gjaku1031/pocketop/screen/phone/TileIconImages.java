package io.github.gjaku1031.pocketop.screen.phone;

import android.graphics.ImageDecoder;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.util.Log;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 홈 타일의 아이콘 이미지를 읽어 둔다 (사용자 12-15, {@link TileIconFiles}). 그릴 칸의 크기로 줄여 읽는다: 움직이는 그림도 장마다 그 크기로 풀어
 * 여럿이 움직여도 메모리와 CPU 가 작다. 언제 움직일지는 그리는 격자가 정한다 ({@link TileGrid#setImages}). 메인 스레드 전용.
 */
final class TileIconImages implements TileGrid.Images {
    /** 읽는 일은 하나씩: 홈을 처음 그릴 때 여럿이 한꺼번에 풀리지 않게 */
    private static final ExecutorService READS = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-tile-icon"));

    private final File dir;
    private final Handler main;
    private final Runnable loaded;
    /** 이름 → 읽은 것. 읽는 중이거나 읽지 못한 것은 빈 칸 */
    private final Map<String, Drawable[]> known = new HashMap<>();

    /** @param loaded 그림 하나를 읽었다 (다시 그린다) */
    TileIconImages(File dir, Handler main, Runnable loaded) {
        this.dir = dir;
        this.main = main;
        this.loaded = loaded;
    }

    @Override public Drawable get(String name, int px) {
        Drawable[] had = known.get(name);
        if (had != null) return had[0];
        Drawable[] slot = new Drawable[1];
        known.put(name, slot);
        File f = new File(dir, name);
        READS.execute(() -> {
            Drawable d = read(f, px);
            if (d != null) main.post(() -> {
                if (known.get(name) != slot) return;   // 그새 바뀌어 잊었다: 새로 읽는 것이 그린다
                slot[0] = d;
                loaded.run();
            });
        });
        return null;
    }

    /** 그 이름의 그림이 바뀌었거나 지워졌다: 다음에 그릴 때 다시 읽는다 */
    void forget(String name) { known.remove(name); }

    private static Drawable read(File f, int px) {
        try {
            Drawable d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(f), (decoder, info, source) -> {
                // 칸을 가운데로 잘라 채우므로 짧은 변이 칸에 맞으면 된다. 키우지는 않는다
                int w = info.getSize().getWidth(), h = info.getSize().getHeight(), shortest = Math.min(w, h);
                if (px > 0 && shortest > px) decoder.setTargetSize(Math.max(1, (int) ((long) w * px / shortest)), Math.max(1, (int) ((long) h * px / shortest)));
            });
            // 그림이 정한 반복 횟수가 끝나도 멈춘 채로 두지 않는다: 아이콘이다
            if (d instanceof AnimatedImageDrawable a) a.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
            return d;
        } catch (IOException | RuntimeException e) {
            Log.w(PocketopActivity.TAG, "타일 아이콘 이미지를 읽지 못해 기본 아이콘을 그림: " + f.getName(), e);
            return null;
        }
    }
}
