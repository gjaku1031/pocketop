package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 확장의 위젯 묶음 (규격 3.6 의 {@code widgetLayout}, ADR-0062). 깔면 적은 위젯을 켜서 그 자리의 맨 앞에 세우고, 지우면 깔기 전으로 되돌린다. 그 사이에 사람이 바꾼 것은 지킨다
 * ({@link WidgetLayout#undo}). 확장을 올릴 때는 배치를 바꾸지 않는다.
 * <p>
 * 배치와 {@link PocketopSettings#WIDGET_PRESETS 기록}은 한 번에 적힌다. {@link Extensions} 의 일 하나 안에서만 부른다. 안드로이드 화면을 쓰지 않는다 (단위 시험)
 */
final class WidgetPresets {
    /**
     * 켜 둔 묶음 하나
     *
     * @param ids   묶음이 적은 위젯
     * @param slots 자리마다 {바꾸기 전, 바꾼 뒤}
     */
    private record Preset(String ext, List<String> ids, List<WidgetLayout[]> slots) {
        WidgetLayout undo(WidgetLayout now, Collection<String> hold) {
            for (WidgetLayout[] s : slots) now = now.undo(s[0], s[1], hold);
            return now;
        }
    }

    private final Themes.Phone phone;

    WidgetPresets(Themes.Phone phone) { this.phone = phone; }

    /** 지웠는데 배치를 아직 되돌리지 않은 묶음이 있다 */
    boolean unfinished(Set<String> installed) { return read(phone.get(PocketopSettings.WIDGET_PRESETS)).stream().anyMatch(p -> !installed.contains(p.ext)); }

    /**
     * 확장을 깔거나 지운 뒤의 배치로 맞춘다
     *
     * @param had       일을 하기 전에 깔려 있던 것
     * @param installed 지금 깔려 있는 것. 우분투와 함께 없어져 다시 깔 것도 든다: 배치를 되돌리지 않는다
     * @param declared  지금 깔린 것이 선언한 것
     * @param all       놓을 수 있는 위젯 모두
     * @return 사람에게 알릴 줄
     */
    List<String> follow(Set<String> had, Set<String> installed, List<Declared.Item> declared, Collection<Widget> all) throws IOException {
        List<Preset> on = read(phone.get(PocketopSettings.WIDGET_PRESETS));
        List<String> lines = new ArrayList<>();
        // 위젯 배치를 정한 테마를 입고 있으면 그 밑의 배치를 바꾼다: 보이는 것은 테마의 것이고, 벗기면 이 묶음의 것이 보인다
        WornTheme worn = WornTheme.read(phone.get(PocketopSettings.THEME));
        boolean under = worn != null && worn.set().containsKey(PocketopSettings.WIDGETS) && !worn.changed(PocketopSettings.WIDGETS, phone.get(PocketopSettings.WIDGETS));
        String saved = under ? worn.was().get(PocketopSettings.WIDGETS) : phone.get(PocketopSettings.WIDGETS);
        WidgetLayout layout = WidgetLayout.of(saved);
        boolean changed = false;
        for (int i = on.size() - 1; i >= 0; i--) if (!installed.contains(on.get(i).ext)) {
            Preset gone = on.remove(i);
            layout = gone.undo(layout, on.stream().flatMap(p -> p.ids.stream()).collect(Collectors.toList()));
            // 그 뒤에 깐 묶음이 적어 둔 '전' 에는 이 묶음의 것이 들어 있다
            for (int j = i; j < on.size(); j++) {
                Preset p = on.get(j);
                on.set(j, new Preset(p.ext, p.ids, p.slots.stream().map(s -> new WidgetLayout[]{gone.undo(s[0], List.of()), gone.undo(s[1], p.ids)}).collect(Collectors.toList())));
            }
            changed = true;
            lines.add(Texts.get(R.string.ext_layout_undone));
        }
        for (Declared.Item item : declared) {
            Map<Widget.Slot, List<String>> places = DeclaredWidgets.layout(item.manifest());
            if (places.isEmpty() || had.contains(item.id()) || on.stream().anyMatch(p -> p.ext.equals(item.id()))) continue;
            List<WidgetLayout[]> slots = new ArrayList<>();
            List<String> ids = new ArrayList<>();
            for (Map.Entry<Widget.Slot, List<String>> e : places.entrySet()) {
                WidgetLayout before = layout.part(e.getKey(), all);
                layout = layout.front(e.getKey(), e.getValue(), all);
                slots.add(new WidgetLayout[]{before, layout.part(e.getKey(), all)});
                ids.addAll(e.getValue());
            }
            on.add(new Preset(item.id(), ids, slots));
            changed = true;
            lines.add(Texts.get(under ? R.string.ext_layout_under_theme : R.string.ext_layout_done));
            if (places.containsKey(Widget.Slot.PHONE_SIDE) && "off".equals(phone.get(PocketopSettings.SIDE_COLUMN))) lines.add(Texts.get(R.string.ext_layout_side_off));
        }
        if (!changed) return lines;
        Map<String, String> put = new TreeMap<>();
        if (under) {
            Map<String, String> was = new TreeMap<>(worn.was());
            was.put(PocketopSettings.WIDGETS, layout.save());
            put.put(PocketopSettings.THEME, new WornTheme(worn.theme(), worn.state(), worn.keep(), worn.desktop(), was, worn.set()).write());
        } else put.put(PocketopSettings.WIDGETS, layout.save());
        put.put(PocketopSettings.WIDGET_PRESETS, on.isEmpty() ? null : write(on));
        phone.put(put);
        return lines;
    }

    /**
     * 깔린 확장 from 들을 to 가 이어받았다 (#216): 그것들이 켠 묶음을 to 의 것으로 한다. 배치는 그대로이고, to 를 지울 때 그 묶음을 되돌린다.
     * 그러면 {@link #follow} 는 to 의 묶음을 또 앞세우지 않는다
     */
    void handOver(Collection<String> from, String to) throws IOException {
        List<Preset> on = read(phone.get(PocketopSettings.WIDGET_PRESETS));
        if (on.stream().noneMatch(p -> from.contains(p.ext))) return;
        List<Preset> now = on.stream().map(p -> from.contains(p.ext) ? new Preset(to, p.ids, p.slots) : p).collect(Collectors.toList());
        phone.put(Map.of(PocketopSettings.WIDGET_PRESETS, write(now)));
    }

    /** 설정 저장소의 값을 묶음이 없던 때의 것으로. 다른 기기로 옮길 때: 거기에는 되돌릴 확장이 없다 */
    static void forget(Map<String, Object> stored) {
        Object saved = stored.remove(PocketopSettings.WIDGET_PRESETS);
        List<Preset> on = read(saved instanceof String s ? s : null);
        if (on.isEmpty() || !(stored.get(PocketopSettings.WIDGETS) instanceof String now)) return;
        WidgetLayout layout = WidgetLayout.of(now);
        for (int i = on.size() - 1; i >= 0; i--) layout = on.get(i).undo(layout, List.of());
        stored.put(PocketopSettings.WIDGETS, layout.save());
    }

    private static String write(List<Preset> on) {
        try {
            JSONArray a = new JSONArray();
            for (Preset p : on) {
                JSONArray slots = new JSONArray();
                for (WidgetLayout[] s : p.slots) slots.put(new JSONArray(List.of(s[0].save(), s[1].save())));
                a.put(new JSONObject().put("ext", p.ext).put("ids", new JSONArray(p.ids)).put("slots", slots));
            }
            return a.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);   // 글뿐이다
        }
    }

    /** 먼저 깐 것부터. 읽을 수 없는 글이면 빈 목록: 배치는 지금 그대로 남는다 */
    private static List<Preset> read(String saved) {
        List<Preset> out = new ArrayList<>();
        if (saved == null) return out;
        try {
            JSONArray a = new JSONArray(saved);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                JSONArray ids = o.getJSONArray("ids"), slots = o.getJSONArray("slots");
                List<String> names = new ArrayList<>();
                for (int k = 0; k < ids.length(); k++) names.add(ids.getString(k));
                List<WidgetLayout[]> pairs = new ArrayList<>();
                for (int k = 0; k < slots.length(); k++) pairs.add(new WidgetLayout[]{part(slots.getJSONArray(k).getString(0)), part(slots.getJSONArray(k).getString(1))});
                out.add(new Preset(o.getString("ext"), names, pairs));
            }
        } catch (JSONException e) {
            Log.w(Extensions.TAG, "위젯 묶음의 기록을 읽지 못함", e);
            out.clear();
        }
        return out;
    }

    private static WidgetLayout part(String saved) throws JSONException {
        if (!WidgetLayout.valid(saved)) throw new JSONException("배치 " + saved);
        return WidgetLayout.of(saved);
    }
}
