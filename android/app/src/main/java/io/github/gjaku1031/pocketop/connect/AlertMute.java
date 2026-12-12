package io.github.gjaku1031.pocketop.connect;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 폰 알림을 끈 패인 이름들: 머신의 {@code ~/.config/deck/alert-mute}, 한 줄에 이름 하나, {@code *} 는 아무 글자나 ({@code helper-*}), # 줄은 메모.
 * probe 함수 {@code deck_agents} 가 에이전트 목록과 같이 실어 보내므로 앱을 다시 깔지 않고 다음 알림부터 듣는다.
 * 파일이 없거나 못 읽으면 빈 목록 = 모두 알린다. 안드로이드 API 를 쓰지 않는다 (AgentListTest).
 */
final class AlertMute {
    private final List<Pattern> names = new ArrayList<>();

    /** 파일의 한 줄 (빈 줄과 # 줄은 버린다) */
    void add(String line) {
        String t = line.trim();
        if (t.isEmpty() || t.startsWith("#")) return;
        StringBuilder re = new StringBuilder();
        for (String part : t.split("\\*", -1)) re.append(re.length() == 0 ? "" : ".*").append(Pattern.quote(part));
        names.add(Pattern.compile(re.toString()));
    }

    /** 이 이름({@link AgentList.Agent#name}, 폰 알림 제목에 보이는 것)의 알림을 껐나. 이름이 비면 끄지 않는다 */
    boolean has(String name) {
        if (name.isEmpty()) return false;
        for (Pattern p : names) if (p.matcher(name).matches()) return true;
        return false;
    }
}
