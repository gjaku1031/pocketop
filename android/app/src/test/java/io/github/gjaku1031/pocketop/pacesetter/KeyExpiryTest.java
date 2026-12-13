package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 페어링한 키가 7일 뒤에 풀리지 않게 0 을 넣는 때 (#72) */
class KeyExpiryTest {
    @Test
    void 값이_없거나_7일이면_0_을_넣는다() {
        assertTrue(KeyExpiry.due(true, true, true, null), "없으면 안드로이드는 7일로 본다");
        assertTrue(KeyExpiry.due(true, true, true, "604800000"), "개발자 옵션을 끄면 설정 앱이 이 값을 넣는다");
    }

    @Test
    void 이미_0_이면_다시_넣지_않는다() {
        assertFalse(KeyExpiry.due(true, true, true, "0"), "넣은 것이 낸 바뀜 소식에 또 넣지 않는다");
    }

    @Test
    void 쓰지_않거나_페어링하지_않았거나_권한이_없으면_건드리지_않는다() {
        assertFalse(KeyExpiry.due(false, true, true, "604800000"), "무선 디버깅 쓰기를 껐다");
        assertFalse(KeyExpiry.due(true, false, true, "604800000"), "지킬 키가 없다");
        assertFalse(KeyExpiry.due(true, true, false, "604800000"));
    }
}
