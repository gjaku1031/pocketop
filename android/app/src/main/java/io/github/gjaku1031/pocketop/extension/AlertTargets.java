package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.mcp.AlertCommands;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 확장들의 알림의 대상을 보고 끄고 켠다 (ADR-0063): 사람이 시킨 우분투의 Claude 가 MCP 로 부른다. 어느 확장의 것이든 된다.
 * 알림이 온 대상은 메모리에만 있다: 확장이 쓴 글이라 파일과 로그에 남기지 않는다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class AlertTargets implements AlertCommands.Targets {
    /** 확장마다 기억하는 대상의 수. 넘으면 오래 조용한 것부터 잊는다 */
    static final int HEARD = 50;

    private final Asks.Port port;
    /** 확장 → 앱이 켜진 뒤 알림을 보낸 대상들, 오래된 것부터. 꺼 둔 것도 든다 */
    private final TreeMap<String, LinkedHashSet<String>> heard = new TreeMap<>();

    AlertTargets(Asks.Port port) { this.port = port; }

    synchronized void heard(String ext, String target) {
        LinkedHashSet<String> all = heard.computeIfAbsent(ext, k -> new LinkedHashSet<>());
        all.remove(target);
        all.add(target);
        if (all.size() > HEARD) all.remove(all.iterator().next());
    }

    private synchronized Set<String> heard(String ext) { return new TreeSet<>(heard.getOrDefault(ext, new LinkedHashSet<>())); }

    @Override public List<Ext> list() {
        MutedTargets muted = port.mutedTargets();
        Set<String> ids = new TreeSet<>(port.muted());
        synchronized (this) { ids.addAll(heard.keySet()); }
        for (MutedTargets.Target t : muted.all()) ids.add(t.ext());
        List<Ext> out = new ArrayList<>();
        for (String id : ids) {
            Set<String> all = heard(id);
            all.addAll(muted.of(id));
            List<Item> items = new ArrayList<>();
            for (String t : all) items.add(new Item(new MutedTargets.Target(id, t).plain(), muted.of(id).contains(t)));
            String name = port.name(id);
            out.add(new Ext(id, name == null ? id : UntrustedText.name(name, id), port.muted().contains(id), items));
        }
        return out;
    }

    @Override public Change set(String ext, String given, boolean off) throws ShownFailure {
        Set<String> muted = port.mutedTargets().of(ext), known = heard(ext);
        known.addAll(muted);
        if (port.name(ext) == null && muted.isEmpty()) throw new ShownFailure(Texts.get(R.string.alerts_unknown_extension, ext));
        // 목록에는 안 보이는 글자를 빼고 보였다: 보인 그대로 주어도 그 대상이다
        String target = known.contains(given) ? given : known.stream().filter(t -> new MutedTargets.Target(ext, t).plain().equals(given)).findFirst().orElse(given);
        if (!MutedTargets.valid(target)) throw new ShownFailure(Texts.get(R.string.alerts_bad_target, Asks.TITLE));
        boolean changed = off != muted.contains(target);
        if (changed) port.muteTarget(ext, target, off);
        return new Change(changed, known.contains(target), port.muted().contains(ext));
    }
}
