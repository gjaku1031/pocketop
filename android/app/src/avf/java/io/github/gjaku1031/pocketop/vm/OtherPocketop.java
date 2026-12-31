package io.github.gjaku1031.pocketop.vm;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.util.Log;

import java.io.IOException;

/**
 * 지금 판의 Pocketop 이 이 폰에서 켜져 있는지. 앱 ID 가 달라 두 판이 한 폰에 깔리고, 함께 켜지면 모니터의 주사율과 키보드·마우스를 다툰다.
 * <p>
 * 안드로이드는 다른 앱이 켜져 있는지 말해 주지 않지만, 지금 판은 세션이 켜져 있는 동안 폰 전체에 하나뿐인 이름으로 주소 열기를 듣는다. 이미 깔린 판도
 * 그러므로 그쪽을 고칠 일이 없다. avf 판은 이 이름을 쓰지 않는다.
 */
final class OtherPocketop {
    /** 지금 판의 {@code HookGuest.OPEN} */
    static final String NAME = "pocketop-open";

    private OtherPocketop() { }

    /** @return 켜져 있으면 true. 알 수 없으면 false */
    static boolean on() {
        try (LocalSocket s = new LocalSocket()) {
            s.connect(new LocalSocketAddress(NAME));
            return true;   // 저쪽이 uid 를 보고 끊는다
        } catch (IOException e) {
            boolean there = there(e.getMessage());
            if (there) Log.i("PocketopVm", "지금 판의 Pocketop 이 켜져 있음: " + e.getMessage());
            return there;
        }
    }

    /** 듣는 쪽이 없으면 "Connection refused" 다. 있는데 안드로이드가 앱 사이를 막으면 "Permission denied" 다 */
    static boolean there(String failed) { return failed != null && failed.contains("denied"); }
}
