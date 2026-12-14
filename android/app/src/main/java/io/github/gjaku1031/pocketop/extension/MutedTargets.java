package io.github.gjaku1031.pocketop.extension;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 사람이 알림을 끈 대상들 (규격 4.3 의 {@code --target}, ADR-0063). 대상은 확장마다 따로다: 이름이 같아도 남의 것이 아니다.
 * 저장하는 꼴은 한 줄에 하나, "&lt;확장 id&gt; &lt;대상&gt;". 바꾸는 것은 새 값을 돌려준다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class MutedTargets {
    public record Target(String ext, String target) {
        /** 사람에게 보일 글. 대상은 확장이 쓴 글이라 안 보이는 글자를 뺀다 */
        public String shown() { return UntrustedText.name(target, ""); }
        /** 그 글을 다시 받을 때 견줄 꼴: 글 방향을 가두는 글자는 빼고 */
        String plain() { return shown().replaceAll("[\u2068\u2069]", ""); }
    }

    private final TreeMap<String, TreeSet<String>> targets = new TreeMap<>();

    private MutedTargets() { }

    public static MutedTargets read(String stored) {
        MutedTargets m = new MutedTargets();
        for (String line : stored.split("\n")) {
            int cut = line.indexOf(' ');
            if (cut > 0) m.targets.computeIfAbsent(line.substring(0, cut), k -> new TreeSet<>()).add(line.substring(cut + 1));
        }
        return m;
    }

    public String write() {
        List<String> lines = new ArrayList<>();
        for (Target t : all()) lines.add(t.ext + " " + t.target);
        return String.join("\n", lines);
    }

    public List<Target> all() {
        List<Target> out = new ArrayList<>();
        targets.forEach((ext, ts) -> ts.forEach(t -> out.add(new Target(ext, t))));
        return out;
    }

    public Set<String> of(String ext) { return targets.getOrDefault(ext, new TreeSet<>()); }

    public MutedTargets with(String ext, String target) { return read(write() + "\n" + ext + " " + target); }

    public MutedTargets without(String ext, String target) {
        MutedTargets m = read(write());
        m.of(ext).remove(target);
        return m;
    }

    /** 대상으로 쓸 수 있는 글: 보이는 글자가 있는 한 줄. 줄을 나누는 글자나 저장하면 달라지는 글자가 없어야 적어 둔 것과 견줄 수 있다 */
    static boolean valid(String target) {
        return target.codePointCount(0, target.length()) <= Asks.TITLE && !UntrustedText.name(target, "").isEmpty()
                && target.codePoints().noneMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE);
    }

    /** 설정 가져오기: 파일에서 온 글이 이 꼴인가 */
    public static boolean validStored(String stored) {
        if (stored.isEmpty()) return true;
        for (String line : stored.split("\n", -1)) {
            int cut = line.indexOf(' ');
            if (cut < 1 || !line.substring(0, cut).matches("[a-z0-9.-]+") || !valid(line.substring(cut + 1))) return false;
        }
        return true;
    }
}
