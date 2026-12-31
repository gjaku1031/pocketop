package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 게스트가 Pocketop 마이크를 쓰는지 pactl 출력으로 가리기 (#420) */
class MicDemandTest {
    private static final String SOURCES = "0\tpocketop.monitor\tmodule-pipe-sink.c\ts16le 2ch 48000Hz\tIDLE\n"
            + "1\tpocketop_mic\tmodule-pipe-source.c\ts16le 1ch 48000Hz\tRUNNING\n";

    /** pactl list source-outputs 의 한 덩이 (LC_ALL=C) */
    private static String output(int n, int source, String mediaName, String binary) {
        return "Source Output #" + n + "\n"
                + "\tDriver: protocol-native.c\n\tOwner Module: 8\n\tClient: 9\n\tSource: " + source + "\n"
                + "\tSample Specification: float32le 1ch 48000Hz\n\tCorked: no\n\tMute: no\n"
                + "\tProperties:\n"
                + "\t\tmedia.name = \"" + mediaName + "\"\n"
                + "\t\tapplication.name = \"Chromium\"\n"
                + (binary == null ? "" : "\t\tapplication.process.binary = \"" + binary + "\"\n");
    }

    @Test void Pocketop_마이크에_붙은_녹음만_센다() {
        String out = SOURCES + "--\n"
                + output(4, 1, "RecordStream", "chrome")              // Chrome 이 Pocketop 마이크를
                + output(5, 0, "Peak detect", "pavucontrol")           // 음량 막대가 출력 monitor 를
                + output(6, 1, "PlasmaPA-VolumeMonitor", "plasmashell"); // KDE 소리 위젯 막대가 Pocketop 마이크를 (T5)
        MicDemand.Users u = MicDemand.users(out);
        assertEquals(1, u.count);
        assertEquals("chrome", u.app());
    }

    @Test void 이름은_실행_파일_없으면_앱_이름_여럿이면_잇는다() {
        MicDemand.Users u = MicDemand.users(SOURCES + "--\n" + output(4, 1, "RecordStream", null) + output(7, 1, "rec", "obs")
                + output(8, 1, "RecordStream", "obs"));
        assertEquals(3, u.count);
        assertEquals(List.of("Chromium", "obs"), u.apps);
        assertEquals("Chromium, obs", u.app());
    }

    @Test void 녹음_스트림이_없으면_0() {
        assertEquals(0, MicDemand.users(SOURCES + "--\n").count);
        assertNull(MicDemand.users(SOURCES + "--\n").app());
        assertEquals(0, MicDemand.users(SOURCES + "--\n" + output(5, 0, "RecordStream", "x")).count, "monitor 만이면 켜지 않는다");
        assertEquals(0, MicDemand.users(SOURCES + "--\n" + output(6, 1, "PlasmaPA-VolumeMonitor", "plasmashell")).count,
                "KDE 음량 막대만이면 켜지 않는다");
    }

    @Test void pulse_가_없거나_소스가_없으면_0() {
        assertEquals(0, MicDemand.users("Connection failure: Connection refused\n--\nConnection failure: Connection refused\n").count);
        assertEquals(0, MicDemand.users("0\tpocketop.monitor\tmodule-pipe-sink.c\ts16le 2ch 48000Hz\tIDLE\n--\n" + output(3, 1, "x", "y")).count,
                "pocketop_mic 가 없으면 아무 스트림도 세지 않는다");
    }

    @Test void peak_detect_가리기() {
        assertTrue(MicDemand.peakDetect("Peak detect"));
        assertTrue(MicDemand.peakDetect("PlasmaPA-VolumeMonitor"));
        assertFalse(MicDemand.peakDetect("RecordStream"));
        assertFalse(MicDemand.peakDetect(null));
    }

    @Test void 감시가_다시_셀_줄() {
        assertTrue(PulseWatch.relevant(PulseWatch.SYNC));
        assertTrue(PulseWatch.relevant("Event 'new' on source-output #4"));
        assertTrue(PulseWatch.relevant("Event 'remove' on source-output #4"));
        assertTrue(PulseWatch.relevant("Event 'new' on source #2"));
        assertFalse(PulseWatch.relevant("Event 'change' on sink #0"));
        assertFalse(PulseWatch.relevant("Event 'new' on sink-input #7"), "소리 내보내기는 마이크와 상관없다");
        assertFalse(PulseWatch.relevant("Event 'change' on source-output #4"), "녹음 중 AGC·음량 바뀜마다 다시 세지 않는다");
        assertFalse(PulseWatch.relevant("Event 'change' on source #2"));
    }

    /** 감시를 멈추면(bash 에 TERM) 그 아래 pactl subscribe 도 죽는다: 가짜 pactl 로 게스트 명령을 그대로 돌려 본다 */
    @Test void 감시를_멈추면_pactl_도_죽는다() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("micwatch");
        java.nio.file.Path pid = dir.resolve("pid");
        java.nio.file.Path pactl = dir.resolve("pactl");
        java.nio.file.Files.write(pactl, ("#!/bin/bash\n[ \"$1\" = subscribe ] || exit 0\necho $$ > " + pid + "\nexec sleep 300\n").getBytes());
        pactl.toFile().setExecutable(true);
        ProcessBuilder pb = new ProcessBuilder("/bin/bash", "-c", PulseWatch.SUBSCRIBE);
        pb.environment().put("PATH", dir + ":/usr/bin:/bin");
        pb.redirectErrorStream(true);
        Process p = pb.start();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
            assertEquals(PulseWatch.SYNC, r.readLine());
            long until = System.currentTimeMillis() + 5000;
            while (!java.nio.file.Files.exists(pid) || java.nio.file.Files.readAllLines(pid).isEmpty()) {
                assertTrue(System.currentTimeMillis() < until, "가짜 pactl subscribe 가 뜨지 않음");
                Thread.sleep(20);
            }
            long child = Long.parseLong(java.nio.file.Files.readAllLines(pid).get(0).trim());
            p.destroy();
            assertTrue(p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS), "bash 가 끝나야");
            // (안드로이드 단위 시험의 java 에는 ProcessHandle 이 없다: /proc 으로 본다. 좀비는 끝난 셈)
            until = System.currentTimeMillis() + 5000;
            while (alive(child)) {
                assertTrue(System.currentTimeMillis() < until, "pactl subscribe 가 고아로 남음");
                Thread.sleep(20);
            }
        } finally {
            p.destroyForcibly();
        }
    }

    private static boolean alive(long pid) {
        try {
            String st = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("/proc/" + pid + "/stat")));
            return !st.substring(st.lastIndexOf(')') + 2).startsWith("Z");
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Test void 소스가_있는지_알린다() {
        assertEquals(Boolean.TRUE, MicDemand.users("0\tpocketop.monitor\tmodule-pipe-sink.c\ts16le 2ch 48000Hz\tIDLE\n"
                + "1\tpocketop_mic\tmodule-pipe-source.c\ts16le 1ch 48000Hz\tRUNNING\n--\n").source);
        assertEquals(Boolean.FALSE, MicDemand.users("0\tpocketop.monitor\tmodule-pipe-sink.c\ts16le 2ch 48000Hz\tIDLE\n--\n").source,
                "module-pipe-source 가 실패하면 소스 목록에 pocketop_mic 이 없다 (#420 실기 12-06)");
        assertNull(MicDemand.users("Connection failure: Connection refused\n--\n").source, "pactl 이 붙지 못하면 모른다");
    }

    @Test void 소스에_이어지지_않은_녹음이_있으면_다_센_것이_아니다() {
        assertTrue(MicDemand.users(SOURCES + "--\n" + output(4, 1, "RecordStream", "chrome")).settled);
        assertTrue(MicDemand.users(SOURCES + "--\n").settled);
        String late = output(5, 1, "RecordStream", "chrome").replace("Source: 1", "Source: 4294967295");
        assertFalse(MicDemand.users(SOURCES + "--\n" + late).settled);
        assertFalse(MicDemand.users(SOURCES + "--\n" + late + output(4, 1, "RecordStream", "obs")).settled);
        assertTrue(MicDemand.users(SOURCES + "--\n" + late.replace("RecordStream", "Peak detect")).settled);
        assertFalse(MicDemand.users("Connection failure: Connection refused\n--\n").settled);
    }

    /** 소리 서버가 죽으면(pactl subscribe 가 끝나면) 다시 붙기 전에 그것을 말한다 */
    @Test void 감시가_끊기면_말한다() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("micgone");
        java.nio.file.Path pactl = dir.resolve("pactl");
        java.nio.file.Files.write(pactl, "#!/bin/bash\nexit 0\n".getBytes());
        pactl.toFile().setExecutable(true);
        ProcessBuilder pb = new ProcessBuilder("/bin/bash", "-c", PulseWatch.SUBSCRIBE);
        pb.environment().put("PATH", dir + ":/usr/bin:/bin");
        Process p = pb.start();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
            for (int i = 0; i < 2; i++) {
                assertEquals(PulseWatch.SYNC, r.readLine());
                assertEquals(PulseWatch.GONE, r.readLine());
            }
        } finally {
            p.destroy();
        }
    }

    @Test void 질의는_영어_머리말로_나눔_줄을_넣어() {
        assertTrue(MicDemand.QUERY.contains("LC_ALL=C"));
        assertTrue(MicDemand.QUERY.contains("echo " + MicDemand.SEPARATOR));
        assertTrue(PulseWatch.SUBSCRIBE.contains("echo " + PulseWatch.SYNC));
    }
}
