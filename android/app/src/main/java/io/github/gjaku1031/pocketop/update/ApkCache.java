package io.github.gjaku1031.pocketop.update;

import android.util.Log;

import java.io.File;

/** 받은 APK 를 두는 앱 캐시 폴더 (cache/update/pocketop-N.apk). {@link GitHubSource} 가 받고 {@link SystemInstaller} 가 읽는다 */
final class ApkCache {
    final File dir;

    ApkCache(File dir) { this.dir = dir; }

    File file(Release r) { return new File(dir, "pocketop-" + r.versionCode + ".apk"); }

    void clear() {
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (!f.delete()) Log.w(Updater.TAG, "옛 APK 를 못 지움: " + f.getName());
    }
}
