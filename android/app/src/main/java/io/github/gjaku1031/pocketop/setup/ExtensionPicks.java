package io.github.gjaku1031.pocketop.setup;

import io.github.gjaku1031.pocketop.catalog.ExtensionEntry.Recommended;
import io.github.gjaku1031.pocketop.extension.Market;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 설치 가이드의 추천 확장 단계에서 고른 것 (결정 51·93·94). 무엇을 권할지는 서명된 공식 목록이 정한다 ({@link Recommended}).
 * 스타터는 하나만 고르거나 고르지 않는다: 데스크탑의 모양을 바꾸는 것이라 처음에는 고르지 않은 채다.
 * 안드로이드 화면을 쓰지 않는다 (단위 시험)
 */
public final class ExtensionPicks {
    /** 고른 스타터의 id. 없으면 null */
    private String starter;
    /** 처음 모습에서 사람이 뒤집은 것 */
    private final Set<String> turned = new HashSet<>();

    /** 권하는 스타터. 차례는 목록의 차례다 */
    public static List<Market.Item> starters(Market m) { return m.items(Market.Tab.OFFICIAL).stream().filter(i -> i.recommended == Recommended.STARTER).collect(Collectors.toList()); }

    /** 스타터 말고 권하는 것 */
    public static List<Market.Item> others(Market m) {
        return m.items(Market.Tab.OFFICIAL).stream().filter(i -> i.recommended != null && i.recommended != Recommended.STARTER).collect(Collectors.toList());
    }

    /** 이 폰에 지금 깔 수 있나. 아니면 까닭은 {@link Market.Item#why}, 이미 깔렸으면 {@link Market.Item#installed} */
    public static boolean can(Market.Item i) { return i.acts.contains(Market.Act.INSTALL); }

    public boolean on(Market.Item i) {
        if (!can(i)) return false;
        return i.recommended == Recommended.STARTER ? i.id.equals(starter) : (i.recommended == Recommended.CHECKED) != turned.contains(i.id);
    }

    /** 눌렀다. 고른 스타터를 다시 누르면 고르지 않은 것이 된다 */
    public void press(Market.Item i) {
        if (i.recommended == Recommended.STARTER) starter = i.id.equals(starter) ? null : i.id;
        else if (!turned.remove(i.id)) turned.add(i.id);
    }

    /** 스타터 없이 */
    public void noStarter() { starter = null; }

    /** 깔 것. 스타터가 먼저다: 함께 데려오는 확장이 많아, 뒤의 것이 이미 깔려 있으면 다시 묻지 않는다 */
    public List<Market.Item> chosen(Market m) {
        List<Market.Item> out = starters(m).stream().filter(this::on).collect(Collectors.toList());
        out.addAll(others(m).stream().filter(this::on).collect(Collectors.toList()));
        return out;
    }
}
