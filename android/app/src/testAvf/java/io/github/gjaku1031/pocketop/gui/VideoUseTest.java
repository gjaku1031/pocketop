package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 데스크탑을 켤 때마다 영상 해독의 프로세스를 잇거나 놓는다 */
class VideoUseTest {
    private final List<String> did = new ArrayList<>();
    private final VideoUse video = new VideoUse(codecs -> {
        did.add("open " + codecs);
        return () -> did.add("close " + codecs);
    });

    private void expect(String... want) {
        assertEquals(List.of(want), did);
        did.clear();
    }

    @Test void 세션이_뜨지_못한_채_설정을_끄면_같은_이음에서_놓는다() {
        video.settle("h264 av1");
        expect("open h264 av1");
        video.settle("");   // 세션을 다시 켜기 전에 설정을 껐다
        expect("close h264 av1");
        video.close();
        expect();
        video.settle("h264 av1");   // 다시 켰다
        expect("open h264 av1");
    }

    @Test void 같은_것을_다시_말하면_그대로_둔다() {
        video.settle("h264");
        video.settle("h264");
        expect("open h264");
        video.settle("h264 av1");
        expect("close h264", "open h264 av1");
    }

    /** 떠 있는 데스크탑에서 세션을 다시 켜 보다 우분투가 답하지 못한 것이면, 보던 영상을 끊지 않는다 */
    @Test void 모르면_그대로_둔다() {
        video.settle(null);
        expect();
        video.settle("h264");
        video.settle(null);
        expect("open h264");
        video.close();
        expect("close h264");
    }

    @Test void 쓰지_않는_데스크탑은_프로세스를_띄우지_않는다() {
        video.settle("");
        video.close();
        expect();
    }
}
