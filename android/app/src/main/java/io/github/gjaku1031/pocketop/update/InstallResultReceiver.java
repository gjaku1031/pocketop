package io.github.gjaku1031.pocketop.update;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** PackageInstaller 세션 결과를 받는다 (Updater.install 이 만든 PendingIntent). 내보내지 않는 수신기라 이 앱만 보낸다 */
public class InstallResultReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        Updater.get(c).onInstallResult(c, SystemInstaller.result(intent));
    }
}
