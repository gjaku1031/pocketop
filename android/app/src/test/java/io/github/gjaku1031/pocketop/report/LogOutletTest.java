package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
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
        // PocketopActivity 는 백업 파일의 자리를 고르는 창, ReportPage 는 저장한 보고의 공유.
        // AndroidAskPort 는 확장이 준 글(4096자까지)을 사람이 폰 모달에서 보고 내보낼 때만 (ADR-0048): 앱의 로그를 읽지 않고 파일도 싣지 않는다
        assertEquals(Set.of("AndroidReport.java", "Backup.java"), having("MediaStore\\.(?:Downloads|Files)\\.|openOutputStream\\("));
        assertEquals(Set.of("AndroidAskPort.java", "PocketopActivity.java", "ReportPage.java"), having("ACTION_SEND|ACTION_CREATE_DOCUMENT"));
        // DebugFiles 는 보고를 지나지 않는다: adb 로 붙은 진단 도구만 읽는 앱 전용 자리이고, 개발자 옵션을 켜야 쓰고 끄면 지운다 (ADR-0039)
        assertEquals(Set.of("DebugFiles.java"), having("getExternal(?:Files|Cache|Media|StoragePublic)\\w*\\("));
    }

    @Test void logcat_을_읽는_곳은_보고와_log_read_뿐이다() throws IOException {
        assertEquals(Set.of("AndroidReport.java", "PocketopMcp.java"), having("\"logcat\""));
        assertEquals(Set.of("DeepDiagnosis.java"), having("\"logcat -"));
    }

    /** 기기의 이름을 얻는 부름 */
    private static final Pattern NAME = Pattern.compile("(?:\\.getProductName\\(\\)|\\.getServiceName\\(\\)|\\.getAlias\\(\\)|\\b(?:d|now|display|dev|device|monitor|info)\\.getName\\(\\)"
            + "|\\b(?:ext|seen|id|s)\\.name\\(\\)|\\b(?:pc|one)\\.name\\b|MicChoice\\.label\\(|\\bAudioOut\\.(?:label|key)\\(|\\bentry\\.label\\b|CameraList\\.label\\()(?!\\.isEmpty\\(\\))");
    /** 로그에 적히는 자리. ShownText 는 화면과 로그에 같이 나간다 */
    private static final Pattern SAID = Pattern.compile("\\bLog\\.[vdiwe]\\(|\\b(?:note|log|say|report)\\(|\\bseen\\.add\\([^;]*\" |\\bShownText\\.of\\(");
    private static final Pattern COVER = Pattern.compile("Masked\\.of\\(|new ShownText\\.Name\\(|names\\.clean\\(");
    private static final Pattern SET = Pattern.compile("(?:^|\\s)(\\w+) = (.*)", Pattern.DOTALL);

    /** 코드 한 파일에서 기기의 이름을 두르지 않고 적는 문장. 이름을 담은 변수와 그것으로 만든 변수도 따라간다 */
    private static List<String> bare(String code) {
        List<String> all = new ArrayList<>(), out = new ArrayList<>();
        for (String s : code.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\n\"]*(?=\n)", "").split("[;{}]")) all.add(uncovered(s).replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "\" \""));
        Set<String> named = new TreeSet<>();
        for (int before = -1; before != named.size(); ) {
            before = named.size();
            for (String s : all) {
                Matcher m = SET.matcher(s);
                if (m.find() && names(m.group(2), named)) named.add(m.group(1));
            }
        }
        for (String s : all) if (SAID.matcher(s).find() && names(s, named)) out.add(s.trim().replaceAll("\\s+", " "));
        return out;
    }

    private static boolean names(String s, Set<String> named) {
        return NAME.matcher(s).find() || named.stream().anyMatch(v -> Pattern.compile("(?<![\\w.])" + v + "\\b(?!\\()").matcher(s).find());
    }

    /** 두른 것을 괄호째 뺀 문장 */
    private static String uncovered(String s) {
        for (Matcher m; (m = COVER.matcher(s)).find(); ) {
            int at = m.end();
            for (int open = 1; at < s.length() && open > 0; at++) open += s.charAt(at) == '(' ? 1 : s.charAt(at) == ')' ? -1 : 0;
            s = s.substring(0, m.start()) + "\"\"" + s.substring(at);
        }
        return s;
    }

    /** 크래시 보고는 사람이 보지 않고 나간다. 이름을 로그에 그대로 적으면 실패한다: {@link Masked#of} 나 ShownText.Name 으로 두른다 */
    @Test void 기기의_이름은_로그에서_두른다() throws IOException {
        Map<String, List<String>> found = new TreeMap<>();
        try (Stream<Path> all = Files.walk(SRC)) {
            for (Path f : (Iterable<Path>) all.filter(x -> x.toString().endsWith(".java"))::iterator) {
                List<String> bare = bare(Files.readString(f));
                if (!bare.isEmpty()) found.put(f.getFileName().toString(), bare);
            }
        }
        assertEquals(Map.of(), found);
    }

    /** 위의 검사가 정말 잡는지: 실제로 새던 꼴과 변수를 거친 꼴 */
    @Test void 두르지_않은_이름을_찾아낸다() {
        for (String leak : List.of("Log.i(TAG, \"출력: \" + d.getProductName());",
                "Object name = ext.name().isEmpty() ? \"모니터\" : ext.name();\nString target = name + \" (1)\";\nnote(t, \"외부 화면: \" + target);",
                "detail = ShownText.of(R.string.x, ext.name(), 1);",
                "Log.i(TAG, Masked.of(d.getName()) + \" \" + d.getName());",
                "seen.add(s.name() + \" → \" + s.port());"))
            assertFalse(bare(leak).isEmpty(), leak);
        for (String fine : List.of("Log.i(TAG, \"출력: \" + Masked.of(d.getProductName()) + \" 켬\");", "Object name = new ShownText.Name(ext.name());\nnote(t, \"화면: \" + name);",
                "label.setText(d.getName());", "Log.i(TAG, \"이름 d.getName() 은 글 안이다\");"))
            assertEquals(List.of(), bare(fine), fine);
    }

    /** 이름을 얻는 자리가 늘면 실패한다. 로그에 어떻게 적는지 보고, 새 종류의 기기면 {@link AndroidNames} 에도 더한 뒤 여기 적는다 */
    @Test void 기기의_이름을_얻는_곳() throws IOException {
        assertEquals(Set.of("AndroidNames.java", "AudioOut.java", "MicIn.java"), having("\\.getProductName\\(\\)"));
        assertEquals(Set.of("AdbPorts.java"), having("\\.getServiceName\\(\\)"));
        assertEquals(Set.of("AndroidNames.java", "MonitorPresentation.java"), having("\\.getDeviceProductInfo\\(\\)"));
        assertEquals(Set.of("AndroidNames.java"), having("\\bBluetoothDevice\\b|\\.getBondedDevices\\("));
        assertEquals(Set.of("PacesetterFlow.java"), having("SfDump\\.externalDisplay\\("));
        assertEquals(Set.of("AndroidNames.java", "AndroidPhoneScreenSources.java", "AndroidStreamEngine.java", "ConnectRace.java", "PocketopActivity.java", "MonitorFeed.java", "MonitorPacesetter.java",
                "MonitorPresentation.java"), having("(?s)\\b(?:Display|InputDevice)\\b.*\\.getName\\(\\)"));
    }

    /** 문제 보고, 깊은 진단, 크래시 보고가 같은 거름을 쓴다 */
    @Test void 거르는_것을_만드는_곳은_하나다() throws IOException {
        assertEquals(Set.of("KnownNames.java", "Redactor.java"), having("new Redactor\\("));
        assertEquals(Set.of("AndroidReport.java"), having("KnownNames\\.redactor\\("));
        assertEquals(Set.of("AndroidCrash.java", "DeepDiagnosis.java"), having("AndroidReport\\.redactor\\("));
        assertTrue(Files.readString(SRC.resolve("report/AndroidReport.java")).contains("return Report.of(head, s, redactor(app));"));
    }

    @Test void 로그_내보내기는_문제_보고를_저장한다() throws IOException {
        assertTrue(Files.readString(SRC.resolve("PocketopMcp.java")).contains("AndroidReport.save(app, AndroidReport.collect(app, monitor))"));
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
