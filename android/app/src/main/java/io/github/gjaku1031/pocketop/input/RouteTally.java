package io.github.gjaku1031.pocketop.input;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 키가 어느 갈래({@link KeyRoute.Kind})로 갔는지 종류만 센다 (#391). 문라이트에서 키가 안 될 때, 키가 안드로이드(SYSTEM)로 샜는지
 * PC(STREAM)로 갔는지를 로그로 본다 — 잡기가 꺼진 것을 찾는 데 오래 걸렸다. 키 글자·코드는 남기지 않는다 (친 글이 로그에 남으면 안 된다).
 * 10초마다 한 줄 (그 뒤 첫 키에서), 잡기를 바꿀 때는 바로 ({@link #flush}). 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
@NotShown("디버그 인텐트의 답과 로그")
final class RouteTally {
    static final long WINDOW_MS = 10_000;

    private final Map<KeyRoute.Kind, Integer> counts = new EnumMap<>(KeyRoute.Kind.class);
    private long since;

    /** 키 하나가 그 갈래로 갔다 (누름만 센다). 10초가 지났으면 로그에 남길 줄, 아니면 null */
    String count(KeyRoute.Kind kind, long nowMs) {
        if (counts.isEmpty()) since = nowMs;
        counts.merge(kind, 1, Integer::sum);
        return nowMs - since >= WINDOW_MS ? flush(nowMs) : null;
    }

    /** 지금까지 센 것을 한 줄로 꺼내고 비운다. 센 것이 없으면 null */
    String flush(long nowMs) {
        if (counts.isEmpty()) return null;
        List<Map.Entry<KeyRoute.Kind, Integer>> es = new ArrayList<>(counts.entrySet());
        es.sort((a, b) -> b.getValue() - a.getValue());   // 많은 것부터 (같으면 갈래 순서: 정렬이 안정적이다)
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, "키 갈래 %.1f초: ", (nowMs - since) / 1000.0));
        // 10초보다 짧은 구간(잡기를 바꾸기 직전)은 10 이상을 '10+' 로: 정확한 수가 방금 친 글(비밀번호)의 길이를 드러낼 수 있다
        boolean coarse = nowMs - since < WINDOW_MS;
        for (int i = 0; i < es.size(); i++) {
            int n = es.get(i).getValue();
            b.append(i == 0 ? "" : " · ").append(es.get(i).getKey()).append(' ').append(coarse && n >= 10 ? "10+" : String.valueOf(n));
        }
        counts.clear();
        return b.toString();
    }
}
