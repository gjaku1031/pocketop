package io.github.gjaku1031.pocketop.extension;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 확장 하나를 깔거나 올릴 때 함께 깔거나 올려야 하는 것을 고른다 (규격 3.4, 5.2, 결정 21). 고를 수 없으면 까닭을 {@link ShownFailure} 로 던진다.
 * <p>
 * 하나를 고를 때마다 "다 끝난 뒤의 모습"(깔린 것에 고른 것을 얹은 것)을 처음부터 다시 본다. 어긋난 범위가 없어질 때까지 고르고,
 * 같은 id 는 한 번만 고르므로 늘 끝난다. 순환과 충돌도 그 모습에서 본다: 이미 깔린 확장을 지나 도는 고리도 걸린다.
 */
final class Dependencies {
    /** 깔 수 있는 판 하나: 검사를 마친 묶음의 것 */
    record Candidate(Manifest manifest, Origin origin) {
        String id() { return manifest.id(); }
        String version() { return manifest.version(); }
    }

    /** 깔 수 있는 판을 찾는 길 */
    interface Finder {
        /**
         * 그 id 의 지금 판. 없으면 null
         *
         * @param from 이것에 기대는 확장의 출처: 공식이면 공식 목록에서만, 목록 밖이면 공식 목록과 같은 저장소의 같은 커밋에서 찾는다 (규격 3.4)
         */
        Candidate find(String id, Origin from) throws IOException, InterruptedException;
    }

    /** 다 끝난 뒤에 깔려 있을 확장 하나. depends 에는 고르지 않은 optional 이 없다 */
    private record Node(String id, String version, Origin from, List<Depend> depends, List<String> conflicts) { }

    private final Candidate root;
    private final Set<String> optional;
    private final Map<String, Records.Entry> installed;
    private final Finder finder;
    /** 이번에 깔거나 올릴 것 */
    private final Map<String, Candidate> picked = new LinkedHashMap<>();

    private Dependencies(Candidate root, Set<String> optional, Map<String, Records.Entry> installed, Finder finder) {
        this.root = root;
        this.optional = optional;
        this.installed = installed;
        this.finder = finder;
    }

    /**
     * 이번 요청으로 깔거나 올릴 것 모두, 기대는 것보다 의존이 먼저인 차례로.
     *
     * @param root      사람이 고른 확장
     * @param optional  권하는 의존 가운데 사람이 함께 고른 것
     * @param installed 깔린 확장
     */
    static List<Candidate> resolve(Candidate root, Set<String> optional, Map<String, Records.Entry> installed, Finder finder) throws IOException, InterruptedException {
        Dependencies d = new Dependencies(root, optional, installed, finder);
        d.pick(root);
        while (d.mend()) { }
        for (String id : d.picked.keySet()) d.noCycle(id, id, new ArrayList<>(List.of(id)), new LinkedHashSet<>());
        d.noConflict();
        return d.order();
    }

    private static ShownFailure refuse(@StringRes int why, Object... args) { return new ShownFailure(Texts.get(why, args)); }
    private static ShownFailure range(String who, Depend d, String version) { return refuse(R.string.ext_dep_range, who, d.id(), d.range(), version); }

    private void pick(Candidate c) throws ShownFailure {
        Records.Entry old = installed.get(c.id());
        if (old != null && !c.origin().continues(old.origin())) throw refuse(R.string.ext_dep_origin, c.id());
        picked.put(c.id(), c);
    }

    private Node node(String id) {
        Candidate c = picked.get(id);
        Records.Entry e = installed.get(id);
        if (c != null) return new Node(id, c.version(), c.origin(), Depend.of(c.manifest()).stream().filter(d -> !d.optional() || optional.contains(d.id())).collect(Collectors.toList()),
                Manifest.strings(c.manifest().json(), "conflicts"));
        return e == null ? null : new Node(id, e.version(), root.origin(), e.depends().stream().filter(d -> !d.optional()).collect(Collectors.toList()), e.conflicts());
    }

    private List<Node> nodes() {
        Set<String> ids = new LinkedHashSet<>(picked.keySet());
        ids.addAll(installed.keySet());
        return ids.stream().map(this::node).collect(Collectors.toList());
    }

    /** 어긋난 의존 하나를 하나 더 골라 맞춘다. 어긋난 것이 없으면 false */
    private boolean mend() throws IOException, InterruptedException {
        for (Node n : nodes()) for (Depend d : n.depends) {
            boolean changing = picked.containsKey(n.id), changed = picked.containsKey(d.id());
            if (!changing && !changed) continue;   // 이번에 건드리지 않는 것끼리의 일이다
            Node have = node(d.id());
            if (have != null && Versions.satisfies(have.version, d.range())) continue;
            if (!changed) pick(wanted(n, d));
            else if (!changing) pick(newer(n, d, have.version));
            else throw range(n.id, d, have.version);   // 둘이 바라는 판이 다르다
            return true;
        }
        return false;
    }

    private Candidate find(String id, Origin from) throws IOException, InterruptedException {
        Candidate c = finder.find(id, from);
        return c != null && c.id().equals(id) && from.mayBring(c.origin()) ? c : null;
    }

    /** n 이 바라는 d. 없거나, 깔린 판이 범위 밖이다 */
    private Candidate wanted(Node n, Depend d) throws IOException, InterruptedException {
        Records.Entry old = installed.get(d.id());
        Candidate c = find(d.id(), n.from);
        if (c == null) throw old == null ? refuse(R.string.ext_dep_missing, n.id, d.id(), d.range()) : range(n.id, d, old.version());
        if (old != null && Versions.compare(c.version(), old.version()) <= 0) throw range(n.id, d, old.version());   // 낮은 판으로는 가지 않는다 (규격 5.2)
        if (!Versions.satisfies(c.version(), d.range())) throw range(n.id, d, c.version());
        return c;
    }

    /** d 가 올라가면 범위를 벗어나는 깔린 확장 n 의 더 높은 판. 그 판도 안 맞으면 mend 가 다음에 거절한다 */
    private Candidate newer(Node n, Depend d, String version) throws IOException, InterruptedException {
        Candidate c = find(n.id, n.from);
        if (c == null || Versions.compare(c.version(), n.version) <= 0) throw range(n.id, d, version);
        return c;
    }

    /** 꼭 있어야 하는 의존만 따라가 제자리로 오는가. 권하는 것으로 도는 고리는 차례를 정할 수 있으므로 괜찮다 */
    private void noCycle(String start, String at, List<String> path, Set<String> seen) throws ShownFailure {
        for (Depend d : node(at).depends) {
            if (d.optional() || node(d.id()) == null) continue;
            path.add(d.id());
            if (d.id().equals(start)) throw refuse(R.string.ext_dep_cycle, String.join(" → ", path));
            if (seen.add(d.id())) noCycle(start, d.id(), path, seen);
            path.remove(path.size() - 1);
        }
    }

    /** 한쪽만 적어도 양쪽에 걸린다 (규격 3.4) */
    private void noConflict() throws ShownFailure {
        List<Node> all = nodes();
        for (Node a : all) for (Node b : all)
            if (a.conflicts.contains(b.id) && !a.id.equals(b.id) && (picked.containsKey(a.id) || picked.containsKey(b.id))) {
                boolean first = picked.containsKey(a.id);
                throw refuse(R.string.ext_dep_conflict, first ? a.id : b.id, first ? b.id : a.id);
            }
    }

    private List<Candidate> order() {
        List<Candidate> out = new ArrayList<>();
        Set<String> left = new LinkedHashSet<>(picked.keySet());
        while (!left.isEmpty()) {
            String next = ready(left, true);
            if (next == null) next = ready(left, false);   // 권하는 것으로 도는 고리: 꼭 있어야 하는 것의 차례만 지킨다
            left.remove(next);
            out.add(picked.get(next));
        }
        return out;
    }

    /** 기대는 것이 남은 것 가운데 없는 첫째. 없으면 null */
    private String ready(Set<String> left, boolean evenOptional) {
        for (String id : left)
            if (node(id).depends.stream().noneMatch(d -> left.contains(d.id()) && (evenOptional || !d.optional()))) return id;
        return null;
    }
}
