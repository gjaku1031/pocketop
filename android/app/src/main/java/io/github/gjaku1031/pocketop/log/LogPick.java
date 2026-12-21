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
    static final Set<String> APP = Set.of("PocketopAudio", "PocketopCamera", "PocketopCapability", "PocketopChildLimit", "PocketopConnectRace", "PocketopGuestInstall", "PocketopGui",
            "PocketopKeyGrab", "PocketopKeyboard", "PocketopLayer", "PocketopLinux", "PocketopMedia", "PocketopMemory", "PocketopMic", "PocketopMonitor", "PocketopMoonlight", "PocketopPacesetter",
            "PocketopPresentation", "PocketopQuit", "PocketopRefresh", "PocketopReport", "PocketopService", "PocketopShellInput", "PocketopUpdate", "DroidDeckWayland", "Fonts");
    static final Set<String> CRASH = Set.of("AndroidRuntime", "DEBUG");

    /** 깊은 진단이 읽는 시스템의 태그 가운데 화면의 일만 적는 것 */
    static final Set<String> SYSTEM = Set.of("SurfaceFlinger", "HWComposer", "DisplayDevice", "Scheduler", "VSyncReactor", "RefreshRateSelector", "SDM", "DisplayManagerService",
            "DisplayModeDirector", "LocalDisplayAdapter", "ExternalDisplayPolicy");
    /** 다른 앱의 일도 적는 태그: 우리 이름이 든 줄만 */
    static final Set<String> SYSTEM_OURS = Set.of("ActivityManager", "ActivityTaskManager", "WindowManager", "InputDispatcher", "lowmemorykiller", "libprocessgroup", "Zygote");
    /** 셸 권한으로 도는 우리 상주. 앱의 logcat 에는 보이지 않는다 */
    static final Set<String> RESIDENT = Set.of("PocketopConnectRace", "PocketopShellInput");

    static final String PACKAGE = "io.github.gjaku1031.pocketop";

    /** logcat -v threadtime (uid 칸이 있을 수도 있다) */
    private static final Pattern LINE = Pattern.compile("(\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3})\\d*\\s+(?:\\S+\\s+)?\\d+\\s+\\d+\\s+[VDIWEF]\\s+(.*?)\\s*: (.*)");
    /** 다른 앱의 이름. 안드로이드와 우리 것은 둔다 */
    private static final Pattern OTHER_APP = Pattern.compile("(?<![\\w./])(?!" + Pattern.quote(PACKAGE) + "\\b|android\\.|com\\.android\\.|vendor\\.|org\\.kde\\.)[a-zA-Z]\\w*(?:\\.[a-zA-Z_]\\w*){2,}(?:/[\\w.$]+)?");
    /** 창의 제목과 사람의 글이 실릴 수 있는 줄 */
    private static final Pattern PERSONAL = Pattern.compile("(?i)caption|title|clipboard|klipper|notif|wl_?title|app_?id|clipdata");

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

    /** 때가 그 사이인지. 해가 바뀌는 사이(from 이 to 보다 뒤)면 어느 한쪽이면 된다 */
    static boolean between(String time, String from, String to) {
        if (time == null) return false;
        boolean after = time.compareTo(from) >= 0, before = time.compareTo(to) <= 0;
        return from.compareTo(to) <= 0 ? after && before : after || before;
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

    /** 시스템 logcat 의 줄. 담지 않으면 null. 다른 앱의 이름은 지운다 */
    static String system(String line) {
        Matcher m = LINE.matcher(line);
        if (!m.matches()) return null;
        String tag = m.group(2), text = m.group(3);
        if (RESIDENT.contains(tag)) return line;
        if (PERSONAL.matcher(text).find()) return null;
        if (!SYSTEM.contains(tag) && !(SYSTEM_OURS.contains(tag) && text.contains(PACKAGE))) return null;
        return others(line);
    }

    static String others(String line) { return OTHER_APP.matcher(line).replaceAll("<app>"); }

    /** 깊은 진단의 logcat 인자: 적힌 태그만 청한다. 다른 앱의 글은 우리 프로세스에 오지도 않는다 */
    static String filter() {
        StringBuilder sb = new StringBuilder();
        for (Set<String> tags : java.util.List.of(SYSTEM, SYSTEM_OURS, RESIDENT))
            for (String t : new java.util.TreeSet<>(tags)) sb.append(t).append(":V ");
        return sb.append("'*:S'").toString();
    }

    /**
     * 데스크탑 로그(files/gui/app.log)의 줄. 우분투에서 연 모든 프로그램의 글이 섞이는 파일이라, 데스크탑을 이루는 프로그램이 적은 것만 담는다.
     *
     * @param line 데스크탑 로그 한 줄
     * @return KWin·plasmashell·Pocketop 도우미 등이 적은 줄이고 창 제목·클립보드 같은 개인 낱말이 없으면 true
     */
    public static boolean desktop(String line) { return DESKTOP.matcher(line).find() && !PERSONAL.matcher(line).find(); }

    private static final Pattern DESKTOP = Pattern.compile("^(?:\\[[\\d., :]+\\]\\s*)?(?:kwin\\w*|plasmashell|pocketop-[\\w-]+|startplasma[\\w-]*|kscreen\\w*|ksplash\\w*|kded6|qt\\.qpa\\.\\S+|"
            + "org\\.kde\\.(?:kwin|plasma)\\S*|MESA(?:-\\w+)?|TU|libEGL|dbus-daemon|file:///usr/share/(?:plasma|kwin)\\S*)\\b");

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
     * 컴포지터가 10초마다 적는 셈 (compositor.c, pocketoppace)인지. 앱 로그의 거의 다를 차지해, 보고가 크기를 넘으면 이것부터 덜어 낸다.
     *
     * @param line logcat 한 줄
     * @return 10초 셈 줄이면 true
     */
    public static boolean periodic(String line) { return PERIODIC.matcher(line).find(); }

    @NotShown("기록의 줄머리")
    private static final Pattern PERIODIC = Pattern.compile("DroidDeckWayland\\s*: \\[[\\w-]+\\] (?:last 10 s|최근 10초):");

    /**
     * 컴포지터 로그 섹션에 담을 줄인지: 창 제목·클립보드·알림 같은 개인 낱말이 든 줄만 뺀다.
     *
     * @param line 컴포지터 로그 한 줄
     * @return 담아도 되면 true
     */
    public static boolean compositor(String line) { return !PERSONAL.matcher(line).find(); }
}
