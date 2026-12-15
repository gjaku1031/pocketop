package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.ExtensionEntry;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 마켓에서 시킨 일과 그 모습 (#38, ADR-0053). 프로세스에 하나라서 페이지를 떠나도 하던 일은 이어지고, 돌아오면 그대로 보인다.
 * <p>
 * 깔고 지우는 것은 {@link Extensions} 에 시키기만 한다: 허용을 묻는 것도, 묻지 않아도 되는지도 거기서 정한다.
 * 목록 받기와 견주기는 {@code look}, 깔고 지우기는 {@code work} 에서 돈다. 허용을 기다리는 동안에도 목록은 보여야 해서 둘로 나눈다.
 * 안드로이드 화면을 쓰지 않는다 (단위 시험).
 */
public final class MarketDesk {
    /** 마켓을 열지 않아도 목록을 새로 받아 보는 간격. 커뮤니티 목록을 만드는 간격과 같다 (ADR-0042) */
    static final long PERIOD_MS = TimeUnit.HOURS.toMillis(6);

    /**
     * 하는 일.
     *
     * @param name  지금 다루는 확장
     * @param at    몇 번째인가 (1부터)
     * @param stage 아직 시작하지 않았으면 null
     */
    public record Job(Market.Act act, String name, int at, int of, Extensions.Stage stage) { }

    /**
     * 지우기 전에 사람에게 묻는 것 (규격 5.3 의 1).
     *
     * @param lines   닫힐 프로그램, 함께 지워지는 것, 남거나 되돌릴 파일
     * @param data    '같이 지우기' 를 물어야 한다
     * @param changed 바뀐 파일을 되돌릴지 물어야 한다
     * @param then    지운 뒤에 깔 것 ('그것을 지우고 설치'). 없으면 null
     * @param name    지울 확장의 이름
     * @param feature 앱에 실려 나오는 확장이면 그 기능. 아니면 null
     */
    public record Question(String title, List<String> lines, boolean data, boolean changed, Market.Item then, Extensions.Removal plan, String name, Set<String> optional, AppFeatures.Feature feature) { }

    /**
     * 화면이 보일 것 모두.
     *
     * @param market     아직 견주지 못했으면 null
     * @param refreshing 목록을 새로 받는 중
     * @param busy       확장 일이 돌고 있다: 마켓이 시킨 것이 아닐 수도 있다 (그러면 job 이 null)
     * @param results    마지막에 시킨 일의 끝. 하나 시켰으면 하나
     */
    public record State(Market market, boolean refreshing, boolean busy, Job job, Question question, List<Extensions.Result> results) {
        /** 아직 아무것도 보지 않았다 */
        public static final State NONE = new State(null, false, false, null, null, List.of());
    }

    private final Supplier<Catalog> catalog;
    private final Extensions extensions;
    private final AppFeatures features;
    private final Executor look, work, main;
    private final LongSupplier now;
    /** {@link #compare} 의 잠금 */
    private final Object comparing = new Object();
    private final List<Runnable> watchers = new CopyOnWriteArrayList<>();
    /** 아래는 this 잠금 */
    private Market market;
    private boolean refreshing, stopping;
    private Job job;
    private Question question;
    private List<Extensions.Result> results = List.of();
    /** 이 프로세스에서 마지막으로 목록을 받아 본 때 (look 만 만진다). 안 된 것도 센다: 망이 없을 때 화면을 켤 때마다 하지 않게 */
    private long tried;

    /**
     * @param catalog 처음 부를 때 파일을 읽는다: 두 스레드에서만 부른다
     * @param look    차례대로 하나씩 도는 스레드
     * @param work    차례대로 하나씩 도는 다른 스레드. 사람의 답을 몇 분씩 기다린다
     * @param main    메인 스레드: 앱에 든 기능은 여기서만 켜고 끈다 ({@link AppFeatures})
     */
    public MarketDesk(Supplier<Catalog> catalog, Extensions extensions, AppFeatures features, Executor look, Executor work, Executor main, LongSupplier now) {
        this.catalog = catalog;
        this.extensions = extensions;
        this.features = features;
        this.look = look;
        this.work = work;
        this.main = main;
        this.now = now;
        extensions.onStage(this::staged);
    }

    // ================= 보기 (아무 스레드) =================
    public synchronized State state() {
        return new State(market, refreshing, job != null || extensions.busy(), job == null ? null : new Job(job.act, job.name, job.at, job.of, extensions.stage()), question, results);
    }

    /** 바뀔 때마다 부른다 (아무 스레드에서). 돌려준 것을 부르면 그만둔다 */
    public Runnable watch(Runnable changed) {
        watchers.add(changed);
        return () -> watchers.remove(changed);
    }

    private void tell() { for (Runnable r : watchers) r.run(); }

    /** 마켓을 열었다: 아는 것을 먼저 보이고 목록을 새로 받는다 */
    public void opened() {
        synchronized (this) {
            question = null;
            if (job == null) results = List.of();
        }
        look();
        refresh();
    }

    /** 앱 화면이 보인다: 홈의 업데이트 점을 위해 가끔 받아 본다 */
    public void glance() {
        look.execute(() -> {
            boolean first;
            synchronized (this) { first = market == null; }
            if (first) compare();
            // 시계를 뒤로 돌린 폰에서는 마지막 확인이 앞날일 수 있다
            long last = Math.max(catalog.get().view().checkedAt, tried), ago = now.getAsLong() - last;
            if (ago >= PERIOD_MS || ago < 0) refresh();
        });
    }

    /** 깔린 것이 바뀌었을 수 있다 */
    private void look() { look.execute(this::compare); }

    /**
     * 앱의 언어가 바뀌었다: 목록의 이름·소개·까닭은 견줄 때 그때 언어로 적어 두므로 다시 견준다.
     * 이렇게 하지 않으면 마켓을 연 채 언어를 바꿨을 때 왼쪽 목록이 앞 언어로 남는다 (다시 열어야 풀렸다). 아직 견준 적이 없으면 할 일이 없다.
     */
    public void languageChanged() {
        synchronized (this) { if (market == null) return; }
        look();
    }

    /** 목록을 새로 받는다. 받는 중이면 아무것도 하지 않는다 */
    public void refresh() {
        synchronized (this) {
            if (refreshing) return;
            refreshing = true;
        }
        tell();
        look.execute(() -> {
            tried = now.getAsLong();
            try {
                catalog.get().refresh();
                extensions.listReceived();
                compare();
            } finally {
                synchronized (this) { refreshing = false; }
                tell();
            }
        });
    }

    /** 두 스레드에서 부른다. 한 번에 하나씩, 그때의 목록으로: 앞서 읽은 목록으로 견준 것이 나중에 온 것을 덮지 않게 */
    private void compare() {
        synchronized (comparing) {
            try {
                Market m = extensions.market(catalog.get().view());
                synchronized (this) { market = m; }
            } catch (IOException e) {
                Log.e(Extensions.TAG, "앱에 든 스키마를 읽지 못해 마켓을 보이지 못함", e);
            }
        }
        tell();
    }

    /** {@link Extensions#onStage} */
    private void staged() {
        Extensions.Stage s = extensions.stage();
        boolean mine, stop;
        synchronized (this) {
            mine = job != null;
            stop = mine && stopping && s != null;
        }
        if (stop) extensions.cancel();   // 일을 막 시작하려는 때에 온 그만두기: 그때는 그만둘 것이 아직 없었다
        if (s == null && !mine) look();   // MCP 나 디버그 명령이 깔거나 지웠다
        else tell();
    }

    // ================= 시키기 (메인 스레드) =================
    /**
     * 깔거나, 올리거나, 다시 깐다. 다른 일을 시켜 둔 동안에는 아무것도 하지 않는다.
     *
     * @param optional 함께 고른 권하는 의존의 id
     */
    public void install(Market.Item item, Set<String> optional) {
        Market.Act act = item.installed == null ? Market.Act.INSTALL : item.acts.contains(Market.Act.AGAIN) ? Market.Act.AGAIN : Market.Act.UPDATE;
        begin(act, item.name, 1, () -> bring(item, optional));
    }

    /** 고른 것을 하고, 줄이 없는 부품의 새 판을 이어서 올린다 (#189). 앞의 것이 안 되면 거기서 그친다 */
    private void bring(Market.Item item, Set<String> optional) throws IOException, InterruptedException {
        if (item.along.isEmpty() || item.rises()) {
            Extensions.Result r = take(item, optional);
            result(r);
            if (!r.done()) return;
        }
        for (ExtensionEntry e : item.along) {
            synchronized (this) { if (stopping) return; }
            Market.Item part = extensions.market(catalog.get().view()).find(Market.Tab.INSTALLED, e.id);
            if (part != null && part.acts.contains(Market.Act.UPDATE)) result(take(part, Set.of()));   // 앞의 것이 의존으로 함께 올렸을 수 있다
        }
    }

    /** 사람이 고른 그 묶음이 지금 목록에도 있을 때만: 일을 기다리는 사이에 내려갔으면 깔지 않는다 */
    private Extensions.Result take(Market.Item item, Set<String> optional) throws InterruptedException {
        if (item.feature != null) {
            onMain(() -> { features.install(item.feature); return null; });
            return new Extensions.Result(true, Texts.get(R.string.ext_done, item.name), List.of());
        }
        if (item.kept) return extensions.reinstall(item.id);
        Catalog.View view = catalog.get().view();
        for (ExtensionEntry e : item.entry.official ? view.official() : view.community())
            if (e.id.equals(item.entry.id) && e.sha256.equals(item.entry.sha256)) return extensions.install(new CatalogOffers(view, e, catalog.get()::archive), optional);
        return new Extensions.Result(false, Texts.get(R.string.market_list_changed, item.name), List.of());
    }

    /** 올릴 수 있는 것을 하나씩 모두 올린다. 하나가 안 돼도 나머지는 한다 (결정 19: 원자적인 것은 확장마다다) */
    public void updateAll(Market seen) { each(Market.Act.UPDATE, Market.Tab.INSTALLED, seen, seen.updates()); }

    /** 가이드에서 고른 것을 하나씩 모두 깐다. 확장마다 확인창이 따로 뜨고, 권하는 의존은 고른 채로 함께 깐다 (스타터의 알맹이가 그것이다) */
    public void installAll(Market seen, List<Market.Item> picked) { each(Market.Act.INSTALL, Market.Tab.OFFICIAL, seen, picked); }

    private void each(Market.Act act, Market.Tab tab, Market seen, List<Market.Item> all) {
        if (all.isEmpty()) return;
        begin(act, all.get(0).name, all.size(), () -> {
            for (int i = 0; i < all.size(); i++) {
                Market.Item item = all.get(i);
                synchronized (this) {
                    if (stopping) return;
                    job = new Job(act, item.name, i + 1, all.size(), null);
                }
                // 앞의 것이 의존으로 함께 했을 수 있다
                Market m = i == 0 ? seen : extensions.market(catalog.get().view());
                Market.Item left = i == 0 ? item : m.find(tab, item.id);
                if (left == null || !left.acts.contains(act)) continue;
                bring(left, act == Market.Act.INSTALL ? m.detail(left).choices().stream().map(Market.Choice::id).collect(Collectors.toSet()) : Set.of());
            }
        });
    }

    /**
     * 개발자 옵션에서 넣은 주소의 저장소를 살펴 커뮤니티 칸에 더한다 (결정 92). 깔지는 않는다: 고르고 묻고 까는 길은 다른 확장과 같다.
     *
     * @return 다른 일을 시켜 둔 동안이라 하지 않았으면 false
     */
    public boolean add(Repository from) { return begin(Market.Act.INSTALL, from.owner + "/" + from.name, 1, () -> result(added(from))); }

    private Extensions.Result added(Repository from) {
        try {
            RepositoryLook found = extensions.look(catalog.get(), from, () -> { synchronized (this) { return stopping; } });
            List<ExtensionEntry> community = catalog.get().add(from, found.entries()).community();
            List<String> lines = new ArrayList<>();
            int shown = 0;
            for (ExtensionEntry e : found.entries()) {
                boolean in = community.contains(e);   // 공식 목록에 있거나 거기서 내린 id 는 커뮤니티 칸에 나오지 않는다
                if (in) shown++;
                lines.add(in ? e.id + " " + e.version : Texts.get(R.string.market_add_hidden, e.id));
            }
            lines.addAll(found.notes());
            return new Extensions.Result(shown > 0, shown > 0 ? Texts.get(R.string.market_add_done, shown) : Texts.get(R.string.market_add_failed, Texts.get(R.string.market_add_unusable)), lines);
        } catch (BundleArchive.Stopped e) {
            return new Extensions.Result(false, Texts.get(R.string.market_add_failed, Texts.get(R.string.ext_why_cancelled)), List.of());
        } catch (IOException e) {
            Log.w(Extensions.TAG, from + " 을(를) 더하지 못함", e);
            return new Extensions.Result(false, Texts.get(R.string.market_add_failed, e instanceof BadManifestException ? Fit.BROKEN.get() : FailureText.text(e)), List.of());
        }
    }

    /** 사람이 고른 파일. 앞의 앱이 무엇을 던지든 IOException 으로 낸다. 연 쪽이 닫는다 */
    public interface Picked { InputStream open() throws IOException; }

    /**
     * 파일 창에서 고른 꾸러미를 묻고 깐다 (이 저장소 #171). 의존은 공식 목록에서만 찾는다.
     *
     * @return 다른 일을 시켜 둔 동안이라 하지 않았으면 false
     */
    public boolean installFile(Picked file) {
        return begin(Market.Act.INSTALL, Texts.get(R.string.market_file_name), 1, () -> {
            Catalog.View view = catalog.get().view();
            result(extensions.installFile(file::open, view::reserved, (id, from) -> {
                for (ExtensionEntry e : view.official()) if (e.id.equals(id)) return Offer.listed(e, () -> catalog.get().archive(e));
                return null;
            }));
        });
    }

    /** 개발자 옵션을 껐다: 주소로 더한 것을 커뮤니티 칸에서 뺀다 (결정 92). 깐 것은 남는다 */
    public void forgetAdded() {
        look.execute(() -> {
            catalog.get().forgetAdded();
            compare();
        });
    }

    /** 지우기 전에 물을 것을 알아본다. 답은 {@link State#question} 으로 온다 */
    public void askRemoval(Market seen, Market.Item item) {
        if (item.feature == null) ask(seen, item.id, null, Set.of());
        else begin(Market.Act.REMOVE, item.name, 1, () -> {
            Question q = question(seen, new Extensions.Removal(item.id, List.of(), List.of(), List.of(), List.of(item.feature.data()), List.of()), null, Set.of(), item.feature);
            synchronized (this) { question = q; }
        });
    }

    /** 함께 쓸 수 없는 것을 지우고 깐다: 지우기부터 묻는다 */
    public void askSwap(Market seen, Market.Item item, Set<String> optional) { ask(seen, item.conflicts.get(0), item, optional); }

    private void ask(Market seen, String id, Market.Item then, Set<String> optional) {
        begin(Market.Act.REMOVE, seen.name(id), 1, () -> {
            Question q = question(seen, extensions.planRemoval(id), then, optional, null);
            synchronized (this) { question = q; }
        });
    }

    private static Question question(Market seen, Extensions.Removal p, Market.Item then, Set<String> optional, AppFeatures.Feature feature) {
        List<String> lines = new ArrayList<>();
        if (!p.open().isEmpty()) lines.add(Texts.get(R.string.ext_closes, names(seen, p.open())));
        if (!p.dependents().isEmpty()) lines.add(Texts.get(R.string.market_remove_dependents, names(seen, p.dependents())));
        if (!p.orphans().isEmpty()) lines.add(Texts.get(R.string.market_remove_orphans, names(seen, p.orphans())));
        if (!p.data().isEmpty()) lines.add(Texts.get(R.string.market_remove_data, words(p.data())));
        if (!p.changed().isEmpty()) lines.add(Texts.get(R.string.market_remove_changed, words(p.changed())));
        if (then != null) lines.add(Texts.get(R.string.market_swap_note, then.name));
        String name = seen.name(p.id());
        return new Question(then == null ? Texts.get(R.string.market_remove_title, name) : Texts.get(R.string.market_swap_title, name, then.name),
                lines, !p.data().isEmpty(), !p.changed().isEmpty(), then, p, name, optional, feature);
    }

    private static String names(Market seen, List<String> ids) { return ids.stream().map(seen::name).collect(Collectors.joining(", ")); }
    private static String words(List<String> paths) { return paths.stream().map(UntrustedText::word).collect(Collectors.joining(", ")); }

    /** 묻던 것을 그만두고 지난 결과를 치운다 */
    public void dismiss() {
        synchronized (this) {
            if (question == null && (results.isEmpty() || job != null)) return;
            question = null;
            if (job == null) results = List.of();
        }
        tell();
    }

    /**
     * 물은 것에 답했다: 지운다. 지운 뒤에 깔 것이 있으면 이어서 깐다.
     *
     * @param purge       설정과 데이터도 지운다
     * @param keepChanged 바뀐 파일을 되돌리지 않고 그대로 둔다
     */
    public void remove(Question q, boolean purge, boolean keepChanged) {
        synchronized (this) {
            if (question != q) return;   // 두 번 누름
            question = null;
        }
        begin(Market.Act.REMOVE, q.name, 1, () -> {
            if (q.feature != null) {
                List<String> users = onMain(() -> features.remove(q.feature, purge));
                result(users.isEmpty() ? new Extensions.Result(true, Texts.get(R.string.ext_removed, q.name), List.of())
                        : new Extensions.Result(false, Texts.get(R.string.ext_remove_failed, Texts.get(R.string.market_feature_used, String.join(", ", users))), List.of()));
                return;
            }
            // 보인 것에 없던 기대는 확장이 그새 생겼으면 지우지 않고 까닭이 온다
            Extensions.Result r = extensions.remove(q.plan.id(), !q.plan.dependents().isEmpty(), purge, keepChanged);
            result(r);
            if (!r.done() || q.then == null) return;
            synchronized (this) {
                if (stopping) return;
                job = new Job(Market.Act.INSTALL, q.then.name, 1, 1, null);
            }
            result(take(q.then, q.optional));
        });
    }

    /** 하던 일을 그만둔다. 이미 다 깐 것과 제거는 그대로 끝난다 ({@link Extensions#cancel}) */
    public void cancel() {
        synchronized (this) {
            if (job == null) return;
            stopping = true;
        }
        extensions.cancel();
    }

    private <T> T onMain(Supplier<T> s) throws InterruptedException {
        FutureTask<T> t = new FutureTask<>(s::get);
        main.execute(t);
        try {
            return t.get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    private interface Task { void run() throws IOException, InterruptedException; }

    /** 일 하나의 처음과 끝. 끝나면 깔린 것을 다시 견준 다음에 일이 없어진다: 끝났다면서 '설치' 가 그대로 보이지 않게 */
    private boolean begin(Market.Act act, String name, int of, Task task) {
        synchronized (this) {
            if (job != null) return false;
            job = new Job(act, name, 1, of, null);
            stopping = false;
            question = null;
            results = List.of();
        }
        tell();
        work.execute(() -> {
            try {
                task.run();
            } catch (IOException | InterruptedException e) {   // 제거하기 전에, 또는 여럿을 하는 사이에 깔린 것을 읽다가. 나머지는 Extensions 가 글로 준다
                Log.w(Extensions.TAG, "마켓이 시킨 일을 하지 못함", e);
                result(new Extensions.Result(false, Texts.get(act == Market.Act.REMOVE ? R.string.ext_remove_failed : act == Market.Act.UPDATE ? R.string.ext_update_failed : R.string.ext_failed, FailureText.text(e)), List.of()));
            } finally {
                synchronized (this) { stopping = false; }   // 그만두기는 그 일의 것이다: 견주는 사이에 MCP 나 복원이 시작한 일까지 그만두지 않게
                compare();
                synchronized (this) { job = null; }
                tell();
            }
        });
        return true;
    }

    private void result(Extensions.Result r) {
        synchronized (this) {
            List<Extensions.Result> all = new ArrayList<>(results);
            all.add(r);
            results = List.copyOf(all);
        }
    }
}
