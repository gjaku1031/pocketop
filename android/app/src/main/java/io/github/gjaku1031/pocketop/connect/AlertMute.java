package io.github.gjaku1031.pocketop.connect;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 폰 알림을 끈 패인 이름들: 머신의 {@code ~/.config/pocketop/alert-mute}, 한 줄에 이름 하나, {@code *} 는 아무 글자나 ({@code helper-*}), # 줄은 메모.
 * probe 함수 {@code pocketop_agents} 가 에이전트 목록과 같이 실어 보내므로 앱을 다시 깔지 않고 다음 알림부터 듣는다.
 * 파일이 없거나 못 읽으면 빈 목록 = 모두 알린다. 고치는 것은 머신의 {@code pocketop_mute} 이고 여기서는 그 명령 줄만 만든다 ({@link #command}).
 * 안드로이드 API 를 쓰지 않는다 (AgentListTest, AlertMuteTest).
 */
final class AlertMute {
    /** 이름 길이 상한 */
    static final int MAX_NAME = 200;

    private final List<String> names = new ArrayList<>();
    private final List<Pattern> patterns = new ArrayList<>();

    /** 파일의 한 줄 (빈 줄과 # 줄은 버린다) */
    void add(String line) {
        String t = line.trim();
        if (t.isEmpty() || t.startsWith("#")) return;
        names.add(t);
        patterns.add(pattern(t));
    }

    private static Pattern pattern(String name) {
        StringBuilder re = new StringBuilder();
        for (String part : name.split("\\*", -1)) re.append(re.length() == 0 ? "" : ".*").append(Pattern.quote(part));
        return Pattern.compile(re.toString());
    }

    /** 이름 하나(묶음 포함)가 이 패인 이름에 맞나 */
    static boolean matches(String mute, String name) { return !name.isEmpty() && pattern(mute).matcher(name).matches(); }

    /** 파일에 적힌 이름들 (차례대로) */
    List<String> names() { return names; }

    /** 이 이름({@link AgentList.Agent#name}, 폰 알림 제목에 보이는 것)의 알림을 껐나. 이름이 비면 끄지 않는다 */
    boolean has(String name) { return !by(name).isEmpty(); }

    /** 이 이름의 알림을 끈 줄들 */
    List<String> by(String name) {
        List<String> out = new ArrayList<>();
        if (name.isEmpty()) return out;
        for (int i = 0; i < names.size(); i++) if (patterns.get(i).matcher(name).matches()) out.add(names.get(i));
        return out;
    }

    /**
     * 머신의 셸에 보낼 한 줄: 목록에 이름을 넣거나(mute) 뺀다. 이름은 작은따옴표로 묶어 셸이 풀지 않는다.
     * 한 줄에 담을 수 없거나(제어 문자: 줄바꿈 뒤는 다른 명령이 된다) 파일에서 다른 뜻이 되는 이름(# 메모, @ 칸 이름)은 {@link ShownFailure}
     */
    static String command(boolean mute, String name) throws ShownFailure {
        String n = name.trim();
        if (n.isEmpty()) throw new ShownFailure(Texts.get(R.string.alerts_name_empty));
        if (n.length() > MAX_NAME) throw new ShownFailure(Texts.get(R.string.alerts_name_long, MAX_NAME));
        if (n.chars().anyMatch(Character::isISOControl)) throw new ShownFailure(Texts.get(R.string.alerts_name_control));
        if (n.startsWith("#") || n.startsWith("@")) throw new ShownFailure(Texts.get(R.string.alerts_name_mark));
        return "pocketop_mute " + (mute ? "add" : "del") + " '" + n.replace("'", "'\\''") + "'";
    }
}
