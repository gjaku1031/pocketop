package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 로그가 가리기를 거치지 않고 폰 밖으로 갈 파일이 되는 길이 없다 (ADR-0047). 코드를 훑어, 파일을 내거나 로그를 읽는 자리가 늘면 실패한다.
 * 늘렸으면 그 길이 {@link Report} 를 지나는지 보고 아래 목록에 적는다.
 */
class LogOutletTest {
    private static final Path SRC = Path.of("src/main/java/io/github/gjaku1031/pocketop");

    private static Set<String> having(String regex) throws IOException {
        Pattern p = Pattern.compile(regex);
        Set<String> out = new TreeSet<>();
        try (Stream<Path> all = Files.walk(SRC)) {
            for (Path f : (Iterable<Path>) all.filter(x -> x.toString().endsWith(".java"))::iterator)
                if (p.matcher(Files.readString(f)).find()) out.add(f.getFileName().toString());
        }
        return out;
    }

    @Test void 다른_앱이_볼_파일을_내는_곳은_보고와_백업뿐이다() throws IOException {
        // DeckActivity 는 백업 파일의 자리를 고르는 창, ReportPage 는 저장한 보고의 공유.
        // AndroidAskPort 는 확장이 준 글(4096자까지)을 사람이 폰 모달에서 보고 내보낼 때만 (ADR-0048): 앱의 로그를 읽지 않고 파일도 싣지 않는다
        assertEquals(Set.of("AndroidReport.java", "Backup.java"), having("MediaStore\\.(?:Downloads|Files)\\.|openOutputStream\\("));
        assertEquals(Set.of("AndroidAskPort.java", "DeckActivity.java", "ReportPage.java"), having("ACTION_SEND|ACTION_CREATE_DOCUMENT"));
        // DebugFiles 는 보고를 지나지 않는다: adb 로 붙은 진단 도구만 읽는 앱 전용 자리이고, 개발자 옵션을 켜야 쓰고 끄면 지운다 (ADR-0039)
        assertEquals(Set.of("DebugFiles.java"), having("getExternal(?:Files|Cache|Media|StoragePublic)\\w*\\("));
    }

    @Test void logcat_을_읽는_곳은_보고와_log_read_뿐이다() throws IOException {
        assertEquals(Set.of("AndroidReport.java", "DeckMcp.java"), having("\"logcat\""));
        assertEquals(Set.of("DeepDiagnosis.java"), having("\"logcat -"));
    }

    /** 크래시 보고는 사람이 보지 않고 나간다. 이름을 얻는 부름이 로그의 줄에 그대로 있으면 실패한다 */
    @Test void 이어폰과_모니터의_이름은_로그에서_두른다() throws IOException {
        Pattern name = Pattern.compile("getProductName\\(\\)|\\b(?:d|now|display)\\.getName\\(\\)|MicChoice\\.label\\(|\\bentry\\.label\\b");
        Set<String> bare = new TreeSet<>();
        try (Stream<Path> all = Files.walk(SRC)) {
            for (Path f : (Iterable<Path>) all.filter(x -> x.toString().endsWith(".java"))::iterator)
                for (String l : Files.readAllLines(f))
                    if (l.contains("Log.") && name.matcher(l.replaceAll("Masked\\.of\\((?:MicChoice\\.label\\(\\w+\\)|[\\w.]+(?:\\(\\))?)", "")).find()) bare.add(f.getFileName() + ": " + l.trim());
        }
        assertEquals(Set.of(), bare);
    }

    @Test void 로그_내보내기는_문제_보고를_저장한다() throws IOException {
        assertTrue(Files.readString(SRC.resolve("DeckMcp.java")).contains("AndroidReport.save(app, AndroidReport.collect(app, monitor))"));
    }

    @Test void 보고는_가리기를_거쳐서만_만들어진다() {
        for (Constructor<?> c : CrashReport.class.getDeclaredConstructors()) assertTrue(Modifier.isPrivate(c.getModifiers()), c.toString());
        for (Constructor<?> c : Report.class.getDeclaredConstructors()) assertTrue(Modifier.isPrivate(c.getModifiers()), c.toString());
    }

    @Test void 서버로_보내는_길은_크래시_보고_하나다() throws IOException {
        assertEquals(Set.of("ReportServer.java"), having(Pattern.quote(ReportServer.ADDRESS)));
        assertEquals(Set.of("AndroidCrash.java"), having("new ReportServer\\("));
        assertTrue(Files.readString(SRC.resolve("report/CrashSender.java")).contains("server.send(r.bytes(), "));
    }

    @Test void 네이티브_크래시의_기록을_여는_곳은_스택만_꺼낸다() throws IOException {
        assertEquals(Set.of("AndroidCrash.java"), having("\\.getTraceInputStream\\("));
        assertTrue(Files.readString(SRC.resolve("report/AndroidCrash.java")).contains("return Tombstone.read(all.toByteArray());"));
    }
}
