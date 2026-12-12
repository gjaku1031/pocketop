package io.github.gjaku1031.pocketop.capability;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;

/**
 * 안드로이드 17 의 로컬 네트워크 권한 (#110, F-57). 이 앱은 INTERNET 으로 저절로 받으므로 묻지 않는다. 사람이 폰 설정의 '근처 기기' 에서
 * 끄면 mDNS 와 같은 망의 기기로 가는 연결이 막힌다. 127.0.0.1 과 VPN 은 막히지 않는다.
 */
public final class LocalNetwork {
    private LocalNetwork() { }

    /** 폰 설정에서 켜고 끌 수 있는 안드로이드인가 */
    public static boolean canTurnOff() { return Api.android17(); }

    /** 지금 쓸 수 있나. 끄면 안드로이드가 앱을 다시 띄우지만 켤 때는 그대로라, 쓸 때마다 묻는다 */
    public static boolean allowed(Context c) {
        return !Api.android17() || c.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED;
    }
}
