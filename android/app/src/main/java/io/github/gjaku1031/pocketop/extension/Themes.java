package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.PocketopColors;
import io.github.gjaku1031.pocketop.ui.Palette;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetLayout;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 테마를 입히고 벗긴다 (규격 3.7, ADR-0051). 한 번에 하나만 입는다. 폰 화면의 것은 여기가, 데스크탑의 것은 엔진이 바꾸고 되돌린다.
 * <p>
 * 폰 화면의 값과 {@link WornTheme 기록}은 한 번에 적힌다. 배경은 확장도 바꾸므로 값이 아니라 차례로 넣고 뺀다 ({@link WallpaperTurns}). 데스크탑은 그럴 수 없어서, 만지기 전에 하려는 일을 기록에 먼저 적는다.
 * 끊기면 {@link #settle} 이 그것을 보고 하기 전으로 돌리거나 끝낸다.
 * {@link Extensions} 의 일 하나 안에서만 부른다: 확장을 깔거나 지우는 일과 겹치지 않는다.
 */
final class Themes {
    /** 폰 화면의 것 */
    interface Phone {
        /** 설정 저장소의 글. 저장된 적이 없으면 null */
        String get(String key);
        /** 한 번에 적고 화면에 알린다. 값이 null 이면 지운다 */
        void put(Map<String, String> values) throws IOException;
        /** 배경 그림을 앱의 폴더에 넣는다. 설정에 둘 이름을 돌려준다 */
        String wallpaper(File image) throws IOException;
        /** 그 이름들 밖의 배경 그림을 치운다 */
        void sweep(Set<String> wallpapers);
    }

    /** 데스크탑의 것 (엔진). 안 되면 까닭을 {@code ShownFailure} 로 던진다 */
    interface Desktop {
        /** 우분투 데스크탑이 깔려 있다. false 면 아래 것을 부르지 않는다 */
        boolean ready();
        /**
         * 입힌다. 실패하면 입히기 전으로 되돌린 뒤다. 알릴 줄을 돌려준다
         *
         * @param again 벗겨 둔 것을 다시 입힌다: 사람이 이 테마 위에 골라 둔 배경화면은 그대로 둔다
         */
        List<String> on(Theme t, boolean again) throws IOException, InterruptedException;
        /** 입힌 뒤에 바뀐 파일 */
        List<String> changed() throws IOException, InterruptedException;
        /** 벗긴다. 입힌 것이 없으면 아무 일도 하지 않는다. keep 이면 바뀐 파일은 그대로 둔다. 알릴 줄을 돌려준다 */
        List<String> off(boolean keep) throws IOException, InterruptedException;
    }

    /** 깔려 있는 확장의 것. 부를 때마다 새로 읽는다: 확장을 막 올린 뒤에도 부른다 */
    interface Installed {
        List<Theme> themes() throws IOException;
        /** 폰 화면에 놓을 수 있는 위젯 모두 (앱의 것도) */
        Collection<Widget> widgets() throws IOException;
    }

    private static final String TAG = "PocketopTheme";

    private final Phone phone;
    private final WallpaperTurns wallpapers;
    private final Desktop desktop;
    private final Installed installed;

    Themes(Phone phone, Desktop desktop, Installed installed) {
        this.phone = phone;
        this.wallpapers = new WallpaperTurns(phone);
        this.desktop = desktop;
        this.installed = installed;
    }

    private WornTheme worn() { return WornTheme.read(phone.get(PocketopSettings.THEME)); }

    // ================= 사람이 청한 일 =================
    /** 벗기기 전에 물어야 할 것: 입힌 뒤에 바뀐 폰 화면의 값과 데스크탑의 파일. 비어 있으면 묻지 않는다 */
    List<String> changed() throws IOException, InterruptedException {
        WornTheme w = worn();
        if (w == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String k : w.set().keySet()) if (changed(w, k)) {
            String label = Texts.get(switch (k) {
                case PocketopSettings.PHONE_COLOR, PocketopSettings.PHONE_COLORS -> R.string.theme_part_colors;
                case PocketopSettings.PHONE_FONT -> R.string.theme_part_font;
                default -> R.string.theme_part_widgets;
            });
            if (!out.contains(label)) out.add(label);
        }
        if (w.desktop() && desktop.ready()) out.addAll(desktop.changed());
        return out;
    }

    /**
     * 입힌다. 다른 테마를 입고 있으면 그것을 벗고 입는다. 실패하면 하기 전 그대로다
     *
     * @param keep 벗는 테마를 입힌 뒤에 사람이 바꾼 것은 그대로 둔다
     */
    List<String> wear(String key, boolean keep) throws IOException, InterruptedException {
        List<String> lines = new ArrayList<>(settle());
        Theme t = find(key);
        if (t == null) throw new ShownFailure(Texts.get(R.string.theme_gone));
        WornTheme old = worn();
        Map<String, String> base = old == null ? new TreeMap<>() : undo(old, keep);
        Map<String, String> set = values(t, base);   // 읽지 못하는 그림이면 여기서 그만둔다: 아직 바꾼 것이 없다
        boolean both = t.desktop() && desktop.ready();
        if (both || old != null && old.desktop() && desktop.ready()) {
            save(old == null ? new WornTheme(key, WornTheme.State.PUTTING, false, both, Map.of(), Map.of()) : old.with(WornTheme.State.AGAIN, false));
            try {
                if (old != null) lines.addAll(desktop.off(keep));
                if (both) lines.addAll(desktop.on(t, false));
            } catch (IOException | InterruptedException e) {
                try { settle(); } catch (IOException | InterruptedException again) { e.addSuppressed(again); }
                throw e;
            }
        }
        Map<String, String> was = new TreeMap<>(), put = new TreeMap<>(base);
        for (String k : set.keySet()) was.put(k, base.containsKey(k) ? base.get(k) : phone.get(k));
        put.putAll(set);
        finish(new WornTheme(key, WornTheme.State.ON, false, both, was, set), put, t.wallpaper(), true);
        Log.i(TAG, key + " 를 입힘" + (both ? "" : " (폰 화면만)"));
        return lines;
    }

    /** 벗긴다. 폰 화면은 늘 되돌리고, 데스크탑을 되돌리지 못하면 그것을 알리고 다음에 다시 해 본다 */
    List<String> takeOff(boolean keep) throws IOException, InterruptedException {
        List<String> lines = new ArrayList<>(settle());
        WornTheme w = worn();
        if (w == null) return lines;
        boolean both = w.desktop() && desktop.ready();
        finish(both ? new WornTheme(w.theme(), WornTheme.State.TAKING, keep, true, Map.of(), Map.of()) : null, undo(w, keep), null, false);
        Log.i(TAG, w.theme() + " 를 벗김" + (both ? "" : " (폰 화면만)"));
        if (both) try {
            lines.addAll(desktop.off(keep));
            save(null);
        } catch (IOException e) {
            Log.w(TAG, "데스크탑의 테마를 벗기지 못함", e);
            lines.add(Texts.get(R.string.theme_desktop_left, FailureText.text(e)));
        }
        return lines;
    }

    // ================= 확장을 올리거나 지울 때 =================
    /** 벗겨 둔 테마를 어떻게 했는지. 놓을 때 부른다 */
    interface Held { List<String> release() throws IOException, InterruptedException; }

    /**
     * 그 확장들의 테마를 입고 있으면 데스크탑의 것을 벗겨 둔다. 폰 화면은 그대로다: 올리는 동안 화면이 깜박이지 않는다.
     * 돌려준 것을 부르면 그때 깔려 있는 판으로 다시 입힌다. 확장이 없어졌으면 폰 화면도 벗긴다
     *
     * @param keep 확장이 없어졌을 때, 입힌 뒤에 사람이 바꾼 것은 그대로 둔다
     */
    Held hold(Collection<String> ids, boolean keep) throws IOException, InterruptedException {
        if (!wears(ids)) return () -> List.of();
        WornTheme w = worn();
        save(w.with(WornTheme.State.AGAIN, keep));
        List<String> lines = new ArrayList<>(w.desktop() && desktop.ready() ? desktop.off(keep) : List.of());
        return () -> {
            lines.addAll(settle());
            return lines;
        };
    }

    /**
     * 깔린 확장 from 들을 to 가 이어받았다 (#216): 그 가운데 하나의 테마를 입고 있으면 to 의 같은 id 의 테마를 입은 것으로 한다.
     * {@link #hold} 로 벗겨 둔 동안에 부른다: 놓아 주면({@link #settle}) to 의 테마로 다시 입히고, to 에 그 테마가 없으면 벗긴다
     */
    void handOver(Collection<String> from, String to) throws IOException {
        WornTheme w = worn();
        if (w == null || !from.contains(w.ext())) return;
        save(new WornTheme(to + w.theme().substring(w.theme().indexOf('/')), w.state(), w.keep(), w.desktop(), w.was(), w.set()));
    }

    /** 그 확장들 가운데 하나의 테마를 입고 있다 */
    boolean wears(Collection<String> ids) {
        WornTheme w = worn();
        return w != null && ids.contains(w.ext());
    }

    /** 끝내지 못한 테마 일이 있다 */
    boolean unfinished() {
        WornTheme w = worn();
        return w != null && w.state() != WornTheme.State.ON;
    }

    /** 하다 만 일을 끝낸다 ({@link WornTheme.State}). 하다 만 것이 없으면 아무 일도 하지 않는다 */
    List<String> settle() throws IOException, InterruptedException {
        WornTheme w = worn();
        if (w == null || w.state() == WornTheme.State.ON) return List.of();
        List<String> lines = new ArrayList<>(w.desktop() && desktop.ready() ? desktop.off(w.keep()) : List.of());
        Theme t = w.state() == WornTheme.State.AGAIN ? find(w.theme()) : null;
        if (t == null) {
            finish(null, undo(w, w.keep()), null, false);
            return lines;
        }
        boolean both = t.desktop() && desktop.ready();
        Map<String, String> base = new TreeMap<>(w.was()), put = new TreeMap<>(), was = new TreeMap<>(), set;
        try {
            set = values(t, base);
            if (both) lines.addAll(desktop.on(t, true));
        } catch (IOException e) {
            Log.w(TAG, "테마를 다시 입히지 못해 벗김", e);
            finish(null, undo(w, true), null, false);
            lines.add(Texts.get(R.string.theme_not_again, t.label(), FailureText.text(e)));
            return lines;
        }
        // 사람이 테마 위에 바꿔 둔 값은 그대로 둔다: 업데이트가 남의 설정을 바꾸지 않는다
        for (String k : w.set().keySet()) if (!set.containsKey(k) && !changed(w, k)) put.put(k, w.was().get(k));
        for (String k : set.keySet()) {
            was.put(k, base.containsKey(k) ? base.get(k) : phone.get(k));
            if (!w.set().containsKey(k) || !changed(w, k)) put.put(k, set.get(k));
        }
        finish(new WornTheme(t.key(), WornTheme.State.ON, false, both, was, set), put, t.wallpaper(), false);
        return lines;
    }

    // ================= 폰 화면의 값 =================
    private Theme find(String key) throws IOException {
        for (Theme t : installed.themes()) if (t.key().equals(key)) return t;
        return null;
    }

    /** 테마가 넣을 값. base 는 입히기 전의 값 가운데 지금 저장된 것과 다른 것 */
    private Map<String, String> values(Theme t, Map<String, String> base) throws IOException {
        Map<String, String> out = new TreeMap<>();
        Map<String, Integer> colors = new LinkedHashMap<>(t.colors());
        Integer back = colors.remove("background");
        if (back != null) out.put(PocketopSettings.PHONE_COLOR, Palette.hex(back));
        if (!colors.isEmpty()) out.put(PocketopSettings.PHONE_COLORS, PocketopColors.write(colors));
        if (t.font() != null) out.put(PocketopSettings.PHONE_FONT, t.font());
        if (t.wallpaper() != null) phone.wallpaper(t.wallpaper());   // 넣는 것은 finish 다. 읽지 못하는 그림인지만 먼저 본다
        if (!t.widgets().isEmpty())
            out.put(PocketopSettings.WIDGETS, WidgetLayout.of(base.containsKey(PocketopSettings.WIDGETS) ? base.get(PocketopSettings.WIDGETS) : phone.get(PocketopSettings.WIDGETS)).only(t.widgets(), installed.widgets()).save());
        if (!t.colors().isEmpty()) {
            String name = base.containsKey(PocketopSettings.PHONE_COLOR) ? base.get(PocketopSettings.PHONE_COLOR) : phone.get(PocketopSettings.PHONE_COLOR);
            List<String> fixed = PocketopColors.fixed(colors, back != null ? back : Palette.pocketop(name == null ? "" : name));
            if (!fixed.isEmpty()) Log.w(TAG, t.key() + " 의 색 " + fixed + " 은 읽히지 않아 앱이 바꿔 쓴다 (규격 3.7)");
        }
        return out;
    }

    private boolean changed(WornTheme w, String k) { return w.changed(k, phone.get(k)); }

    /** 벗길 때 적을 값 */
    private Map<String, String> undo(WornTheme w, boolean keep) {
        Map<String, String> out = new TreeMap<>();
        w.was().forEach((k, v) -> { if (!keep || !changed(w, k)) out.put(k, v); });
        return out;
    }

    // ================= 적기 =================
    private void save(WornTheme w) throws IOException { phone.put(with(new TreeMap<>(), w)); }

    /**
     * 폰 화면의 값과 기록을 한 번에 적는다
     *
     * @param wallpaper 테마의 배경. 없거나 벗겼으면 null
     * @param chosen    사람이 지금 골랐다 ({@link WallpaperTurns#set})
     */
    private void finish(WornTheme w, Map<String, String> values, File wallpaper, boolean chosen) throws IOException {
        wallpapers.set(WallpaperTurns.THEME, "", wallpaper, chosen, with(new TreeMap<>(values), w));
    }

    private static Map<String, String> with(Map<String, String> values, WornTheme w) {
        values.put(PocketopSettings.THEME, w == null ? null : w.write());
        return values;
    }
}
