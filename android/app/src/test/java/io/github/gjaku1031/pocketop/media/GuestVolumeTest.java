package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 데스크탑 음량을 게스트 pactl 로 읽고 쓰기 */
class GuestVolumeTest {
    @Test void pactl_출력에서_큰_채널과_음소거를_읽는다() {
        String out = "Volume: front-left: 26214 /  40% / -23.88 dB,   front-right: 19661 /  30% / -31.37 dB\n"
                + "        balance -0.25\n"
                + "Mute: no\n";
        assertArrayEquals(new int[]{26214, 0}, GuestVolume.parse(out));
        assertArrayEquals(new int[]{98304, 1}, GuestVolume.parse("Volume: mono: 98304 / 150% / 10.57 dB\nMute: yes\n"));
    }

    @Test void 못_읽으면_null() {
        assertNull(GuestVolume.parse(""));
        assertNull(GuestVolume.parse("Connection failure: Connection refused\n"));
        assertNull(GuestVolume.parse("No valid command specified.\n"), "get-sink-volume 이 없는 옛 pactl");
        assertNull(GuestVolume.parse("Volume: front-left: 26214 /  40% / -23.88 dB\n"), "음소거 줄이 없으면 반쪽이다");
    }

    @Test void 바꿀_칸만_써_넣는다() {
        assertEquals("pactl set-sink-volume pocketop 30802", GuestVolume.write(30802, null));
        assertEquals("pactl set-sink-mute pocketop 1", GuestVolume.write(null, true));
        assertEquals("pactl set-sink-volume pocketop 0; pactl set-sink-mute pocketop 0", GuestVolume.write(0, false));
        assertTrue(GuestVolume.READ.contains("LC_ALL=C"), "머리말이 번역되지 않게");
    }

    @Test void 출력의_일만_음량을_다시_읽는다() {
        assertTrue(PulseWatch.sinkEvent(PulseWatch.SYNC));
        assertTrue(PulseWatch.sinkEvent("Event 'change' on sink #0"));
        assertTrue(PulseWatch.sinkEvent("Event 'new' on sink #0"));
        assertFalse(PulseWatch.sinkEvent("Event 'change' on sink-input #12"), "프로그램별 음량은 맞추지 않는다");
        assertFalse(PulseWatch.sinkEvent("Event 'change' on source #1"));
        assertFalse(PulseWatch.sinkEvent("Event 'remove' on sink #0"));
        assertFalse(PulseWatch.sinkEvent("Event 'change' on server #-1"));
    }
}
