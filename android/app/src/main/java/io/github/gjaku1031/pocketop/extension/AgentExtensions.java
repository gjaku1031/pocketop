package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.mcp.ExtensionCommands;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Claude 가 청한 확장 일 (#39, ADR-0055): 목록에서 id 로 골라 {@link Extensions} 에 넘긴다. 물을지와 묻는 일은 모두 거기서 한다.
 * 고를 수 있는 것은 목록에 있는 확장과, 우분투의 폴더에 만들어 둔 제 확장({@link #make}, ADR-0064)뿐이다: 주소나 압축 파일은 받지 않는다.
 */
public final class AgentExtensions implements ExtensionCommands.Port {
    /** 목록마다 보이는 상한. 커뮤니티 목록은 누구나 늘릴 수 있다 */
    private static final int MAX = 50;

    private final Extensions extensions;
    private final Supplier<Catalog.View> catalog;
    private final CatalogOffers.Repositories repositories;
    private final Folders folders;

    /** 게스트의 폴더를 여는 길. 운영은 {@link io.github.gjaku1031.pocketop.guest.GuestTar#folder} */
    public interface Folders {
        /** 그 폴더를 묶은 tar. 끝까지 읽은 때 폴더를 온전히 읽지 못했으면 던진다. 연 쪽이 닫는다 */
        InputStream open(String guestPath) throws IOException;
    }

    /** @param catalog 새로 받아 본 목록. 망을 쓴다 */
    public AgentExtensions(Extensions extensions, Supplier<Catalog.View> catalog, CatalogOffers.Repositories repositories, Folders folders) {
        this.folders = folders;
        this.extensions = extensions;
        this.catalog = catalog;
        this.repositories = repositories;
    }

    // ================= 보기 =================
    /**
     * 깔린 것과 목록. 답은 Claude 가 읽으므로 심사하지 않은 제작자의 글(커뮤니티 확장의 이름과 설명)은 넣지 않는다: 거기에 Claude 에게 하는 말을 적을 수 있다
     */
    @Override public String list(String query) {
        Catalog.View v = catalog.get();
        Market m;
        try { m = extensions.market(v); } catch (IOException e) { return FailureText.text(e); }
        StringBuilder out = new StringBuilder();
        if (v.problem != null) out.append(FailureText.text(v.problem)).append('\n');
        part(out, Texts.get(R.string.extension_list_installed), m, Market.Tab.INSTALLED, query);
        part(out, Texts.get(R.string.extension_list_official), m, Market.Tab.OFFICIAL, query);
        part(out, Texts.get(R.string.extension_list_community), m, Market.Tab.COMMUNITY, query);
        return out.toString().strip();
    }

    private static void part(StringBuilder out, String title, Market m, Market.Tab tab, String query) {
        List<String> lines = m.items(tab).stream().filter(i -> matches(i, query)).map(i -> line(m, tab, i)).collect(Collectors.toList());
        out.append(title).append('\n');
        if (lines.isEmpty()) out.append(Texts.get(R.string.pocketop_none)).append('\n');
        lines.stream().limit(MAX).forEach(l -> out.append(l).append('\n'));
        if (lines.size() > MAX) out.append(Texts.get(R.string.extension_list_more, lines.size() - MAX)).append('\n');
    }

    /** 까닭({@link Market.Item#why})은 넣지 않는다: 다른 확장의 이름이 들어 있을 수 있다. 내려간 까닭만은 서명된 공식 목록의 글이다 */
    private static String line(Market m, Market.Tab tab, Market.Item i) {
        boolean mine = tab == Market.Tab.INSTALLED;
        List<String> out = new ArrayList<>();
        out.add(("- " + i.id + " " + (mine ? i.installed : i.entry == null ? "" : i.entry.version)).strip());
        if (i.feature != null) out.add(Texts.get(R.string.extension_feature));
        else if (mine) out.add(i.official ? Texts.get(R.string.extension_official) : i.made ? Texts.get(R.string.market_mark_made) : i.origin.isEmpty() ? Texts.get(R.string.market_mark_unchecked) : i.origin);
        else if (!i.official) out.add(String.valueOf(i.entry == null ? i.origin : i.entry.repository));
        if (!mine && i.official) {
            out.add(i.name);
            out.add(i.summary);
        }
        if (m.component(i)) out.add(Texts.get(R.string.extension_component));
        if (!mine) {
            Market.Item whole = m.whole(i);
            if (whole != null) out.add(Texts.get(R.string.market_part_of, whole.name));
            if (i.installed != null) out.add(Texts.get(R.string.extension_installed));
            return String.join(" · ", out);
        }
        if (i.rises()) out.add(Texts.get(R.string.extension_update, i.entry.version));
        switch (i.mark) {
            case BROKEN -> out.add(Texts.get(R.string.extension_broken));
            case RESTING -> out.add(Texts.get(R.string.market_mark_resting));
            case GONE -> out.add(Texts.get(R.string.market_gone, i.why));
            default -> { }
        }
        return String.join(" · ", out);
    }

    private static boolean matches(Market.Item i, String query) { return (i.id + " " + i.name + " " + i.summary).toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)); }

    private static ExtensionEntry find(Catalog.View v, String id) {
        for (ExtensionEntry e : v.official()) if (e.id.equals(id)) return e;
        for (ExtensionEntry e : v.community()) if (e.id.equals(id)) return e;
        return null;
    }

    // ================= 깔기와 지우기 =================
    @Override public Extensions.Result install(String id, boolean recommended, Supplier<Runnable> asking) {
        if (AppFeatures.Feature.carried(id) != null) return new Extensions.Result(false, Texts.get(R.string.extension_feature_phone), List.of());
        return run(asking, by -> {
            Catalog.View v = catalog.get();
            ExtensionEntry e = find(v, id);
            if (e == null) return new Extensions.Result(false, Texts.get(R.string.extension_unknown), v.problem == null ? List.of() : List.of(FailureText.text(v.problem)));
            return extensions.install(by, new CatalogOffers(v, e, repositories), recommended && !extensions.installed().containsKey(id) ? recommended(v, id) : Set.of());   // 올릴 때는 사람이 따로 지운 것을 되살리지 않는다
        });
    }

    /** 의존은 공식 목록에서만 찾는다. 망은 찾을 것이 있을 때만 쓴다 */
    @Override public Extensions.Result make(String folder, Supplier<Runnable> asking) {
        return run(asking, by -> extensions.installMade(by, () -> folders.open(folder), (id, from) -> {
            for (ExtensionEntry e : catalog.get().official()) if (e.id.equals(id)) return Offer.listed(e, () -> repositories.archive(e));
            return null;
        }));
    }

    @Override public Extensions.Result remove(String id, boolean dependents, boolean purge, Supplier<Runnable> asking) {
        if (AppFeatures.Feature.carried(id) != null) return new Extensions.Result(false, Texts.get(R.string.extension_feature_phone), List.of());
        // 엔진에 낱말로 넘어간다: 깔린 것의 id 가 아니면 부르지 않는다
        if (!extensions.installed().containsKey(id)) return new Extensions.Result(false, Texts.get(R.string.ext_remove_failed, Texts.get(R.string.ext_why_not_installed)), List.of());
        return run(asking, by -> extensions.remove(by, id, dependents, purge));
    }

    /** 제작자가 같이 깔기를 권한 것 (규격 3.4 의 optional) 가운데 마켓이 고른 채로 보일 것 */
    private Set<String> recommended(Catalog.View v, String id) {
        Market m;
        try { m = extensions.market(v); } catch (IOException e) { return Set.of(); }   // 목록을 견주지 못하면 까는 일도 같은 까닭으로 거절한다
        Market.Item i = m.find(Market.Tab.OFFICIAL, id);
        if (i == null) i = m.find(Market.Tab.COMMUNITY, id);
        return i == null ? Set.of() : m.detail(i).choices().stream().map(Market.Choice::id).collect(Collectors.toSet());
    }

    private interface Work { Extensions.Result run(Extensions.ByAgent by); }

    /**
     * 제 스레드에서 돌리고 끝까지 기다린다. MCP 의 그만두기는 부른 스레드를 멈추는 것인데, 엔진을 기다리던 스레드가 멈추면 엔진만 홀로 돈다:
     * 그만두기로 바꿔 전하고, 엔진이 되돌린 뒤의 답을 받는다
     */
    private Extensions.Result run(Supplier<Runnable> asking, Work work) {
        Extensions.ByAgent by = new Extensions.ByAgent(asking);
        FutureTask<Extensions.Result> task = new FutureTask<>(() -> work.run(by));
        new Thread(task, "pocketop-extension").start();
        boolean stopped = false;
        try {
            while (true) {
                try {
                    return task.get();
                } catch (InterruptedException e) {
                    stopped = true;
                    extensions.cancel(by);
                } catch (ExecutionException e) {
                    throw new IllegalStateException("확장 일이 예외로 끝남", e.getCause());
                }
            }
        } finally {
            if (stopped) Thread.currentThread().interrupt();
        }
    }
}
