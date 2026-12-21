package io.github.gjaku1031.pocketop.screen.phone;

import android.graphics.Typeface;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort;
import io.github.gjaku1031.pocketop.favourite.Favourite;
import io.github.gjaku1031.pocketop.favourite.FavouriteRuns;
import io.github.gjaku1031.pocketop.favourite.Favourites;
import io.github.gjaku1031.pocketop.favourite.Shortcut;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.monitorapp.MonitorNotice;
import io.github.gjaku1031.pocketop.moonlight.StreamPc;
import io.github.gjaku1031.pocketop.screen.settings.SettingsView;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * 즐겨찾기 타일을 만들고 고치고 누르는 폰의 화면 (ADR-0058).
 * 목록을 쓰는 자리는 이 클래스 하나다: 명령을 담은 타일을 사람이 폰에서 적은 것만 있게 하려고, 명령·디버그 인텐트에는 쓰는 길을 두지 않는다.
 */
final class FavouriteDesk {
    /** 고를 글리프. 앱에 든 Nerd 글꼴의 Font Awesome 것이다 */
    private static final String[] GLYPHS = {
            "\uf005", "\uf004", "\uf0e7", "\uf015", "\uf002", "\uf0ac", "\uf0e0", "\uf086", "\uf001", "\uf008",
            "\uf03e", "\uf030", "\uf07b", "\uf15b", "\uf040", "\uf02d", "\uf073", "\uf0ae", "\uf121", "\uf120",
            "\uf126", "\uf188", "\uf1c0", "\uf233", "\uf0c2", "\uf019", "\uf0ad", "\uf013", "\uf023", "\uf11b",
            "\uf04b", "\uf028", "\uf11c", "\uf2d0", "\uf108"};
    private static final int GLYPH_COLUMNS = 5;

    private final PhoneScreen pocketop;
    private final PocketopActivity act;
    private final Session session;
    private final Typeface iconFace;

    FavouriteDesk(PhoneScreen pocketop, Session session, Typeface iconFace) {
        this.pocketop = pocketop;
        this.act = pocketop.act;
        this.session = session;
        this.iconFace = iconFace;
    }

    /** 페어링한 PC 의 uuid */
    static Set<String> pcs(Session session) {
        Set<String> out = new HashSet<>();
        for (StreamPc p : session.moonlight().pcs()) out.add(p.uuid);
        return out;
    }

    private FavouriteRuns runs() { return AndroidFavouritePort.runs(); }

    // ================= 만들기 =================
    /** 홈의 빈칸을 눌렀다: 무엇을 만들지 고른다 */
    void add(int cell) {
        boolean phone = !PhoneScreenTiles.placedPhoneOutput(act.settings.tiles(HomeSlots.Area.HOME.when(act.settings.sideColumn())))
                && pocketop.gather.state().desktopUsable();
        if (act.settings.favourites().full() && !phone) { warn(Texts.get(R.string.favourite_full)); return; }
        Map<String, Runnable> what = new LinkedHashMap<>();
        if (phone) what.put(Texts.get(R.string.home_phone_output), () -> placed(
                PhoneScreenTiles.added(act.settings::tiles, act.settings.sideColumn(), pocketop.homeTiles(), PhoneScreenTiles.PHONE_OUTPUT, cell)));
        if (act.settings.favourites().full()) { pocketop.ask(Texts.get(R.string.favourite_add), null, what); return; }
        what.put(Favourite.Kind.APP.label(), () -> addApp(cell));
        what.put(Favourite.Kind.KEYS.label(), () -> keys("", keys -> name(auto(Favourite.Kind.KEYS, keys), n -> create(cell, Favourite.Kind.KEYS, n, keys, ""))));
        what.put(Favourite.Kind.COMMAND.label(), () -> command("", c -> name(auto(Favourite.Kind.COMMAND, c), n -> create(cell, Favourite.Kind.COMMAND, n, c, ""))));
        if (!session.moonlight().pcs().isEmpty()) what.put(Favourite.Kind.PC.label(), () -> addPc(cell));
        what.put(Favourite.Kind.PHONE_SCREEN.label(), () -> create(cell, Favourite.Kind.PHONE_SCREEN, Texts.get(R.string.phone_dark_tile), Favourite.TOGGLE, ""));
        pocketop.ask(Texts.get(R.string.favourite_add), null, what);
    }

    /** 앱 목록은 우분투가 읽어 준다 (1초쯤). 그새 창을 닫았으면 띄우지 않는다 */
    private void addApp(int cell) {
        pocketop.ask(Favourite.Kind.APP.label(), Texts.get(R.string.favourite_apps_loading), Map.of());
        int mine = pocketop.picks();
        AndroidFavouritePort.get().apps((apps, why) -> {
            if (act.isDestroyed() || pocketop.picks() != mine) return;
            if (apps == null || apps.isEmpty()) {
                pocketop.ask(Favourite.Kind.APP.label(), why != null ? why : Texts.get(R.string.favourite_apps_none), Map.of());
                return;
            }
            Map<String, Runnable> what = new LinkedHashMap<>();
            for (AndroidFavouritePort.App a : apps) {
                String shown = what.containsKey(a.name()) ? a.name() + " (" + a.id() + ")" : a.name();   // 이름이 같은 앱이 둘일 수 있다
                what.put(shown, () -> create(cell, Favourite.Kind.APP, a.name(), a.id(), a.picture()));
            }
            pocketop.ask(Favourite.Kind.APP.label(), null, what);
        });
    }

    private void addPc(int cell) {
        Map<String, Runnable> what = new LinkedHashMap<>();
        for (StreamPc p : session.moonlight().pcs()) {
            String name = Favourite.name(p.name);
            String tile = name == null ? Favourite.Kind.PC.label() : name;
            what.put(what.containsKey(tile) ? tile + " (" + p.uuid + ")" : tile, () -> create(cell, Favourite.Kind.PC, tile, p.uuid, ""));
        }
        pocketop.ask(Favourite.Kind.PC.label(), null, what);
    }

    private void create(int cell, Favourite.Kind kind, String name, String value, String picture) {
        Favourites all = act.settings.favourites();
        Favourite f = new Favourite(all.next(), kind, name, value, "", picture);
        if (!f.valid() || all.full()) { warn(Texts.get(R.string.favourite_unusable)); return; }
        place(PhoneScreenTiles.added(act.settings::tiles, act.settings.sideColumn(), pocketop.homeTiles(), f.id(), cell));
        save(all.with(f));
        act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.favourite_added));
    }

    /**
     * 명령 {@code favourite add} (ADR-0070 결정 3): 빈칸을 눌러 고른 것과 같은 검사({@link Favourite#valid})와 저장으로 홈 끝에 만든다.
     * 앱 타일은 앱 목록의 그림 없이 글자 아이콘으로 만든다.
     * @param kind  종류
     * @param name  이름. 빈 글이면 할 일에서 짓는다 (앱은 id, PC 는 PC 의 이름)
     * @param value 앱은 데스크톱 항목 id, 단축키는 {@code Ctrl+Alt+T} 꼴, 명령은 셸 명령, PC 는 PC 의 이름이나 uuid, 폰 화면은 {@code toggle}
     * @return 만들 수 없는 이유 (앱의 언어). 만들었으면 null
     */
    String addFromCommand(Favourite.Kind kind, String name, String value) {
        Favourites all = act.settings.favourites();
        if (all.full()) return Texts.get(R.string.favourite_full);
        String v = value.strip(), shown = null;
        switch (kind) {
            case KEYS: { Shortcut s = Shortcut.parse(v); v = s == null ? null : s.text(); break; }
            case COMMAND: v = Favourite.command(v); break;
            case PC:
                String found = null;
                for (StreamPc p : session.moonlight().pcs())
                    if (p.uuid.equalsIgnoreCase(v) || p.name.equalsIgnoreCase(v)) { found = p.uuid; shown = p.name; }
                v = found;
                break;
            case PHONE_SCREEN: shown = Texts.get(R.string.phone_dark_tile); break;
            default: shown = v; break;
        }
        if (v == null) return Texts.get(R.string.favourite_unusable);
        String n = Favourite.name(name.isEmpty() ? (shown != null ? shown : auto(kind, v)) : name);
        if (n == null) n = kind.label();
        Favourite f = new Favourite(all.next(), kind, n, v, "", "");
        if (!f.valid()) return Texts.get(R.string.favourite_unusable);
        place(PhoneScreenTiles.added(act.settings::tiles, act.settings.sideColumn(), pocketop.homeTiles(), f.id(), -1));
        save(all.with(f));
        return null;
    }

    /**
     * 명령 {@code favourite remove}: 꾹 눌러 '삭제' 와 같다.
     * @param id 즐겨찾기 타일 id
     * @return 없는 타일이면 false
     */
    boolean removeById(String id) {
        Favourite f = act.settings.favourites().find(id);
        if (f == null) return false;
        remove(f);
        return true;
    }

    // ================= 고치기 =================
    /** 꾹 눌러 제자리에 놓았다 */
    void edit(Favourite f) {
        Map<String, Runnable> what = new LinkedHashMap<>();
        what.put(Texts.get(R.string.favourite_edit_name), () -> name(f.name(), n -> change(f.renamed(n))));
        if (f.kind() == Favourite.Kind.KEYS) what.put(Texts.get(R.string.favourite_edit_keys), () -> keys(f.value(), v -> change(f.valued(v))));
        if (f.kind() == Favourite.Kind.COMMAND) what.put(Texts.get(R.string.favourite_edit_command), () -> command(f.value(), v -> change(f.valued(v))));
        what.put(Texts.get(R.string.favourite_edit_icon), () -> icon(f));
        pocketop.iconChoices(f.id(), what);
        what.put(Texts.get(R.string.favourite_remove), () -> remove(f));
        boolean written = f.kind() == Favourite.Kind.KEYS || f.kind() == Favourite.Kind.COMMAND;
        pocketop.ask(f.name(), written ? f.value() : null, what);
    }

    private void change(Favourite to) {
        Favourite was = act.settings.favourites().find(to.id());
        if (was == null || !to.valid()) return;
        save(act.settings.favourites().replaced(to));
        if (!was.value().equals(to.value()) && !runs().running(to.id())) runs().forget(to.id());   // 앞의 할 일이 안 된 까닭이다
    }

    private void remove(Favourite f) {
        place(PhoneScreenTiles.removed(act.settings::tiles, f.id()));
        save(act.settings.favourites().without(f.id()));
        runs().forget(f.id());
        pocketop.dropTileIcon(f.id());
    }

    private void icon(Favourite f) {
        LinearLayout all = SettingsView.column(act);
        LinearLayout row = null;
        for (int i = 0; i < GLYPHS.length; i++) {
            String g = GLYPHS[i];
            if (i % GLYPH_COLUMNS == 0) all.addView(row = new LinearLayout(act), SettingsView.gap(act));
            TextView t = SettingsView.text(act, g, 24, g.equals(f.glyph()) ? TileGrid.ON : TileGrid.ACCENT, false);
            t.setTypeface(iconFace);
            t.setGravity(Gravity.CENTER);
            SettingsView.press(act, t, TileGrid.TILE, () -> { pocketop.closePick(); drawn(f, g); });
            t.setPadding(0, t.getPaddingTop(), 0, t.getPaddingBottom());   // 다섯이 한 줄에 들게
            row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        TextView first = SettingsView.text(act, Texts.get(R.string.favourite_icon_first), 17, TileGrid.TEXT, true);
        first.setGravity(Gravity.CENTER_VERTICAL);
        SettingsView.press(act, first, TileGrid.TILE, () -> { pocketop.closePick(); drawn(f, ""); });
        all.addView(first, SettingsView.gap(act));
        pocketop.pick(Texts.get(R.string.favourite_edit_icon), all);
    }

    /** 글자 아이콘을 골랐다: 고른 그림이 있으면 그 위를 덮고 있으므로 그림을 뗀다 */
    private void drawn(Favourite f, String glyph) {
        change(f.drawn(glyph));
        pocketop.dropTileIcon(f.id());
    }

    /** 둘째 화면 타일을 홈에서 뺀다. 고른 아이콘 그림도 뗀다 */
    void removePhoneOutput() {
        placed(PhoneScreenTiles.removed(act.settings::tiles, PhoneScreenTiles.PHONE_OUTPUT));
        pocketop.dropTileIcon(PhoneScreenTiles.PHONE_OUTPUT);
    }

    /** 자리를 적고 다시 그린다 (즐겨찾기 목록은 그대로) */
    private void placed(Map<HomeSlots.Area, String> slots) {
        place(slots);
        SettingEffects.of(act).changed(PocketopSettings.HOME_TILES);
    }

    private void place(Map<HomeSlots.Area, String> slots) { slots.forEach(act.settings::setTiles); }

    private void save(Favourites all) {
        act.settings.setFavourites(all);
        SettingEffects.of(act).changed(PocketopSettings.FAVOURITES);   // 바뀜으로 다시 그린다 (자리도 같이 읽힌다)
    }

    // ================= 글 받기 =================
    private void name(String now, Consumer<String> done) {
        type(Texts.get(R.string.favourite_name), null, Texts.get(R.string.favourite_name_hint), Favourite::name, Favourite.MAX_NAME, now, done);
    }

    private void keys(String now, Consumer<String> done) {
        type(Favourite.Kind.KEYS.label(), Texts.get(R.string.favourite_keys_sub), Shortcut.EXAMPLE, text -> {
            Shortcut s = Shortcut.parse(text);
            return s == null ? null : s.text();
        }, Favourite.MAX_NAME, now, done);
    }

    private void command(String now, Consumer<String> done) {
        type(Favourite.Kind.COMMAND.label(), Texts.get(R.string.favourite_command_sub), "xdg-open https://example.com", Favourite::command, Favourite.MAX_COMMAND, now, done);
    }

    private void type(String title, String text, String hint, UnaryOperator<String> read, int max, String now, Consumer<String> done) {
        pocketop.moonPage.type(title, text, hint, Texts.get(R.string.page_ok), read, done, (EditText e) -> {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            e.setFilters(new InputFilter[] {new InputFilter.LengthFilter(max)});
            e.setText(now);
            e.selectAll();
        });
    }

    private static String auto(Favourite.Kind kind, String value) {
        String n = Favourite.autoName(kind, value);
        return n == null ? "" : n;
    }

    // ================= 누르기 =================
    /** 만든 타일을 눌렀다. 그새 지워졌으면 아무 일 없다 */
    void press(String id) {
        Favourite f = act.settings.favourites().find(id);
        if (f == null) return;
        PhoneScreenState s = pocketop.gather.state();
        String resting = PhoneScreenTiles.resting(f, s);
        if (resting != null) { AndroidFavouritePort.get().tell(Texts.get(R.string.favourite_failed, f.name(), resting)); return; }
        switch (f.kind()) {
            case APP: open(f); break;
            case KEYS: strike(f, s); break;
            case COMMAND:
                if (runs().running(id)) pocketop.ask(f.name(), Texts.get(R.string.favourite_running_now), Map.of(Texts.get(R.string.favourite_stop), () -> runs().stop(id)));
                else runs().command(f);
                break;
            case PC: stream(f); break;
            case PHONE_SCREEN: {
                String no = PhoneDarkWords.flip(act);
                if (no != null) warn(no);
                break;
            }
        }
    }

    /** 스트리밍이 앞이면 데스크탑을 앞으로 부른다. 데스크탑이 꺼져 있으면 부르지 않는다: 하던 스트리밍만 끊긴다 */
    private void open(Favourite f) {
        if (runs().running(f.id())) return;
        if (session.apps().notice().kind != MonitorNotice.Kind.NONE) { runs().failed(f, Texts.get(R.string.favourite_no_desktop)); return; }
        boolean away = session.apps().front() != MonitorApps.Front.DESKTOP;
        session.apps().showDesktop();
        runs().open(f, away);
    }

    private void strike(Favourite f, PhoneScreenState s) {
        Shortcut keys = Shortcut.parse(f.value());
        String problem = act.presentation != null ? null : s.monitor.problem() != null ? s.monitor.problem() : Texts.get(R.string.favourite_keys_nowhere);
        if (problem == null && !session.apps().strike(keys, act.keyboardLayouts.effective())) problem = Texts.get(R.string.favourite_keys_nowhere);
        if (problem == null) runs().worked(f);
        else runs().failed(f, problem);
    }

    /** 그 PC 를 고르고 스트리밍을 앞으로: 게임 스트리밍 페이지에서 PC 카드를 누르고 타일을 누른 것과 같다. 붙지 못한 까닭은 그 페이지가 보인다 */
    private void stream(Favourite f) {
        for (StreamPc p : session.moonlight().pcs()) {
            if (!p.uuid.equals(f.value())) continue;
            session.moonlight().select(p);
            act.openApp(MonitorApp.MOONLIGHT);
            pocketop.show(PhoneScreenTiles.Page.MOONLIGHT);
            return;
        }
    }

    private void warn(String text) { act.toast(PhoneHeadline.Toast.WARN, text); }
}
