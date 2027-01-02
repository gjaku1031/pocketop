package io.github.gjaku1031.pocketop.log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 어느 로그 줄이 보고에 들어가도 되는지 (ADR-0047). 적힌 것만 들어간다: 새 태그는 여기 적기 전에는 나가지 않는다.
 * 값을 지우는 일은 {@link Redactor} 가 한다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 * 문제 보고({@code report.AndroidReport}·{@code report.GuestLogs}·{@code report.Report})가 섹션마다 이 판정으로 줄을 고른다.
 */
public final class LogPick {
    /**
     * 우리 앱의 태그. 일부러 뺀 것: 친 키를 적는 Pocketop·PocketopKeys·PocketopPhoneTerm, 터미널 글의 PocketopGhostty·PocketopSession, 알림 제목의
     * PocketopNotice, 명령의 인자와 답이 든 PocketopCommand, 주소를 적는 PocketopWeb·PocketopConnect·PocketopDesktopBar, 클립보드의 PocketopClip, 사용자 파일 이름의 PocketopBackup
     */
    static final Set<String> APP = Set.of("PocketopAudio", "PocketopCamera", "PocketopCapability", "PocketopConnectRace", "PocketopGui",
            "PocketopKeyGrab", "PocketopKeyboard", "PocketopMedia", "PocketopMemory", "PocketopMic", "PocketopMonitor", "PocketopMoonlight", "PocketopPacesetter",
            "PocketopPhoneDark", "PocketopPresentation", "PocketopQuit", "PocketopRefresh", "PocketopReport", "PocketopService", "PocketopShellInput", "PocketopUpdate", "PocketopVm", "Fonts");
    static final Set<String> CRASH = Set.of("AndroidRuntime", "DEBUG");

    /** 앱의 ID: 로그에 나오는 다른 앱의 이름과 가른다 */
    static final String PACKAGE = io.github.gjaku1031.pocketop.BuildConfig.APPLICATION_ID;

    /** logcat -v threadtime (uid 칸이 있을 수도 있다) */
    private static final Pattern LINE = Pattern.compile("(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3})\\d*\\s+(?:\\S+\\s+)?\\d+\\s+\\d+\\s+[VDIWEF]\\s+(.*?)\\s*: (.*)");

    private LogPick() { }

    /**
     * 줄의 시각.
     *
     * @param line logcat {@code -v threadtime} 한 줄
     * @return {@code MM-dd HH:mm:ss.SSS}, logcat 줄이 아니면 null
     */
    public static String time(String line) {
        Matcher m = LINE.matcher(line);
        return m.matches() ? m.group(1) : null;
    }

    /**
     * 앱 로그 섹션에 담을 줄인지: logcat 줄이고 태그가 {@link #APP} 에 적힌 것.
     *
     * @param line logcat {@code -v threadtime} 한 줄
     * @return 담아도 되면 true. logcat 꼴이 아니면 false
     */
    public static boolean app(String line) { return tagged(line, APP); }

    /**
     * 크래시 섹션에 담을 줄인지: 태그가 {@code AndroidRuntime}(Java 예외)·{@code DEBUG}(네이티브 tombstone) 인 것.
     *
     * @param line logcat {@code -v threadtime} 한 줄
     * @return 담아도 되면 true
     */
    public static boolean crash(String line) { return tagged(line, CRASH); }

    /** 두른 값이 모니터나 키보드·마우스의 이름 그대로인 태그 */
    private static final Set<String> NAMES = Set.of("PocketopConnectRace", "PocketopMonitor", "PocketopPacesetter", "PocketopPresentation", "PocketopShellInput");
    /** 소리 장치의 열쇠 "종류:이름" ({@code AudioOut.key}, {@code MicChoice.key}) */
    private static final Pattern SOUND_KEY = Pattern.compile("\\[\\d+:(.+)]$");

    /**
     * 로그가 두른 값에서 얻는 기기의 이름. 보고를 만들 때 이미 뽑은 기기는 안드로이드가 이름을 주지 않는다(모니터를 뽑다 죽은 크래시):
     * 한 줄이라도 둘렀으면 두르지 않은 줄에서도 지울 수 있다. 창의 제목과 명령은 흔한 말이 많아 얻지 않는다.
     *
     * @param lines 한 섹션의 logcat 줄들. {@link #app} 에 드는 줄만 본다
     * @return 지울 이름들 (순서대로, 겹칠 수 있다). 없으면 빈 목록
     */
    public static List<String> names(List<String> lines) {
        List<String> out = new ArrayList<>();
        for (String l : lines) {
            if (!app(l)) continue;
            for (String v : Masked.in(l)) {
                Matcher m = SOUND_KEY.matcher(v);
                if (m.find()) out.add(m.group(1));
                else if (tagged(l, NAMES)) out.add(v);
            }
        }
        return out;
    }

    private static boolean tagged(String line, Set<String> tags) {
        Matcher m = LINE.matcher(line);
        return m.matches() && tags.contains(m.group(2));
    }

    /**
     * 문라이트의 날짜별 기록({@code moonlight/log/})에서 스트림이 나빠진 까닭과 연결의 길만. logcat 과 꼴이 다르다: 태그가 없고 수준 한 글자뿐이다.
     * 나머지(10초마다의 수)는 앱 로그의 최근 30분에 있다
     *
     * @param line 문라이트 기록 한 줄
     * @return "나빠짐:"·"스트림 길:" 줄이면 true
     */
    public static boolean stream(String line) { return STREAM.matcher(line).find(); }

    @NotShown("기록의 줄머리")
    private static final Pattern STREAM = Pattern.compile("^\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3} [IWE] (?:나빠짐|스트림 길): ");

    /**
     * 가상 머신의 기록({@code pocketop vm log} 가 읽는 것)에서 앱이 켜고 끈 차례, 설치와 부팅의 걸음, 디스크와 화면 장치의 커널 줄만. 콘솔에는 사람이 깐
     * 서비스와 프로그램의 이름도 찍히므로 그 밖의 줄은 담지 않는다. 디스크 검사의 말에는 파일 이름이 든다
     *
     * @param line 콘솔 한 줄
     * @return 담아도 되면 true
     */
    public static boolean ubuntu(String line) { return UBUNTU.matcher(line).find() && !PROGRAM.matcher(line).find(); }

    @NotShown("기록의 줄머리")
    private static final Pattern UBUNTU = Pattern.compile("^(?:\\[pocketop \\d\\d:\\d\\d:\\d\\d\\] |pocketop: (?!install running |e2fsck |e2undo)|"
            + "\\[ *\\d+\\.\\d+\\] (?:Kernel panic|Internal error|Unable to handle|rcu: INFO|pocketop_\\w+: |EXT4-fs|JBD2|I/O error|Buffer I/O))");
    /** 커널이 프로그램의 이름을 적은 줄 */
    @NotShown("기록의 낱말")
    private static final Pattern PROGRAM = Pattern.compile("(?i)\\bcomm\\b|\\(\\d+\\) 에게");
}
