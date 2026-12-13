package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.UnaryOperator;

/**
 * 깔린 확장이 설정 화면에 더한 항목과 그 값 (규격 3.8, ADR-0050). 화면도 게스트의 {@code pocketop-ext get·set} 도 여기를 지난다.
 * <p>
 * 바꾼 항목은 그 {@code apply} 가 끝날 때까지 폰의 목록({@link Port#pending})에 남고, 확장을 쓸 수 있게 될 때마다({@link #settled}) 남은 것을
 * 그때의 값으로 돌린다. 우분투가 꺼져 있을 때, 확장을 올리는 중에, 또는 도는 사이에 앱이 죽었을 때의 일이 모두 이 규칙 하나다.
 * <p>
 * 아무 스레드에서 부른다. 값을 쓰는 일은 작은 파일 하나라 부른 스레드에서 한다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class ExtensionSettings {
    /** 폰의 것 (운영은 {@link AndroidSettingsPort}) */
    interface Port {
        /** 그 확장의 명령을 지금 띄워도 되나 ({@link Services#ready}) */
        boolean ready(String ext);
        /** {@link Actions#apply} */
        void apply(ExtensionRun run, String value, IntConsumer ended);
        /** apply 를 아직 마치지 않은 항목의 이름 ({@link Shown#key}). 앱이 죽어도 남는다 */
        Set<String> pending();
        void pending(Set<String> keys);
    }

    /**
     * 화면에 보일 항목 하나.
     *
     * @param value 지금 값. 값이 없는 종류면 null
     * @param rests 깔린 뒤에 조건이 사라져 쉬는 확장의 것 (규격 3.2). 값은 바꿀 수 있고, 다시 쓸 수 있게 되면 apply 가 돈다
     */
    public record Shown(ExtensionSetting item, Object value, boolean rests) {
        /** 앱 안에서 이 항목의 이름. 확장의 id 에는 빗금이 없다 */
        public String key() { return item.ext() + "/" + item.id(); }
    }

    private final Declared declared;
    private final SettingStore store;
    private final Port port;
    private final Consumer<ExtensionSetting> failed;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    /** 도는 apply → 그사이 사람이 값을 또 바꿨나. 아래 둘은 this 잠금 */
    private final Map<String, Boolean> running = new HashMap<>();
    private final Map<String, Map<String, Object>> values = new HashMap<>();

    /** @param failed 값은 저장됐지만 apply 가 30초 안에 0 으로 끝나지 않았다 (아무 스레드에서) */
    ExtensionSettings(Declared declared, SettingStore store, Port port, Consumer<ExtensionSetting> failed) {
        this.declared = declared;
        this.store = store;
        this.port = port;
        this.failed = failed;
    }

    /** 값이나 항목이 달라지면 부른다. 바꾼 스레드에서 부르므로 화면의 일은 메인으로 넘긴다 */
    public void addObserver(Runnable r) { observers.add(r); }
    public void removeObserver(Runnable r) { observers.remove(r); }

    private void tell() { for (Runnable r : observers) r.run(); }

    // ================= 화면 =================
    /** 깔린 확장의 항목 모두. 글은 기기 언어로 옮기므로 언어가 바뀌면 다시 부른다. 파일을 읽지 않는다 */
    public synchronized List<Shown> now() {
        List<Shown> out = new ArrayList<>();
        for (Declared.Item i : declared.now()) {
            Map<String, Object> v = values.getOrDefault(i.id(), Map.of());
            for (ExtensionSetting s : items(i)) out.add(new Shown(s, v.getOrDefault(s.id(), s.def()), i.rests()));
        }
        return List.copyOf(out);
    }

    /**
     * 사람이 값을 바꿨다: 저장하고, apply 가 있으면 돌린다. 받을 수 없는 값이거나 지웠거나 지우는 중인 확장이면 아무 일도 없다
     *
     * @param to 지금 값 → 새 값. 화면에 보이던 값에서 셈하면 ＋ 를 잇달아 누를 때 한 칸을 잃는다
     */
    public void change(String ext, String id, UnaryOperator<Object> to) throws IOException {
        if (!write(ext, id, to, true)) return;
        tell();
        apply(ext, id);
    }

    // ================= 확장 (pocketop-ext, 규격 4.3) =================
    /** 확장에 줄 꼴의 값. 그런 항목이 없거나 값이 없는 종류면 null */
    synchronized String get(String ext, String id) {
        ExtensionSetting s = find(ext, id);
        return s == null || !s.valued() ? null : ExtensionSetting.text(store.read(ext, items(ext)).get(id));
    }

    /** 확장이 제 값을 바꾼다. apply 는 돌지 않는다. 받을 수 없으면 false: 그림은 앱이 옮겨 둔 것만 값이 되므로 여기서는 받지 않는다 */
    boolean set(String ext, String id, String text) throws IOException {
        ExtensionSetting s = find(ext, id);
        if (s == null || s.type() == ExtensionSetting.Type.IMAGE || !write(ext, id, now -> s.parse(text), false)) return false;
        tell();
        return true;
    }

    private synchronized boolean write(String ext, String id, UnaryOperator<Object> to, boolean person) throws IOException {
        ExtensionSetting s = find(ext, id);
        if (s == null || !s.valued() || declared.gone(ext)) return false;   // 지운 설정 폴더를 다시 만들지 않는다
        Object value = to.apply(store.read(ext, items(ext)).get(id));
        if (!s.valid(value)) return false;
        store.write(ext, items(ext), id, value);
        values.put(ext, store.read(ext, items(ext)));
        if (person && s.command()) {
            String key = ext + "/" + id;
            pend(key, true);
            running.computeIfPresent(key, (k, again) -> true);
        }
        return true;
    }

    /**
     * 폰에만 있는 확장의 것은 앱에 든 기능을 여는 줄뿐이다: 값의 원본은 게스트의 파일이고 그것을 읽을 프로그램도 거기서 돈다.
     * 우분투가 없는 폰에서 값을 쓰면 우분투의 홈이 먼저 생겨, 나중에 깔 때 옛 홈으로 안다 ({@code GuestInstall.moveHome})
     */
    private static List<ExtensionSetting> items(Declared.Item i) {
        List<ExtensionSetting> all = ExtensionSetting.of(i.manifest(), i.name());
        return i.entry().onPhone() ? all.stream().filter(s -> s.type() == ExtensionSetting.Type.BUILTIN).collect(java.util.stream.Collectors.toList()) : all;
    }

    private List<ExtensionSetting> items(String ext) {
        for (Declared.Item i : declared.now()) if (i.id().equals(ext)) return items(i);
        return List.of();
    }

    private ExtensionSetting find(String ext, String id) { return items(ext).stream().filter(s -> s.id().equals(id)).findFirst().orElse(null); }

    // ================= apply =================
    /**
     * 깔린 것이 달라졌을 수 있고, 확장을 쓸 수 있다 ({@link Services} 가 프로그램을 띄우기 바로 앞에서 부른다): 확장이 읽을 파일에 모든 항목의
     * 값이 있게 하고, 미룬 apply 를 돌린다
     */
    public void settled() {
        List<String> due = new ArrayList<>();
        synchronized (this) {
            Set<String> known = new TreeSet<>();
            values.clear();
            for (Declared.Item i : declared.now()) {
                List<ExtensionSetting> items = items(i);
                for (ExtensionSetting s : items) if (s.valued() && s.command()) known.add(i.id() + "/" + s.id());
                try {
                    store.fill(i.id(), items);
                } catch (IOException e) {
                    Log.w(Extensions.TAG, i.id() + " 의 설정값을 적지 못함", e);
                }
                values.put(i.id(), store.read(i.id(), items));
            }
            for (String key : port.pending()) {
                if (known.contains(key)) due.add(key);
                else pend(key, false);   // 지운 확장이나 없어진 항목
            }
        }
        tell();
        for (String key : due) apply(key.substring(0, key.indexOf('/')), key.substring(key.indexOf('/') + 1));
    }

    private void apply(String ext, String id) {
        String key = ext + "/" + id, value;
        synchronized (this) {
            ExtensionSetting s = find(ext, id);
            if (s == null || running.containsKey(key) || !port.pending().contains(key) || !port.ready(ext)) return;
            running.put(key, false);
            value = ExtensionSetting.text(store.read(ext, items(ext)).get(id));
        }
        port.apply(new ExtensionRun(ext, ExtensionRun.Kind.SETTING, id, ExtensionRun.How.APPLY), value, code -> ended(ext, id, code));
    }

    private void ended(String ext, String id, int code) {
        String key = ext + "/" + id;
        boolean again, done;
        ExtensionSetting s;
        synchronized (this) {
            // 도는 사이에 확장을 올리거나 우분투를 끄느라 내린 것은 실패가 아니다. 벌써 다시 쓸 수 있으면 지금 돌고, 아니면 그때 돈다
            again = running.remove(key) || code == Actions.HELD;
            done = !again && code != Actions.NEVER;
            if (done) pend(key, false);
            s = find(ext, id);
        }
        if (again) apply(ext, id);
        else if (done && code != 0 && s != null) failed.accept(s);
    }

    private void pend(String key, boolean on) {
        Set<String> keys = new TreeSet<>(port.pending());
        if (on ? keys.add(key) : keys.remove(key)) port.pending(keys);
    }
}
