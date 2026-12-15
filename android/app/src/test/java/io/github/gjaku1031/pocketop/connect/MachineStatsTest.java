package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 머신 probe 출력(guest/assets/linux/pocketop-machine-probe) 읽기 (#372). 값은 devbox 에서 돌린 출력을 셈하기 쉽게 고친 것 */
public class MachineStatsTest {
    /** 두 번의 /proc 사이 0.5초: CPU 20% (코어 0 은 40%, 1 은 0%), 망 ↓100K/s ↑2K/s */
    public static final String SAMPLE = String.join("\n",
            "@t0",
            "@stat",
            "cpu  100 0 100 700 100 0 0 0 0 0",
            "cpu0 50 0 50 350 50 0 0 0 0 0",
            "cpu1 50 0 50 350 50 0 0 0 0 0",
            "@net",
            "Inter-|   Receive                                                |  Transmit",
            " face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed",
            "    lo:  999999     10    0    0    0     0          0         0   999999      10    0    0    0     0       0          0",
            "  eth0:    1000     10    0    0    0     0          0         0     2000      10    0    0    0     0       0          0",
            "@uptime",
            "266400.00 900000.00",
            "@t1",
            "@stat",
            "cpu  150 0 150 1050 150 0 0 0 0 0",
            "cpu0 100 0 100 500 50 0 0 0 0 0",
            "cpu1 50 0 50 550 100 0 0 0 0 0",
            "@net",
            "Inter-|   Receive                                                |  Transmit",
            " face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed",
            "    lo: 1999999     10    0    0    0     0          0         0  1999999      10    0    0    0     0       0          0",
            "  eth0:   52200     10    0    0    0     0          0         0     3024      10    0    0    0     0       0          0",
            "@uptime",
            "266400.50 900001.00",
            "@mem",
            "MemTotal:       24547204 kB",
            "MemAvailable:   14599484 kB",
            "SwapTotal:       8388604 kB",
            "SwapFree:        5256532 kB",
            "@load",
            "0.63 0.64 0.80 1/600 758746",
            "@disk",
            "/dev/sda1        202051056 93542100 108492572      47% /",
            "@os",
            "Ubuntu 26.04.1 LTS",
            "@herdr",
            "1",
            "@ts-self",
            "100." + "64.0.7    devbox            me@  linux    -",
            "@ts-peer",
            "100." + "64.0.8    my-phone    me@  android  active; direct 203.0.113.91:49739, tx 586533552 rx 603297276",
            "@end", "");

    @Test
    void 두_번의_proc_stat_사이로_CPU_와_코어별_사용률() {
        MachineStats s = MachineStats.parse(SAMPLE);
        assertEquals(0.2, s.cpu, 1e-9);
        assertEquals(2, s.cores.length);
        assertEquals(0.4, s.cores[0], 1e-9);
        assertEquals(0.0, s.cores[1], 1e-9);
    }

    @Test
    void 망은_lo_를_빼고_uptime_차이로_나눈다() {
        MachineStats s = MachineStats.parse(SAMPLE);
        assertEquals(102400, s.rxBps, 1e-6);
        assertEquals(2048, s.txBps, 1e-6);
        assertEquals("100K/s", MachineStats.rate(s.rxBps));
        assertEquals("2K/s", MachineStats.rate(s.txBps));
    }

    @Test
    void 메모리_스왑_디스크_load_가동_OS_herdr() {
        MachineStats s = MachineStats.parse(SAMPLE);
        assertEquals("41%", MachineStats.pct(s.memFrac()));
        assertEquals("37%", MachineStats.pct(s.swapFrac()));
        assertEquals("46%", MachineStats.pct(s.diskFrac()));
        assertEquals(0.63, s.load1, 0);
        assertEquals(0.80, s.load15, 0);
        assertEquals(266400.5, s.uptimeSec, 0);
        assertEquals("Ubuntu 26.04.1 LTS", s.os);
        assertEquals(1, s.herdrSessions);
        assertEquals("23G", MachineStats.size(s.memTotalKb));
        assertEquals("193G", MachineStats.size(s.diskTotalKb));
    }

    @Test
    void Tailscale_이름_IP_와_폰까지의_길() {
        MachineStats s = MachineStats.parse(SAMPLE);
        assertEquals("devbox", s.tsName);
        assertEquals("100." + "64.0.7", s.tsIp);
        assertEquals(MachineStats.Path.DIRECT, s.tsPath);
        assertEquals(MachineStats.Path.RELAY, MachineStats.path("192.0.2.3 phone u@ android active; relay \"tok\", tx 1 rx 2"));
        assertEquals(MachineStats.Path.UNKNOWN, MachineStats.path("192.0.2.3 phone u@ android idle, tx 1 rx 2"));
        assertTrue(MachineStats.isTailscaleIp("100." + "64.0.1"));
        assertTrue(MachineStats.isTailscaleIp("100." + "127.255.255"));
        assertFalse(MachineStats.isTailscaleIp("100." + "128.0.1"));
        assertFalse(MachineStats.isTailscaleIp("10." + "0.0.1"));
        assertFalse(MachineStats.isTailscaleIp("100.64.0"));
    }

    @Test
    void 빠진_칸은_모름이고_다른_칸은_그대로() {
        MachineStats empty = MachineStats.parse(null);
        assertTrue(Double.isNaN(empty.cpu));
        assertTrue(Double.isNaN(empty.memFrac()));
        assertTrue(Double.isNaN(empty.rxBps));
        assertEquals(-1, empty.herdrSessions);
        assertEquals("", empty.tsIp);
        assertEquals(0, empty.cores.length);
        // tailscale·herdr 가 없는 머신 (칸 머리만): 나머지는 읽는다
        String bare = SAMPLE.substring(0, SAMPLE.indexOf("@herdr")) + "@herdr\n@ts-self\n@end\n";
        MachineStats s = MachineStats.parse(bare);
        assertEquals(-1, s.herdrSessions);
        assertEquals("", s.tsName);
        assertEquals(MachineStats.Path.UNKNOWN, s.tsPath);
        assertEquals(0.2, s.cpu, 1e-9);
    }

    @Test
    void 크기와_속도_글() {
        assertEquals("512M", MachineStats.size(512 * 1024));
        assertEquals("1.5G", MachineStats.size(1536 * 1024));
        assertEquals("—", MachineStats.size(-1));
        assertEquals("900B/s", MachineStats.rate(900));
        assertEquals("1.5M/s", MachineStats.rate(1.5 * 1024 * 1024));
        assertEquals("—", MachineStats.pct(Double.NaN));
    }
}
