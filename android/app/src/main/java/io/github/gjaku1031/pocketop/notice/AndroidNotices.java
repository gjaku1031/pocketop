package io.github.gjaku1031.pocketop.notice;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Deck 알림의 안드로이드 쪽 한 벌. 프로세스에 하나이고 메인 프로세스에서만 부른다 */
public final class AndroidNotices {
    private static final String TAG = "DeckNotice";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static AndroidNotices instance;

    public static synchronized AndroidNotices of(Context c) {
        if (instance == null) instance = new AndroidNotices(c.getApplicationContext());
        return instance;
    }

    public final Notices notices;
    public final SystemNotice system;
    public final UnlockSkip skip = new UnlockSkip(BuildConfig.DEBUG);

    private AndroidNotices(Context app) {
        notices = new Notices(System::currentTimeMillis, store(new File(app.getFilesDir(), "notices.json")));
        system = new SystemNotice(app, notices);
    }

    private static PastNotices.Store store(File f) {
        File tmp = new File(f.getPath() + ".new");
        return new PastNotices.Store() {
            @Override public String load() {
                try {
                    return f.isFile() ? new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : null;
                } catch (IOException e) {
                    Log.w(TAG, "지난 알림을 읽지 못함", e);
                    return null;
                }
            }

            @Override public void save(String text) {
                try {
                    Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    Log.w(TAG, "지난 알림을 저장하지 못함", e);
                }
            }
        };
    }
}
