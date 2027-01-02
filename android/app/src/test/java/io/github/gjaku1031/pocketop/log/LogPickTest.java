package io.github.gjaku1031.pocketop.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.github.gjaku1031.pocketop.report.Redactor;

/** 보고에 어느 줄이 들어가는지 (#29): 적힌 것만 */
class LogPickTest {

    private static String line(String tag, String text) { return "12-13 10:20:30.123  1234  1250 I " + tag + ": " + text; }

    @Test
    void 앱_로그는_적힌_태그만() {
        assertTrue(LogPick.app(line("PocketopPacesetter", "상태 APPLIED")));
        assertTrue(LogPick.app(line("PocketopPhoneDark", "폰 화면 켜기: HIDDEN")));
        assertTrue(LogPick.app(line("PocketopGui     ", "컴포지터 시작")));
        // 친 키, 터미널 글, 알림 제목, 명령의 답
        for (String tag : new String[]{"Pocketop", "PocketopKeys", "PocketopPhoneTerm", "PocketopGhostty", "PocketopSession", "PocketopNotice", "PocketopCommand", "PocketopClip", "PocketopWeb", "chromium"})
            assertFalse(LogPick.app(line(tag, "지어낸 글")), tag);
        assertFalse(LogPick.app("--------- beginning of main"));
        // 글에 태그를 흉내 낸 줄
        assertFalse(LogPick.app(line("PocketopKeys", "x I PocketopGui: 지어낸 글")));
    }

    /** 줄은 StreamLog 가 쓰는 꼴이다 (StreamLogTest). 가려도 까닭은 남아야 한다 */
    @Test
    void 스트리밍은_나빠진_때와_연결의_길만_담고_까닭은_가려지지_않는다() {
        String bad = "12-12 18:30:12.123 W 나빠짐: 망 (손실 2번 6장, 늦게 온 것 17, 몰려 온 것 41, 0.15초 넘게 빈 자리 0) · PC (PC 가 건너뛴 것 28, 늦게 보낸 것 3, 한 장에 많게는 35ms)"
                + " | 와이파이 -52dBm, 보냄 866·받음 780Mbps, 5745MHz(채널 149) | VPN 을 지남 | 열 상태 0 | 프레임 기록 bad/20261212-183012-net.csv";
        String way = "12-12 18:20:00.001 I 스트림 길: 와이파이에 묶음 | VPN 꺼짐 | 와이파이 -52dBm, 보냄 866·받음 780Mbps, 5745MHz(채널 149)";
        for (String l : new String[]{bad, way}) {
            assertTrue(LogPick.stream(l), l);
            assertEquals(l, new Redactor(java.util.List.of()).clean(l));
        }
        for (String text : new String[]{"stats 2560x1440 119.9fps", "연결 시작: 지어낸 PC", "상류 알림: 나빠짐: 지어낸 글", "나빠짐 지어낸 글"})
            assertFalse(LogPick.stream("12-12 18:30:12.123 I " + text), text);
        assertFalse(LogPick.stream("나빠짐: 시각 없는 줄"));
    }

    /** 줄은 VmLog 와 게스트의 init 이 쓰는 꼴이다. 가려도 읽을 수 있어야 한다 */
    @Test
    void 가상_머신의_기록은_앱과_설치의_줄과_디스크의_줄만() {
        for (String l : new String[]{"[pocketop 04:16:23] started: 2048 MB, 6 cores, network on", "pocketop: install state=running step=3 of=7 what=desktop",
                "[    1.204311] EXT4-fs (vda): Remounting filesystem read-only", "[   12.000001] pocketop_gpu: 앱의 렌더러가 끊김", "[  300.123456] Kernel panic - not syncing: Attempted to kill init!"}) {
            assertTrue(LogPick.ubuntu(l), l);
            assertEquals(l, new Redactor(java.util.List.of()).clean(l));
        }
        for (String l : new String[]{"[    5.100000] systemd[1]: Started invented.service - 지어낸 서비스.", "[  OK  ] Started invented.service - 지어낸 서비스.", "pocketop: install running desktop percent=3",
                "pocketop: e2fsck -p /dev/vdb = 4: Entry '지어낸 글.txt' in /home/ubuntu", "[  301.000000] EXT4-fs error (device vdb): inode #2: comm invented: reading directory",
                "[  302.000000] pocketop_gpu: invented(321) 에게 줄 GPU 메모리가 없음: 4096 바이트", "[  303.000000] Out of memory: Killed process 321 (invented)", "ubuntu login: 지어낸이"})
            assertFalse(LogPick.ubuntu(l), l);
    }
}
