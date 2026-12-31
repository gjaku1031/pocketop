package io.github.gjaku1031.pocketop.clip;

import android.content.ClipDescription;
import android.util.Log;

import io.github.gjaku1031.pocketop.connectrace.ClipDoor;

/** 폰에서 복사한 것 가운데 데스크탑에 넘기지 않는 글: 복사한 앱이 비밀로 표시한 것. 데스크탑의 것은 게스트의 {@code pocketop-clip} 이 거른다 */
final class PhoneSecrets {
    private PhoneSecrets() { }

    /** @return 넘기지 않으면 true */
    static boolean stays(ClipDescription d) {
        if (d.getExtras() == null || !d.getExtras().getBoolean(ClipDoor.SENSITIVE)) return false;
        Log.i(ClipboardHub.TAG, "폰 클립보드: 비밀로 표시되어 넘기지 않음");
        return true;
    }
}
