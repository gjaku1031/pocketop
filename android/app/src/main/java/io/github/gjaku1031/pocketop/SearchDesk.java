package io.github.gjaku1031.pocketop;

import android.os.SystemClock;

import io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort;
import io.github.gjaku1031.pocketop.favourite.Favourite;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.search.ClipHistory;
import io.github.gjaku1031.pocketop.search.SearchItem;
import io.github.gjaku1031.pocketop.search.SearchModel;
import io.github.gjaku1031.pocketop.settings.PocketopSettings.Find;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;

/**
 * 검색창이 찾는 것과 고른 뒤의 일 (#160, ADR-0061). 일은 모두 폰 화면에 이미 있는 길로 한다: 앱은 즐겨찾기 타일의 길, 스트리밍은 PC 타일의 길.
 * Activity 하나에 하나, 메인 스레드
 */
final class SearchDesk implements SearchModel.Source {
    private static final String APP = "app:", WINDOW = "window:", PC = "pc:", FAVOURITE = "favourite:", CLIP = "clip:",
            DESKTOP = "desktop", SETTINGS = "settings", MARKET = "market", CLEAR = "clear";
    /** 앱 목록은 게스트의 파이썬이 읽는다 (1초쯤): 잇달아 열 때마다 돌리지 않는다 */
    private static final long APPS_FRESH_MS = 60_000;

    private final PocketopActivity act;
    private final Session session;
    /** 찾을 것이 늦게 왔다: 열려 있는 검색창을 다시 그린다 */
    private final Runnable changed;
    private List<AndroidFavouritePort.App> apps = List.of();
    private String appsWhy;
    private long appsAt = -APPS_FRESH_MS;
    private boolean loading, loadingWindows;
    /** 열 때마다 새로 묻는다: 제목과 차례가 늘 바뀐다 */
    private List<AndroidFavouritePort.Window> windows = List.of();
    private List<SearchItem> items = List.of();

    SearchDesk(PocketopActivity act, Session session, Runnable changed) {
        this.act = act;
        this.session = session;
        this.changed = changed;
    }

    private PocketopApp app() { return (PocketopApp) act.getApplication(); }
    private ClipHistory history() { return app().clipHistory(); }

    /** 검색창을 열기 바로 앞 */
    void opening() {
        windows = List.of();
        collect();
        windows();
        long now = SystemClock.elapsedRealtime();
        if (loading || !act.settings.finds(Find.APPS) || appsWhy == null && now - appsAt < APPS_FRESH_MS) return;
        loading = true;
        app().favouritePort().apps((got, why) -> {
            loading = false;
            if (act.isDestroyed()) return;
            appsWhy = why;
            if (got != null) {
                apps = got;
                appsAt = SystemClock.elapsedRealtime();
            }
            collect();
            changed.run();
        });
    }

    /** 열린 창을 묻는다. 우분투가 꺼져 있거나 답이 없으면 창의 줄만 없다: 까닭을 적지 않는다 */
    private void windows() {
        if (loadingWindows || !act.settings.finds(Find.WINDOWS) || session.apps().notice().kind != MonitorNotice.Kind.NONE) return;
        loadingWindows = true;
        app().favouritePort().windows(got -> {
            loadingWindows = false;
            if (act.isDestroyed()) return;
            windows = got;
            collect();
            changed.run();
        });
    }

    /** 앱을 찾지 못하는 까닭. 없으면 null */
    String note() {
        if (!act.settings.finds(Find.APPS)) return null;
        if (appsWhy != null) return appsWhy;
        return loading && apps.isEmpty() ? Texts.get(R.string.favourite_apps_loading) : null;
    }

    private void collect() {
        List<SearchItem> out = new ArrayList<>();
        if (act.settings.finds(Find.ACTIONS)) actions(out);
        if (history().on()) out.add(action(SearchModel.CLIPS, R.string.search_clips, Texts.get(R.string.search_clips_count, history().size()), R.string.search_words_clips));
        if (act.settings.finds(Find.APPS)) for (AndroidFavouritePort.App a : apps)
            out.add(new SearchItem(SearchItem.Kind.APP, APP + a.id(), a.name(), "", a.id().replace('.', ' ')));
        for (AndroidFavouritePort.Window w : windows) out.add(new SearchItem(SearchItem.Kind.WINDOW, WINDOW + w.id(), w.title(), w.app(), w.appId().replace('.', ' ')));
        items = out;
    }

    private void actions(List<SearchItem> out) {
        if (session.monitorApp() != MonitorApp.DESKTOP) out.add(action(DESKTOP, R.string.search_desktop, "", R.string.search_words_desktop));
        if (session.gameStreaming()) for (StreamPc p : session.moonlight().pcs()) {
            String name = Favourite.name(p.name);
            out.add(new SearchItem(SearchItem.Kind.ACTION, PC + p.uuid, Texts.get(R.string.search_stream, name == null ? Favourite.Kind.PC.label() : name), "", Texts.get(R.string.search_words_stream)));
        }
        for (Favourite f : act.settings.favourites().all()) out.add(new SearchItem(SearchItem.Kind.ACTION, FAVOURITE + f.id(), f.name(), f.kind().label(), ""));
        String phone = Texts.get(R.string.search_on_phone);
        out.add(action(SETTINGS, R.string.search_settings, phone, R.string.search_words_settings));
        out.add(action(MARKET, R.string.search_market, phone, R.string.search_words_market));
    }

    private static SearchItem action(String id, int title, String sub, int words) { return new SearchItem(SearchItem.Kind.ACTION, id, Texts.get(title), sub, Texts.get(words)); }

    @Override public List<SearchItem> items() { return items; }
    @Override public boolean calc() { return act.settings.finds(Find.CALC); }
    @Override public String calcHint() { return Texts.get(R.string.search_calc_hint); }

    @Override public List<SearchItem> clips() {
        List<SearchItem> out = new ArrayList<>();
        long now = SystemClock.elapsedRealtime();
        for (ClipHistory.Clip c : history().list()) {
            long min = (now - c.at()) / 60_000;
            out.add(new SearchItem(SearchItem.Kind.CLIP, CLIP + c.id(), c.text().strip().replaceAll("\\s+", " "), min < 1 ? Texts.get(R.string.search_clip_now) : Texts.get(R.string.search_clip_minutes, min), c.text()));
        }
        if (!out.isEmpty()) out.add(new SearchItem(SearchItem.Kind.ACTION, CLEAR, Texts.get(R.string.search_clips_clear), "", Texts.get(R.string.search_clips_clear)));
        return out;
    }

    @Override public void run(SearchItem it) {
        String id = it.id();
        if (it.kind() == SearchItem.Kind.CALC) { copy(id); return; }
        if (id.startsWith(APP)) { open(id.substring(APP.length()), it.title()); return; }
        if (it.kind() == SearchItem.Kind.WINDOW) { focus(id.substring(WINDOW.length())); return; }
        if (id.startsWith(PC)) { stream(id.substring(PC.length())); return; }
        if (id.startsWith(FAVOURITE)) { act.pocketop.favourite(id.substring(FAVOURITE.length())); return; }
        if (id.startsWith(CLIP)) {
            for (ClipHistory.Clip c : history().list()) if (id.equals(CLIP + c.id())) { copy(c.text()); return; }
            return;   // 그새 시간이 지나 지워졌다
        }
        switch (id) {
            case DESKTOP: act.openApp(MonitorApp.DESKTOP); break;
            case SETTINGS: act.pocketop.show(PhoneScreenTiles.Page.SETTINGS); break;
            case MARKET: act.pocketop.show(PhoneScreenTiles.Page.MARKET); break;
            case CLEAR:
                history().clear();
                act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.search_clips_cleared));
                break;
            default: break;
        }
    }

    /** 무엇을 복사했는지는 알리지 않는다: 잠깐 알림은 로그에 남는다 */
    private void copy(String text) {
        act.clips.give(text);
        act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.search_copied));
    }

    /** 스트리밍이 앞이면 데스크탑을 앞으로 부른다 ({@code FavouriteDesk.open} 과 같은 규칙) */
    private void open(String id, String name) {
        if (session.apps().notice().kind != MonitorNotice.Kind.NONE) { failed(name, Texts.get(R.string.favourite_no_desktop)); return; }
        session.apps().showDesktop();
        app().favouritePort().open(id, true, why -> { if (why != null) failed(name, why); });
    }

    /** 안 됐을 때 어느 창이었는지는 적지 않는다: 잠깐 알림은 로그에 남고 제목이 새면 안 된다 */
    private void focus(String id) {
        session.apps().showDesktop();
        app().favouritePort().focus(id, why -> { if (why != null) app().favouritePort().tell(why); });
    }

    private void failed(String name, String why) { app().favouritePort().tell(Texts.get(R.string.favourite_failed, name, why)); }

    private void stream(String uuid) {
        for (StreamPc p : session.moonlight().pcs()) {
            if (!p.uuid.equals(uuid)) continue;
            session.moonlight().select(p);
            act.openApp(MonitorApp.MOONLIGHT);
            act.pocketop.show(PhoneScreenTiles.Page.MOONLIGHT);   // 붙지 못한 까닭은 그 페이지가 보인다
            return;
        }
    }
}
