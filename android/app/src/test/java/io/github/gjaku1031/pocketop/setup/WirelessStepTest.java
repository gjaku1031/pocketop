package io.github.gjaku1031.pocketop.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;

import org.junit.jupiter.api.Test;

/** 무선 디버깅 단계가 사람이 다음에 할 일 하나를 고르는지 (#26) */
class WirelessStepTest {
    private static WirelessStep step(boolean paired, boolean notices, Known developer, PacesetterStatus pacer) {
        return WirelessStep.of(new WirelessStep.Phone(true, true, paired, true, notices, developer, pacer));
    }

    @Test void 처음이면_알림_개발자_옵션_페어링_차례다() {
        assertEquals(WirelessStep.NO_NOTICES, step(false, false, Known.OFF, PacesetterStatus.NOT_PAIRED), "코드를 넣을 칸이 알림에 있다");
        assertEquals(WirelessStep.DEVELOPER, step(false, true, Known.OFF, PacesetterStatus.NOT_PAIRED));
        assertEquals(WirelessStep.PAIR, step(false, true, Known.ON, PacesetterStatus.NOT_PAIRED));
    }

    @Test void 페어링하는_동안은_일꾼의_상태를_따른다() {
        assertEquals(WirelessStep.PREPARING, step(false, true, Known.ON, PacesetterStatus.INSTALLING));
        assertEquals(WirelessStep.CODE, step(false, true, Known.ON, PacesetterStatus.PAIRING));
        assertEquals(WirelessStep.PAIR, step(false, true, Known.ON, PacesetterStatus.FAILED), "실패하면 다시 누를 수 있다");
    }

    @Test void 이미_페어링한_사람에게는_된_것으로_보인다() {
        assertEquals(WirelessStep.DONE, step(true, false, Known.OFF, PacesetterStatus.NO_MONITOR));
    }

    @Test void 쓸_수_없으면_페어링을_권하지_않는다() {
        assertEquals(WirelessStep.IMPOSSIBLE, WirelessStep.of(new WirelessStep.Phone(false, true, false, true, true, Known.ON, PacesetterStatus.NOT_PAIRED)));
        assertEquals(WirelessStep.NOT_USED, WirelessStep.of(new WirelessStep.Phone(true, false, true, true, true, Known.ON, PacesetterStatus.NOT_USED)));
        assertEquals(WirelessStep.NO_UBUNTU, WirelessStep.of(new WirelessStep.Phone(true, true, false, false, true, Known.ON, PacesetterStatus.NO_GUEST)));
    }

    @Test void 개발자_옵션이_켜졌는지_모르면_막지_않고_페어링으로_간다() {
        assertEquals(WirelessStep.NO_NOTICES, step(false, false, Known.UNKNOWN, PacesetterStatus.NOT_PAIRED), "앞 단계는 그대로");
        assertEquals(WirelessStep.PAIR, step(false, true, Known.UNKNOWN, PacesetterStatus.NOT_PAIRED));
        assertEquals(WirelessStep.CODE, step(false, true, Known.UNKNOWN, PacesetterStatus.PAIRING));
        assertEquals(WirelessStep.DONE, step(true, true, Known.UNKNOWN, PacesetterStatus.PAIRED));
    }
}
