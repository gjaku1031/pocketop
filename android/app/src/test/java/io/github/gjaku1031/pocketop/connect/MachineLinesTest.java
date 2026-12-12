package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 연결 창의 머신 두 줄 (#372): 1줄 오른쪽 지연, 2줄 고정 열 */
class MachineLinesTest {
    @Test
    void 열은_주소_Tailscale_OS_CPU_RAM() {
        MachineStats s = MachineStats.parse(MachineStatsTest.SAMPLE);
        assertArrayEquals(new String[]{"dev.example.com", "100." + "64.0.7 직결", "Ubuntu 26.04.1 LTS", "CPU 20%", "RAM 41%"},
                MachineLines.columns("dev.example.com", s, false));
    }

    @Test
    void 모르는_값은_같은_자리에_자리표시() {
        assertArrayEquals(new String[]{"—", "—", "—", "—", "—"}, MachineLines.columns(null, null, false));
        assertArrayEquals(new String[]{"192.0.2.5", "—", "—", "—", "—"}, MachineLines.columns("192.0.2.5", null, false));
    }

    @Test
    void Windows_는_OS_열에_알리고_CPU_RAM_은_비운다() {
        assertArrayEquals(new String[]{"win-pc", "—", "Windows", "", ""}, MachineLines.columns("win-pc", null, true));
    }

    @Test
    void 오른쪽은_지연_또는_상태() {
        assertEquals("38ms", MachineLines.right(SshCheck.State.OK, 38));
        assertEquals("됨", MachineLines.right(SshCheck.State.OK, -1));
        assertEquals("닿지 않음", MachineLines.right(SshCheck.State.UNREACHABLE, -1));
        assertEquals("—", MachineLines.right(null, -1));
    }
}
