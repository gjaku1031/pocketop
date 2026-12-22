package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.limelight.binding.video.MediaCodecDecoderRenderer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 디코더 복구 횟수 (본가 PR #1650): 드문드문 난 오류를 잘 넘겼으면 처음부터 센다. 진짜 디코더는 폰에서만 돌아, 생성자를 부르지 않고 만든
 * 렌더러에 "프레임 하나가 나왔다" 만 알려 본다.
 */
class DecoderRecoveryCountTest {
    private static final int NONE = 0, RESTART = 2;
    private MediaCodecDecoderRenderer renderer;

    private static Field field(String name) throws Exception {
        Field f = MediaCodecDecoderRenderer.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @BeforeEach void 렌더러() throws Exception {
        // 안드로이드의 컴파일 바탕에는 sun.misc 가 없어 이름으로 부른다 (시험은 JDK 에서 돈다)
        Class<?> type = Class.forName("sun.misc.Unsafe");
        Field unsafe = type.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        renderer = (MediaCodecDecoderRenderer) type.getMethod("allocateInstance", Class.class).invoke(unsafe.get(null), MediaCodecDecoderRenderer.class);
        field("codecRecoveryMonitor").set(renderer, new Object());
        field("codecRecoveryType").set(renderer, new AtomicInteger(NONE));
    }

    private void frames(int n) throws Exception {
        Method out = MediaCodecDecoderRenderer.class.getDeclaredMethod("pocketopFrameOut", long.class);
        out.setAccessible(true);
        for (int i = 0; i < n; i++) out.invoke(renderer, i * 16_667L);
    }

    @Test void 복구_뒤_60장이_나오면_횟수를_처음부터_센다() throws Exception {
        field("codecRecoveryAttempts").set(renderer, 10);   // 다음 오류면 영상을 포기할 참
        field("initialExceptionTimestamp").set(renderer, 5L);
        frames(59);
        assertEquals(10, field("codecRecoveryAttempts").get(renderer), "59장까지는 아직");
        frames(1);
        assertEquals(0, field("codecRecoveryAttempts").get(renderer));
        assertNull(field("initialException").get(renderer), "앞 오류의 기억도 지운다: 남기면 다음 오류를 되풀이로 본다");
        assertEquals(0L, field("initialExceptionTimestamp").get(renderer));
    }

    @Test void 복구를_기다리는_동안에는_지우지_않는다() throws Exception {
        field("codecRecoveryAttempts").set(renderer, 3);
        ((AtomicInteger) field("codecRecoveryType").get(renderer)).set(RESTART);
        frames(100);
        assertEquals(3, field("codecRecoveryAttempts").get(renderer), "또 오류가 났다: 이어서 센다");
    }
}
