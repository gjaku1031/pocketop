package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.guest.GuestFiles;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.UnaryOperator;

/**
 * 깔린 확장이 설정 화면에 더한 항목과 그 값 (규격 3.8, ADR-0050). 화면도 게스트의 {@code pocketop-ext get·set} 도 여기를 지난다.
 * 앱의 배경 사진({@link ExtensionSetting#app})도 같은 길로 간다: 확장의 것과 한 차례로 쌓여야 한다 (ADR-0060). 다른 것은 값과 그림의 원본이 폰에 있다는 것뿐이다.
 * <p>
 * 바꾼 항목은 그 {@code apply} 가 끝날 때까지 폰의 목록({@link Port#pending})에 남고, 확장을 쓸 수 있게 될 때마다({@link #settled}) 남은 것을
 * 그때의 값으로 돌린다. 우분투가 꺼져 있을 때, 확장을 올리는 중에, 또는 도는 사이에 앱이 죽었을 때의 일이 모두 이 규칙 하나다.
 * <p>
 * 아무 스레드에서 부른다. 값을 쓰는 일은 부른 스레드에서 한다: 작은 파일 하나지만, 그림은 몇 초가 걸릴 수 있다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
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
        /** 그림을 마련해 둘 앱의 폴더. 게스트의 폴더와 같은 파일 시스템이다 */
        File scratch();
        /**
         * 모니터 바탕화면에 그림을 걸거나 거둔다 (엔진의 {@code wallpaper}). 다른 엔진 일이 돌면 조금 기다린다
         *
         * @param image  게스트 경로. 빈 글이면 거둔다
         * @param latest 사람이 지금 골랐다: 맨 위에 건다
         * @param ended  엔진의 끝 코드. 끝을 보지 못했으면 -1
         */
        void hang(String ext, String image, boolean latest, IntConsumer ended);
        /** 폰의 그림을 우분투의 프로그램이 읽을 수 있는 jpg 로 적는다 */
        void jpeg(String uri, File to) throws IOException;
    }

    /** {@link Port#pending} 에서 바탕화면의 배경을 가리키는 이름. 항목의 id 에는 + 가 없다 */
    private static final String DESKTOP = "+wallpaper";

    /** 새 값을 정한다 */
    private interface Next { Object of(Object now) throws IOException; }
    private interface Painter { void paint(File to) throws IOException; }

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
    /** 게스트의 홈과, 우분투 없이 깔린 확장의 것 */
    private final SettingStore guest, phone;
    /** 앱의 배경 사진의 원본. 우분투를 깔거나 지우거나 바꿔도 남는다. 게스트에는 모니터에 걸 사본만 간다 ({@link #copied}) */
    private final SettingStore own;
    /** 폰 화면의 배경. 값을 읽고 차례에 적는 동안 이 잠금을 잡는다. this 를 쥔 채 잡지 않는다: 그림을 줄이는 동안에도 화면은 값을 읽는다 */
    private final WallpaperTurns wallpapers;
    private final Port port;
    private final Consumer<ExtensionSetting> failed;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    /** 도는 apply → 그사이 사람이 값을 또 바꿨나. 아래 둘은 this 잠금 */
    private final Map<String, Boolean> running = new HashMap<>();
    private final Map<String, Map<String, Object>> values = new HashMap<>();
    /** 마지막으로 보았을 때 모니터 바탕화면이 있는 우분투였다 ({@link #settled}) */
    private volatile boolean desktop;

    /** @param failed 값은 저장됐지만 apply 가 30초 안에 0 으로 끝나지 않았다 (아무 스레드에서) */
    ExtensionSettings(Declared declared, SettingStore guest, SettingStore phone, SettingStore own, WallpaperTurns wallpapers, Port port, Consumer<ExtensionSetting> failed) {
        this.declared = declared;
        this.guest = guest;
        this.phone = phone;
        this.own = own;
        this.wallpapers = wallpapers;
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

    /** 앱의 배경 사진. 데스크탑이 없으면 모니터만의 것은 빠진다. 값은 그대로 있다 */
    public synchronized List<Shown> app() {
        Map<String, Object> v = values.getOrDefault(ExtensionSetting.APP, Map.of());
        List<Shown> out = new ArrayList<>();
        for (ExtensionSetting s : items(ExtensionSetting.APP)) if (s.pocketop() || desktop) out.add(new Shown(s, v.getOrDefault(s.id(), s.def()), false));
        return List.copyOf(out);
    }

    /** 화면에 보일 모두: 앱의 것과 확장의 것 */
    public synchronized List<Shown> all() {
        List<Shown> out = new ArrayList<>(app());
        out.addAll(now());
        return List.copyOf(out);
    }

    /**
     * 사람이 값을 바꿨다: 저장하고, apply 가 있으면 돌린다. 받을 수 없는 값이거나 지웠거나 지우는 중인 확장이면 아무 일도 없다
     *
     * @param to 지금 값 → 새 값. 화면에 보이던 값에서 셈하면 ＋ 를 잇달아 누를 때 한 칸을 잃는다
     */
    public void change(String ext, String id, UnaryOperator<Object> to) throws IOException {
        if (write(ext, id, to::apply, true)) changed(ext, id);
    }

    /** 사람이 바꾼 값이 저장됐다 */
    private void changed(String ext, String id) {
        tell();
        apply(ext, id);
        wallpapers(ext, id, true);
    }

    /** 그 항목이 배경이면 폰 화면과 모니터에 건다 */
    private void wallpapers(String ext, String id, boolean chosen) {
        ExtensionSetting s = find(ext, id);
        if (s == null) return;   // 그새 지워졌으면 settled 가 뺀다
        if (s.desktop()) hang(ext);
        if (s.pocketop()) synchronized (wallpapers) { wallpaper(ext, chosen); }
    }

    /**
     * 사람이 확장의 후보를 골랐다. 설치 폴더는 판마다 달라지므로 설정 폴더에 옮긴 것이 값이 된다
     *
     * @param image 묶음 기준 경로 ({@link ExtensionSetting#choices})
     * @return 바꾸지 못했으면 false: 그새 지웠거나, 앱이 막 떠서 아직 깔린 것을 읽지 않았다
     */
    public boolean choose(String ext, String id, String image) throws IOException {
        if (!candidate(ext, id, image, true)) return false;
        changed(ext, id);
        return true;
    }

    private boolean candidate(String ext, String id, String image, boolean person) throws IOException {
        Declared.Item i = item(ext);
        ExtensionSetting s = find(ext, id);
        if (i == null || s == null || s.choices().stream().noneMatch(c -> c.value().equals(image))) return false;
        File from = GuestFiles.unlinked(i.entry().folder(declared.guestRoot()), image);
        return picture(s, ExtensionSetting.pictureName(image), to -> Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING), person);
    }

    /**
     * 사람이 폰의 그림을 골랐다. 고를 때마다 이름이 달라, 경로만 보는 프로그램도 바뀐 것을 안다
     *
     * @param uri 안드로이드가 준 주소
     * @return {@link #choose} 와 같다
     */
    public boolean photo(String ext, String id, String uri) throws IOException {
        ExtensionSetting s = find(ext, id);
        if (s == null || !picture(s, ExtensionSetting.PHOTO + UUID.randomUUID() + ".jpg", to -> port.jpeg(uri, to), true)) return false;
        changed(ext, id);
        return true;
    }

    /** 그림을 읽고 줄이는 오랜 일은 잠금 밖에서 한다: 화면이 그동안에도 값을 읽는다 ({@link #now}) */
    private boolean picture(ExtensionSetting s, String name, Painter painter, boolean person) throws IOException {
        if (s.type() != ExtensionSetting.Type.IMAGE) return false;
        Path ready = Files.createTempFile(port.scratch().toPath(), "picture", null);
        try {
            painter.paint(ready.toFile());
            if (s.pocketop()) wallpapers.look(ready.toFile());
            // 폰에 둔 것도 값은 우분투로 옮긴 뒤의 경로다 (adopt)
            String home = "/" + declared.guestRoot().toPath().relativize(guest.home.toPath()) + "/";
            return write(s.ext(), s.id(), now -> {
                if (!person && !s.candidate(now)) return null;   // 그사이 사람이 폰의 그림이나 '없음' 을 골랐다
                return home + store(s.ext()).keep(s, ready, name, List.of((String) now, Records.wallpaper(guest.home, s.ext())));
            }, person);
        } finally {
            Files.deleteIfExists(ready);
        }
    }

    // ================= 확장 (pocketop-ext, 규격 4.3) =================
    /** 확장에 줄 꼴의 값. 그런 항목이 없거나 값이 없는 종류면 null */
    synchronized String get(String ext, String id) {
        ExtensionSetting s = find(ext, id);
        return s == null || !s.valued() ? null : ExtensionSetting.text(store(ext).read(ext, items(ext)).get(id));
    }

    /**
     * 확장이 제 값을 바꾼다. apply 는 돌지 않는다. 받을 수 없으면 false. 그림은 사람이 제 후보 가운데 하나를 골라 둔 동안에만, 다른 후보(묶음 기준 경로)로:
     * 사람이 고른 폰의 그림이나 '없음' 을 확장이 바꾸지 못한다. 배경에 묶인 항목이면 그 그림이 보이던 자리에서만 바뀐다
     */
    boolean set(String ext, String id, String text) throws IOException {
        ExtensionSetting s = find(ext, id);
        if (s == null || !(s.type() == ExtensionSetting.Type.IMAGE ? candidate(ext, id, text, false) : write(ext, id, now -> s.parse(text), false))) return false;
        tell();
        wallpapers(ext, id, false);
        return true;
    }

    private synchronized boolean write(String ext, String id, Next to, boolean person) throws IOException {
        ExtensionSetting s = find(ext, id);
        if (s == null || !s.valued() || gone(ext)) return false;   // 지운 설정 폴더를 다시 만들지 않는다
        SettingStore store = store(ext);
        Object value = to.of(store.read(ext, items(ext)).get(id));
        if (!s.valid(value)) return false;
        store.write(ext, items(ext), id, value);
        values.put(ext, store.read(ext, items(ext)));
        if (person && s.command()) {
            String key = ext + "/" + id;
            pend(key, true);
            running.computeIfPresent(key, (k, again) -> true);
        }
        if (s.desktop()) {
            String key = ext + "/" + DESKTOP;
            if (person) pend(key, true);
            running.computeIfPresent(key, (k, again) -> true);
        }
        return true;
    }

    /**
     * 폰에만 있는 확장의 것은 앱이 쓰는 것뿐이다: 앱에 든 기능을 여는 줄과 폰 화면의 배경. 나머지는 값을 읽을 프로그램이 게스트에서 돈다
     */
    private static List<ExtensionSetting> items(Declared.Item i) {
        List<ExtensionSetting> all = ExtensionSetting.of(i.manifest(), i.name());
        return i.entry().onPhone() ? all.stream().filter(s -> s.type() == ExtensionSetting.Type.BUILTIN || s.pocketop()).collect(java.util.stream.Collectors.toList()) : all;
    }

    private List<ExtensionSetting> items(String ext) {
        if (ext.equals(ExtensionSetting.APP)) return ExtensionSetting.app(desktop);
        Declared.Item i = item(ext);
        return i == null ? List.of() : items(i);
    }

    /** 우분투가 없는 폰에서 게스트의 홈에 값을 쓰면 우분투의 홈이 먼저 생겨, 나중에 깔 때 옛 홈으로 안다 ({@code GuestInstall.moveHome}) */
    private SettingStore store(Declared.Item i) { return i != null && i.entry().onPhone() ? phone : guest; }
    private SettingStore store(String ext) { return ext.equals(ExtensionSetting.APP) ? own : store(item(ext)); }

    private boolean gone(String ext) { return !ext.equals(ExtensionSetting.APP) && declared.gone(ext); }

    private Declared.Item item(String ext) { return declared.now().stream().filter(i -> i.id().equals(ext)).findFirst().orElse(null); }

    private ExtensionSetting find(String ext, String id) { return items(ext).stream().filter(s -> s.id().equals(id)).findFirst().orElse(null); }

    // ================= apply =================
    /**
     * 깔린 것이 달라졌을 수 있고, 확장을 쓸 수 있다 ({@link Services} 가 프로그램을 띄우기 바로 앞에서 부른다): 확장이 읽을 파일에 모든 항목의
     * 값이 있게 하고, 미룬 apply 를 돌리고, 폰 화면의 배경을 값에 맞춘다
     */
    public void settled() {
        List<String> due = new ArrayList<>();
        synchronized (this) {
            desktop = declared.desktop();
            Set<String> known = new TreeSet<>(Set.of(ExtensionSetting.APP + "/" + DESKTOP));
            values.clear();
            try {
                own.fill(ExtensionSetting.APP, items(ExtensionSetting.APP));   // 고르지 않은 것도 적어 둔다: 그때의 백업을 복원하면 그때처럼 된다
            } catch (IOException e) {
                Log.w(Extensions.TAG, "배경 사진의 설정을 적지 못함", e);
            }
            values.put(ExtensionSetting.APP, own.read(ExtensionSetting.APP, items(ExtensionSetting.APP)));
            for (Declared.Item i : declared.now()) {
                List<ExtensionSetting> items = items(i);
                for (ExtensionSetting s : items) {
                    if (s.valued() && s.command()) known.add(i.id() + "/" + s.id());
                    if (s.desktop()) known.add(i.id() + "/" + DESKTOP);
                }
                try {
                    if (!i.entry().onPhone()) adopt(i.id(), items);
                    store(i).fill(i.id(), items);
                } catch (IOException e) {
                    Log.w(Extensions.TAG, i.id() + " 의 설정값을 적지 못함", e);
                }
                values.put(i.id(), store(i).read(i.id(), items));
            }
            for (String key : port.pending()) {
                if (known.contains(key)) { if (!key.endsWith("/" + DESKTOP)) due.add(key); }
                else pend(key, false);   // 지운 확장이나 없어진 항목
            }
        }
        tell();
        for (String key : due) apply(key.substring(0, key.indexOf('/')), key.substring(key.indexOf('/') + 1));
        for (Declared.Item i : declared.now()) if (!i.entry().onPhone()) hang(i.id());
        hang(ExtensionSetting.APP);
        synchronized (wallpapers) {
            Set<String> all = new TreeSet<>(wallpapers.sources().keySet());
            for (Declared.Item i : declared.now()) all.add(i.id());
            all.add(ExtensionSetting.APP);
            all.remove(WallpaperTurns.THEME);
            for (String ext : all) wallpaper(ext, false);
        }
        for (String ext : phone.all()) if (declared.gone(ext)) phone.remove(ext);
    }

    /** 우분투로 옮겨진 확장: 폰에 두었던 그림을 가져온다. 다른 값은 폰에 없다 */
    private void adopt(String ext, List<ExtensionSetting> items) throws IOException {
        if (!phone.folder(ext).exists()) return;
        for (ExtensionSetting s : items) if (s.pocketop()) {
            String value = (String) phone.read(ext, items).get(s.id());
            File image = phone.picture(s, value);
            if (!image.isFile()) continue;
            guest.keep(s, image.toPath(), image.getName(), List.of((String) guest.read(ext, items).get(s.id())));
            guest.write(ext, items, s.id(), value);
        }
        phone.remove(ext);
    }

    // ================= 폰 화면의 배경 =================
    /**
     * 그 확장의 배경을 지금 값에 맞춘다 (규격 3.8 의 pocketop). wallpapers 의 잠금을 쥐고 부른다
     *
     * @param chosen 사람이 지금 골랐다
     */
    private void wallpaper(String ext, boolean chosen) {
        String value = "";
        File image = null;
        synchronized (this) {
            List<ExtensionSetting> items = items(ext);
            // 목록에 없어도 기록이 있으면 곧 돌아온다 (우분투를 다시 까는 중)
            if (items.isEmpty() && item(ext) == null && !gone(ext)) return;
            for (ExtensionSetting s : items) if (s.pocketop()) {
                value = (String) store(ext).read(ext, items).get(s.id());
                if (!value.isEmpty()) image = store(ext).picture(s, value);
            }
        }
        if (!chosen && value.equals(wallpapers.sources().getOrDefault(ext, ""))) return;
        try {
            wallpapers.set(ext, value, image, chosen, Map.of());
        } catch (IOException e) {
            Log.w(Extensions.TAG, ext + " 의 그림을 폰 화면의 배경으로 하지 못함", e);   // 다음에 다시 해 본다
        }
    }

    // ================= 모니터 바탕화면의 배경 =================
    /**
     * 그 확장의 배경을 지금 값에 맞춘다 (규격 3.8 의 desktop). 무엇이 걸려 있는지는 엔진의 장부가 안다: 우분투를 다시 깔았거나, 거는 사이에 앱이 죽었거나,
     * 새 판이 항목을 더하거나 뺐어도 이것 하나로 맞는다. 사람이 고른 것은 거기에 더해 맨 위로 올린다 ({@link Port#pending})
     */
    private void hang(String ext) {
        String key = ext + "/" + DESKTOP, value = "";
        boolean latest;
        ExtensionSetting from = null;
        synchronized (this) {
            if (running.containsKey(key) || !port.ready(ext) || !declared.desktop()) return;
            Map<String, Object> all = store(ext).read(ext, items(ext));
            for (ExtensionSetting s : items(ext)) if (s.desktop() && !all.get(s.id()).equals("")) value = (String) all.get((from = s).id());   // 뒤의 항목이 앞의 것보다 먼저다
            latest = port.pending().contains(key) && !value.isEmpty();
            if (!latest && value.equals(Records.wallpaper(guest.home, ext))) {
                pend(key, false);
                return;
            }
            running.put(key, false);
        }
        if (ext.equals(ExtensionSetting.APP) && from != null && !copied(from, value)) {
            hung(ext, 1);
            return;
        }
        port.hang(ext, value, latest, code -> hung(ext, code));
    }

    /** 앱의 배경 사진을 우분투가 읽을 자리에 둔다. 폰에 둔 것이 원본이다 */
    private boolean copied(ExtensionSetting s, String value) {
        if (guest.picture(s, value).isFile()) return true;
        Path ready = null;
        try {
            ready = Files.createTempFile(port.scratch().toPath(), "picture", null);
            Files.copy(own.picture(s, value).toPath(), ready, StandardCopyOption.REPLACE_EXISTING);
            guest.keep(s, ready, ExtensionSetting.name(value), List.of(Records.wallpaper(guest.home, s.ext())));
            return true;
        } catch (IOException e) {
            Log.w(Extensions.TAG, "배경 사진을 우분투로 옮기지 못함", e);
            return false;
        } finally {
            if (ready != null) try { Files.deleteIfExists(ready); } catch (IOException e) { Log.w(Extensions.TAG, "임시 그림을 지우지 못함", e); }
        }
    }

    private void hung(String ext, int code) {
        String key = ext + "/" + DESKTOP;
        boolean again, failed;
        synchronized (this) {
            again = running.remove(key);
            failed = code == 1 || code == 2;   // 엔진이 하지 못했다고 답했다. 다른 일이 돌고 있었거나 꺼졌으면 사람이 고른 것임을 잊지 않고 다음에 다시 한다
            if (!again && (code == 0 || failed)) pend(key, false);
        }
        if (again) hang(ext);
        else if (failed) items(ext).stream().filter(ExtensionSetting::desktop).findFirst().ifPresent(this.failed);
    }

    private void apply(String ext, String id) {
        String key = ext + "/" + id, value;
        synchronized (this) {
            ExtensionSetting s = find(ext, id);
            if (s == null || running.containsKey(key) || !port.pending().contains(key) || !port.ready(ext)) return;
            running.put(key, false);
            value = ExtensionSetting.text(store(ext).read(ext, items(ext)).get(id));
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
