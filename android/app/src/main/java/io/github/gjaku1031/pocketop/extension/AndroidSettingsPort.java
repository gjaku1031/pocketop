package io.github.gjaku1031.pocketop.extension;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.BackupEntries;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** {@link ExtensionSettings} 의 폰 쪽 */
public final class AndroidSettingsPort implements ExtensionSettings.Port {
    private static final String PENDING = "pendingApply";

    /** 폰의 그림을 옮길 때 긴 변의 상한 (px): 4K 모니터를 채우고 조금 남는다 */
    private static final int SIDE = 4096;

    private final Context app;
    private final SharedPreferences prefs;
    private final Services services;
    private final Actions actions;

    private AndroidSettingsPort(Context app, Services services, Actions actions) {
        this.app = app;
        prefs = app.getSharedPreferences("pocketop-extensions", Context.MODE_PRIVATE);
        this.services = services;
        this.actions = actions;
    }

    /** @param failed 값은 저장됐지만 apply 가 안 됐다 (아무 스레드에서) */
    public static ExtensionSettings settings(Context app, Declared declared, Services services, Actions actions, AndroidPhoneStore pocketop, Consumer<ExtensionSetting> failed) {
        return new ExtensionSettings(declared, new SettingStore(new File(LinuxRuntime.hostHome())),
                new SettingStore(new File(app.getFilesDir(), PhoneRecords.DIR + "/" + PhoneRecords.HOME)),
                new SettingStore(new File(app.getFilesDir(), BackupEntries.BACKGROUND)), new WallpaperTurns(pocketop), new AndroidSettingsPort(app, services, actions), failed);
    }

    @Override public boolean ready(String ext) { return services.ready(ext); }
    @Override public void apply(ExtensionRun run, String value, IntConsumer ended) { actions.apply(run, value, ended); }
    @Override public void hang(String ext, String image, boolean latest, IntConsumer ended) {
        List<String> args = new ArrayList<>(List.of("wallpaper", ext));
        if (!image.isEmpty()) args.add(image);
        if (latest) args.add("--latest");
        new Thread(() -> {
            int code = -1;
            File out = null;
            try {
                out = File.createTempFile("wallpaper-", ".out", app.getCacheDir());
                code = new GuestEngine((a, to) -> AndroidExtensionPort.engine(a).redirectErrorStream(true).redirectInput(new File("/dev/null")).redirectOutput(to).start())
                        .run(out, p -> { }, args.toArray(new String[0])).end().ordinal();
            } catch (IOException | InterruptedException e) {
                Log.w(Extensions.TAG, ext + " 의 배경화면을 걸지 못함", e);
            } finally {
                if (out != null && !out.delete()) Log.w(Extensions.TAG, "엔진의 출력을 지우지 못함");
            }
            ended.accept(code);
        }, "pocketop-wallpaper").start();
    }
    @Override public Set<String> pending() { return new TreeSet<>(prefs.getStringSet(PENDING, Set.of())); }
    @Override public void pending(Set<String> keys) { prefs.edit().putStringSet(PENDING, keys).apply(); }
    @Override public File scratch() { return app.getCacheDir(); }

    /** 늘 다시 만든다: 우분투의 프로그램은 HEIC 와 넓은 색, 돌려 찍은 표시를 모르는 것이 많고, 찍은 곳 같은 정보가 확장에 가지 않는다 */
    @Override public void jpeg(String uri, File to) throws IOException {
        Bitmap b;
        try {
            b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.getContentResolver(), Uri.parse(uri)), (d, info, source) -> {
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
