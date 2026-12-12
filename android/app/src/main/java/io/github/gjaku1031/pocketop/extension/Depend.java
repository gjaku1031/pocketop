package io.github.gjaku1031.pocketop.extension;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 의존 하나 (규격 3.4).
 *
 * @param range    바라는 판의 범위 ({@link Versions#satisfies})
 * @param optional 권할 뿐이라 없어도 되는 것
 */
record Depend(String id, String range, boolean optional) {
    static List<Depend> of(Manifest m) {
        return m.items("depends").stream().map(d -> new Depend((String) d.get("id"), (String) d.get("version"), Boolean.TRUE.equals(d.get("optional")))).collect(Collectors.toList());
    }
}
