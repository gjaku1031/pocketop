package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.ExtensionTile;
import io.github.gjaku1031.pocketop.settings.HomeSlots;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** 확장이 붙인 타일의 자리 정하기 (#40, 규격 3.5) */
final class ExtensionHome {
    private ExtensionHome() { }

    /**
     * 깔린 확장의 타일이 모두 자리를 가지게 새로 저장할 배치. 그대로인 것은 없다. 확장 목록이 바뀔 때마다 저장해야 한다: 그릴 때 정하기만 하면
     * 먼저 붙은 확장을 지울 때 뒤의 것이 당겨지고, 여럿을 이어 깐 뒤에는 깐 차례를 알 수 없다.
     * 오른쪽 칸을 껐을 때의 배치(#140)는 끈 적이 있을 때만: 그 전에는 처음 끌 때 홈의 차례대로 생긴다
     */
    static Map<HomeSlots.Area, String> placed(Function<HomeSlots.Area, String> saved, List<ExtensionTile> tiles) {
        List<String> ids = tiles.stream().map(ExtensionTile::home).collect(Collectors.toList());
        Map<HomeSlots.Area, String> out = new EnumMap<>(HomeSlots.Area.class);
        for (HomeSlots.Area a : List.of(HomeSlots.Area.HOME, HomeSlots.Area.HOME_WIDE)) {
            if (a == HomeSlots.Area.HOME_WIDE && saved.apply(a).isEmpty()) continue;
            HomeSlots now = HomeSlots.of(a, saved.apply(a));
            String all = now.with(ids).save();
            if (!all.equals(now.save())) out.put(a, all);
        }
        return out;
    }
}
