package io.github.gjaku1031.pocketop;

import android.text.InputType;

import io.github.gjaku1031.pocketop.extension.ExtensionSetting;
import io.github.gjaku1031.pocketop.extension.KeyPairs;
import io.github.gjaku1031.pocketop.favourite.AndroidFavouritePort;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/** 확장의 단축키와 앱의 짝을 고치는 폰의 창들 (규격 3.8 의 {@code keys}, #160): 짝의 목록 → 짝 하나 → 키를 적거나 앱을 고른다. 메인 스레드 */
final class KeyPairDesk {
    private final PhoneScreen pocketop;
    private final PocketopActivity act;
    /** 앱의 이름. 앱을 고르는 창을 한 번 열기 전에는 id 로 보인다 */
    private final Map<String, String> names = new LinkedHashMap<>();

    KeyPairDesk(PhoneScreen pocketop) {
        this.pocketop = pocketop;
        this.act = pocketop.act;
    }

    void open(ExtensionSetting s, String value) {
        KeyPairs now = KeyPairs.of(value);
        Map<String, Runnable> what = new LinkedHashMap<>();
        for (KeyPairs.Pair p : now.all()) what.put(p.key() + "   " + name(p.app()), () -> edit(s, now, p));
        if (!now.full()) what.put(Texts.get(R.string.setting_keys_add), () -> key("", now, key -> app(app -> change(s, all -> all.full() ? all : all.with(key, app)))));
        pocketop.ask(s.label(), s.sub(), what);
    }

    private void edit(ExtensionSetting s, KeyPairs now, KeyPairs.Pair p) {
        Map<String, Runnable> what = new LinkedHashMap<>();
        what.put(Texts.get(R.string.setting_keys_app), () -> app(app -> change(s, all -> all.with(p.key(), app))));
        what.put(Texts.get(R.string.setting_keys_key), () -> key(p.key(), now, key -> change(s, all -> all.moved(p.key(), key))));
        what.put(Texts.get(R.string.setting_keys_remove), () -> change(s, all -> all.without(p.key())));
        pocketop.ask(p.key(), name(p.app()), what);
    }

    /** 바꾼 뒤의 값이 짝의 규칙에 맞지 않으면 저장하는 쪽이 버린다 */
    private void change(ExtensionSetting s, UnaryOperator<KeyPairs> to) { pocketop.changeSetting(s, v -> to.apply(KeyPairs.of((String) v)).text()); }

    /** 쓸 수 없는 키면 창을 닫지 않고 칸에 알린다 ({@code MoonlightPage.type}). 이미 짝지은 키와 검색창의 키는 까닭을 알린다 */
    private void key(String was, KeyPairs now, Consumer<String> done) {
        pocketop.moonPage.type(Texts.get(R.string.setting_keys_key), Texts.get(R.string.setting_keys_type), "Alt+2", Texts.get(R.string.page_ok), KeyPairs::key, key -> {
            if (key.equals(was)) return;
            if (now.find(key) != null) { act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.setting_keys_taken, key)); return; }
            if (((PocketopApp) act.getApplication()).searchBox() && key.equals(act.settings.searchKey())) { act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.setting_keys_search, key)); return; }
            done.accept(key);
        }, e -> {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            e.setText(was);
            e.selectAll();
        });
    }

    /** 하는 일 넷이 먼저, 그 아래 우분투가 읽어 준 앱들. 우분투가 꺼져 있으면 넷과 까닭만 */
    private void app(Consumer<String> done) {
        pocketop.ask(Texts.get(R.string.setting_keys_app), Texts.get(R.string.favourite_apps_loading), Map.of());
        int mine = pocketop.picks();
        ((PocketopApp) act.getApplication()).favouritePort().apps((apps, why) -> {
            if (act.isDestroyed() || pocketop.picks() != mine) return;
            List<AndroidFavouritePort.App> found = new ArrayList<>();
            if (apps != null) for (AndroidFavouritePort.App a : apps) if (KeyPairs.app(a.id())) found.add(a);
            Map<String, Runnable> what = new LinkedHashMap<>();
            for (String role : KeyPairs.ROLES) what.put(name(role), () -> done.accept(role));
            for (AndroidFavouritePort.App a : found) {
                names.put(a.id(), a.name());
                what.put(what.containsKey(a.name()) ? a.name() + " (" + a.id() + ")" : a.name(), () -> done.accept(a.id()));
            }
            pocketop.ask(Texts.get(R.string.setting_keys_app), why, what);
        });
    }

    private String name(String app) {
        switch (app) {
            case "browser": return Texts.get(R.string.setting_keys_browser);
            case "terminal": return Texts.get(R.string.setting_keys_terminal);
            case "files": return Texts.get(R.string.setting_keys_files);
            case "settings": return Texts.get(R.string.setting_keys_settings);
            default: return names.getOrDefault(app, app);
        }
    }
}
