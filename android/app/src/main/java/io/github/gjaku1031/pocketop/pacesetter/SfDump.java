package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * dumpsys SurfaceFlinger 읽기. 줄 모양은 이 폰(S24U, Android 17 계열 SF)의 덤프에서 옮겼다.
 * 화면 id 는 SurfaceFlinger 의 물리 화면 id (u64) 다. sfdo 는 i64 로 받는데, 이 폰의 값(≈4.6e18)은 그 안에 든다.
 * 연결 순간 경주의 상주({@code connectrace.ConnectRaceMain})도 쓴다: 셸 uid 의 다른 프로세스라 안드로이드 Context·앱 상태에 기대지 않는다.
 */
public final class SfDump {
    private SfDump() { }

    /** 외부 화면 하나 */
    record Display(long id, String name) {
        String idText() { return Long.toUnsignedString(id); }
    }

    /** "Display <id>" 만 있는 줄이 화면 칸의 머리다. 다른 칸의 "Display <id> (HWC display 0) …" 같은 줄과 구별한다 */
    private static final Pattern HEAD = Pattern.compile("^Display (\\d+)\\s*$");
    /** 안드로이드 13 의 머리 줄: {@code Display <id> (external, "이름")}, 첫 화면은 {@code (internal, primary, "이름")} (DisplayDevice::getDebugName) */
    private static final Pattern HEAD_13 = Pattern.compile("^Display (\\d+) \\((internal|external)(?:, primary)?, \"(.*)\"\\)\\s*$");
    private static final Pattern NAME = Pattern.compile("^\\s+name=\"(.*)\"\\s*$");

    /**
     * {@code dumpsys SurfaceFlinger --displays} (이 옵션을 모르는 SF 는 전체 덤프를 내는데, 같은 칸이 들어 있다)에서
     * {@code connectionType=External} 인 첫 화면 (안드로이드 13 은 머리 줄의 {@code external}). 없으면 null.
     * "HWC display 0 이 아닌 것" 대신 연결 종류를 본다: 그쪽이 덤프에 적힌 뜻 그대로다.
     */
    static Display externalDisplay(String dump) {
        Block b = externalBlock(dump);
        if (b == null) return null;
        String name = b.name();
        for (String line : b.lines()) {
            Matcher n = NAME.matcher(line);
            if (n.matches()) name = n.group(1);
        }
        return new Display(b.id(), name);
    }

    /**
     * SF 가 그 화면에 지금 쓰는 모드.
     *
     * @param hwcId      HWC config 번호 (디스플레이 HAL 의 번호와 같다)
     * @param resolution "2560x1440" 꼴
     * @param hz         vsyncRate (Hz)
     */
    public record ActiveMode(int hwcId, String resolution, double hz) { }

    /** {@code activeMode={id=0, hwcId=0, resolution=2560x1440, vsyncRate=60.00 Hz, …}} */
    private static final Pattern ACTIVE = Pattern.compile(
            "^\\s+activeMode=\\{id=\\d+, hwcId=(\\d+), resolution=(\\d+x\\d+), vsyncRate=([0-9.]+) Hz\\b.*$");

    /**
     * 외부 화면의 {@code activeMode} (연결 순간 경주가 이겼는지 — SF 가 모니터를 어느 모드로 읽었나).
     *
     * @param dump {@code dumpsys SurfaceFlinger --displays} 의 출력
     * @return 그 모드. 외부 화면이 없거나 그 줄을 못 읽으면 null
     */
    public static ActiveMode externalActiveMode(String dump) {
        Block b = externalBlock(dump);
        if (b == null) return null;
        for (String line : b.lines()) {
            Matcher m = ACTIVE.matcher(line);
            if (m.matches()) return new ActiveMode(Integer.parseInt(m.group(1)), m.group(2), Double.parseDouble(m.group(3)));
        }
        return null;
    }

    private static final Pattern MODE = Pattern.compile("^\\s+(activeMode=)?\\{id=(\\d+), hwcId=(\\d+), resolution=(\\d+x\\d+), vsyncRate=([0-9.]+) Hz\\b(?:.*?, group=(\\d+))?.*\\}\\s*$");

    /**
     * 외부 화면의 모드 표 (문제 보고): SF 가 아는 것을 덤프의 차례대로, 겹치는 것도 소수점도 그대로. 이름과 EDID 값은 꺼내지 않는다.
     *
     * @param dump {@code dumpsys SurfaceFlinger --displays} 의 출력
     * @return 지금 모드 한 줄({@code 지금} 이 앞에 붙는다)과 모드마다 한 줄. 외부 화면이 없으면 null, 줄 꼴을 모르면 빈 목록
     */
    @NotShown("보고의 값 줄")
    public static List<String> externalModes(String dump) {
        Block b = externalBlock(dump);
        if (b == null) return null;
        List<String> out = new ArrayList<>();
        for (String line : b.lines()) {
            Matcher m = MODE.matcher(line);
            if (m.matches()) out.add((m.group(1) == null ? "" : "지금 ") + "id=" + m.group(2) + " hwcId=" + m.group(3) + " " + m.group(4) + " " + m.group(5) + "Hz"
                    + (m.group(6) == null ? "" : " group=" + m.group(6)));
        }
        return out;
    }

    private static final Pattern POWER = Pattern.compile("^\\s+powerMode=(\\w+)\\s*$");

    /**
     * 화면마다의 전원 상태 (문제 보고): 폰 화면이 꺼지면 모니터의 박자가 달라질 수 있다.
     *
     * @param dump {@code dumpsys SurfaceFlinger --displays} 의 출력
     * @return {@code 화면 <id> powerMode=ON} 줄들. 줄 꼴을 모르면 빈 목록
     */
    @NotShown("보고의 값 줄")
    public static List<String> powers(String dump) {
        List<String> out = new ArrayList<>();
        String id = null;
        for (String line : dump.split("\n")) {
            Matcher h = HEAD.matcher(line), h13 = HEAD_13.matcher(line), p = POWER.matcher(line);
            if (h.matches()) id = h.group(1);
            else if (h13.matches()) id = h13.group(1) + " " + h13.group(2);
            else if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0))) id = null;
            else if (id != null && line.trim().startsWith("connectionType=")) id += " " + line.trim().substring("connectionType=".length());
            else if (id != null && p.matches()) out.add("화면 " + id + " powerMode=" + p.group(1));
        }
        return out;
    }

    /** 화면 칸 하나: 머리 줄의 id 와 이름(안드로이드 13 만, 아니면 빈 글), 그 아래 들여 쓴 줄들 */
    private record Block(long id, String name, List<String> lines) { }

    /** {@code connectionType=External} 인 첫 화면 칸. 없으면 null */
    private static Block externalBlock(String dump) {
        Long id = null;
        String name = "";
        List<String> lines = new ArrayList<>();
        boolean external = false;
        for (String line : dump.split("\n")) {
            Matcher h = HEAD.matcher(line), h13 = HEAD_13.matcher(line);
            boolean old = h13.matches();
            if (old || h.matches()) {
                if (external) return new Block(id, name, lines);
                id = Long.parseUnsignedLong((old ? h13 : h).group(1));
                name = old ? h13.group(3) : "";
                lines = new ArrayList<>();
                external = old && h13.group(2).equals("external");
                continue;
            }
            if (id == null) continue;
            // 칸 안의 줄은 들여 쓴다. 들여 쓰지 않은 줄이 오면 칸이 끝났다
            if (!line.isEmpty() && !Character.isWhitespace(line.charAt(0))) {
                if (external) return new Block(id, name, lines);
                id = null;
                continue;
            }
            if (line.trim().equals("connectionType=External")) external = true;
            lines.add(line);
        }
        return external ? new Block(id, name, lines) : null;
    }

    /** {@code dumpsys SurfaceFlinger --scheduler} 의 Policy 칸: 지금 기준 화면과 강제로 정한 기준 화면 (모르거나 없으면 null) */
    record Scheduler(Long pacesetter, Long forced) {
        /** 보일 한 줄. 상태 설명에 끼워 오래 남으므로 번호로 쥔다 */
        ShownText describe() {
            return ShownText.of(R.string.pacer_sf, pacesetter == null ? ShownText.of(R.string.pacer_sf_unknown) : Long.toUnsignedString(pacesetter),
                    forced == null ? ShownText.of(R.string.pacer_sf_none) : Long.toUnsignedString(forced));
        }
    }

    private static final Pattern PACESETTER = Pattern.compile("^\\s*pacesetterDisplayId=(\\d+)\\s*$", Pattern.MULTILINE);
    private static final Pattern FORCED = Pattern.compile("^\\s*forcedPacesetterDisplayId=(\\d+)\\s*$", Pattern.MULTILINE);

    static Scheduler scheduler(String dump) {
        return new Scheduler(first(PACESETTER, dump), first(FORCED, dump));
    }

    private static Long first(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? Long.parseUnsignedLong(m.group(1)) : null;
    }
}
