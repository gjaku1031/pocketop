package io.github.gjaku1031.pocketop.capability;

import android.Manifest;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.PackageManager;

/**
 * 안드로이드 17 의 로컬 네트워크 권한 (F-57). 이 앱은 INTERNET 으로 저절로 받으므로 묻지 않는다. 사람이 폰 설정의 '근처 기기' 에서
 * 끄면 mDNS 와 같은 망의 기기로 가는 연결이 막힌다. 127.0.0.1 과 VPN 은 막히지 않는다.
 */
public final class LocalNetwork {
    private LocalNetwork() { }

    /**
     * 폰 설정에서 켜고 끌 수 있는 안드로이드인지.
     *
     * @return 안드로이드 17 이상이면 true
     */
    public static boolean canTurnOff() { return Api.android17(); }

    /**
     * 지금 같은 망의 기기로 갈 수 있는지. 끄면 안드로이드가 앱을 다시 띄우지만 켤 때는 그대로라, 쓸 때마다 묻는다.
     *
     * @param c 아무 Context
     * @return 권한과 앱옵이 둘 다 허용이면 true. 안드로이드 17 아래는 늘 true
     */
    public static boolean allowed(Context c) {
        if (!Api.android17()) return true;
        String permission = Manifest.permission.ACCESS_LOCAL_NETWORK;
        int mode = c.getSystemService(AppOpsManager.class)
                .unsafeCheckOpNoThrow(AppOpsManager.permissionToOp(permission), c.getApplicationInfo().uid, c.getPackageName());
        return allowed(c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED, mode);
    }

    /** 저절로 받은 권한은 사람이 꺼도 '허용됨' 으로 남고 앱옵만 막힌다 (F-57). 그래서 둘 다 본다 */
    static boolean allowed(boolean granted, int mode) {
        return granted && mode != AppOpsManager.MODE_IGNORED && mode != AppOpsManager.MODE_ERRORED;
    }
}
