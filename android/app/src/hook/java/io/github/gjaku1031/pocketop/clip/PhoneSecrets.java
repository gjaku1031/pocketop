package io.github.gjaku1031.pocketop.clip;

import android.content.ClipDescription;

/** 폰에서 복사한 것 가운데 데스크탑에 넘기지 않는 글. 지금 판은 모두 넘긴다 (ADR-0079 의 3). avf 판의 짝은 {@code src/avf} 에 있다 */
final class PhoneSecrets {
    private PhoneSecrets() { }

    /** @return 넘기지 않으면 true */
    static boolean stays(ClipDescription d) { return false; }
}
