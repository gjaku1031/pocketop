package io.github.gjaku1031.pocketop.pacesetter;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 무선 디버깅 서비스 찾기({@link AdbPorts})의 결과를 바뀔 때만 로그 한 줄로 (#456). 폰 셸({@link PhoneShell})은 못 붙으면
 * 30초마다 다시 찾아, 찾을 때마다 남기면 같은 줄이 하루 552줄 쌓였다 (12-08). 서비스 종류마다 지난 결과와 견준다 (찾은 차례는 보지 않는다).
 * 바뀔 때 앞 결과가 여러 번 되풀이됐으면 그 수를 붙인다: 남기지 않은 사이 몇 번 찾았는지 로그로 알 수 있게.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험). 여러 스레드(걸기·폰 셸·한 번 셸)가 같이 쓴다.
 */
final class DiscoveryLog {
    private final Map<String, String> last = new HashMap<>();
    private final Map<String, Integer> repeats = new HashMap<>();

    /** 이번 찾기 결과(서비스마다 한 줄). 지난번과 같으면 null, 다르면 남길 한 줄 */
    @NotShown("로그 한 줄")
    synchronized String report(String type, List<String> found) {
        List<String> sorted = new ArrayList<>(found);
        Collections.sort(sorted);
        String now = sorted.isEmpty() ? "없음" : String.join(" · ", sorted);
        if (now.equals(last.get(type))) {
            repeats.merge(type, 1, Integer::sum);
            return null;
        }
        boolean first = !last.containsKey(type);
        int before = repeats.getOrDefault(type, 0);
        last.put(type, now);
        repeats.put(type, 1);
        return type + " " + now + (!first && before > 1 ? " (앞 결과 같은 것 " + before + "번)" : "");
    }
}
