package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.IntConsumer;

/** 깔린 확장의 설정 항목, 값, 미룬 apply (#40, 규격 3.8·4.3) */
class ExtensionSettingsTest {
    private static final String EXT = "example.dock";

    @TempDir File root, scratch;
    /** 그림을 줄이는 동안 일어나는 일 */
    private Runnable during = () -> { };
    private final Map<String, Records.Entry> records = new TreeMap<>();
    private final List<String> applied = new ArrayList<>(), failed = new ArrayList<>();
    private final Map<String, IntConsumer> running = new HashMap<>();
    private Set<String> pending = new TreeSet<>();
    /** 엔진에 청한 것 */
    private final List<String> hung = new ArrayList<>();
    private IntConsumer hanging;
    private Fit.Ubuntu ubuntu = Fit.Ubuntu.DESKTOP;
    private boolean ready = true;
    private int told;
    private Declared declared;
    private final FakePocketop pocketop = new FakePocketop();
    private final WallpaperTurns turns = new WallpaperTurns(pocketop);
    private ExtensionSettings settings;

    private File home() { return new File(root, "home/x"); }
    /** 앱의 배경 사진의 원본 */
    private File ownHome() { return new File(root, "phone-background"); }
    private File phoneHome() { return new File(root, "phone/home"); }
    private Path file() { return home().toPath().resolve(".config/pocketop/ext/" + EXT + "/settings.json"); }

    /** 앱이 새로 뜬 것과 같다: 폰의 목록과 게스트의 파일만 남는다 */
    private void fresh() {
        running.clear();
        hanging = null;
        declared = new Declared(new Declared.Port() {
            @Override public Map<String, Records.Entry> records() { return records; }
            @Override public PhoneRecords phone() { return new PhoneRecords(new File(root, "phone")); }
            @Override public Fit.Ubuntu ubuntu() { return ubuntu; }
            @Override public File guestRoot() { return root; }
            @Override public byte[] schema() { return Examples.bytes("extension-v1.schema.json"); }
        });
        settings = new ExtensionSettings(declared, new SettingStore(home()), new SettingStore(phoneHome()), new SettingStore(ownHome()), turns, new ExtensionSettings.Port() {
            @Override public boolean ready(String ext) { return ready; }
            @Override public void apply(ExtensionRun run, String value, IntConsumer ended) {
                applied.add(run.mark() + "=" + value);
                assertNull(running.put(run.id(), ended), "같은 항목의 apply 는 겹치지 않는다");
            }
            @Override public void hang(String ext, String image, boolean latest, IntConsumer ended) {
                assertNull(hanging, "배경을 거는 일은 겹치지 않는다");
                hung.add(name(image) + (latest ? " latest" : ""));
                hanging = code -> {
                    hanging = null;
                    if (code == 0) engine(ext, image);
                    ended.accept(code);
                };
            }
            @Override public Set<String> pending() { return pending; }
            @Override public void pending(Set<String> keys) { pending = keys; }
            @Override public File scratch() { return scratch; }
            @Override public void jpeg(String uri, File to) throws IOException {
                during.run();
                if (uri.isEmpty()) throw new IOException("읽지 못함");
                Files.writeString(to.toPath(), uri);
            }
        }, s -> failed.add(s.id()));
        settings.addObserver(() -> told++);
    }

    private void install(String version, List<Map<String, Object>> items) throws Exception {
        Map<String, Object> m = new HashMap<>(Map.of("apiVersion", 1L, "id", EXT, "name", Map.of("en", "Dock"), "summary", Map.of("en", "x"), "description", Map.of("en", "x"),
                "author", Map.of("name", "x"), "version", version, "license", "MIT", "minAppVersion", "0.5.0", "platforms", List.of("arm64-v8a")));
        m.put("needs", Map.of("ubuntu", "base"));
        m.put("permissions", Map.of());
        m.put("settings", items);
        String dir = "/opt/pocketop/ext/" + EXT + "/" + version;
        Path folder = Files.createDirectories(new File(root, dir).toPath());
        Files.writeString(folder.resolve(Bundle.MANIFEST), new JSONObject(m).toString(), StandardCharsets.UTF_8);
        records.put(EXT, new Records.Entry(EXT, version, "installed", "file", null, dir, "base", false, List.of(), List.of(), List.of()));
        settled();
    }

    /** Services 가 부르는 차례 */
    private void settled() {
        declared.refresh();
        settings.settled();
    }

    private static Map<String, Object> number(long def, long max) {
        return Map.of("id", "height", "type", "number", "label", Map.of("en", "Height"), "min", 1L, "max", max, "default", def, "apply", List.of("dock"));
    }

    private static final Map<String, Object> HIDE = Map.of("id", "hide", "type", "toggle", "label", Map.of("en", "Hide"), "default", false, "group", "look"),
            PICTURE = Map.of("id", "picture", "type", "image", "label", Map.of("en", "Picture"), "choices", List.of(Map.of("image", "assets/dawn.jpg"), Map.of("image", "night.png")), "apply", List.of("dock")), RUN = Map.of("id", "reset", "type", "action", "label", Map.of("en", "Reset"), "run", List.of("dock"));

    private void end(String id, int code) { running.remove(id).accept(code); }

    @BeforeEach void dock() throws Exception {
        fresh();
        install("1.0.0", List.of(number(5, 9), HIDE, PICTURE, RUN));
    }

    private Object value(String id) { return settings.now().stream().filter(s -> s.item().id().equals(id)).findFirst().orElseThrow().value(); }

    private void change(String id, Object value) throws Exception { settings.change(EXT, id, now -> value); }

    // ================= 폰에만 있는 확장 (#43) =================
    /** 같은 확장이 우분투 없이 폰에만 있다 */
    private void onPhone() throws Exception {
        Records.Entry e = records.get(EXT);
        File bundle = new File(root, "phone/" + EXT);
        Files.createDirectories(bundle.toPath());
        Files.copy(new File(root, e.dir() + "/" + Bundle.MANIFEST).toPath(), new File(bundle, Bundle.MANIFEST).toPath());
        records.put(EXT, new Records.Entry(EXT, e.version(), "phone", "file", null, bundle.getPath(), "none", false, List.of(), List.of(), List.of()));
        Files.delete(file());
        Files.delete(file().getParent());
        settled();
    }

    @Test void 폰에만_있는_확장의_설정은_우분투로_옮길_때까지_없다() throws Exception {
        onPhone();
        assertEquals(List.of(), settings.now(), "값을 읽을 프로그램도, 명령이 돌 우분투도 없다");
        change("height", 7L);
        assertFalse(settings.set(EXT, "height", "7"));
        assertFalse(Files.exists(file().getParent()), "없는 우분투의 홈을 만들면 나중에 설치가 그것을 옛 홈으로 안다");
        assertEquals(Set.of(), pending);
        install("1.0.0", List.of(number(5, 9), HIDE, PICTURE, RUN));
        assertEquals(5L, value("height"));
        assertTrue(Files.exists(file()));
    }

    // ================= 값 =================
    @Test void 깔리면_확장이_읽을_파일에_기본값이_있다() throws Exception {
        JSONObject o = new JSONObject(Files.readString(file()));
        assertEquals(5, o.getInt("height"));
        assertFalse(o.getBoolean("hide"));
        assertEquals("", o.getString("picture"));
        assertEquals(List.of(), applied, "기본값을 넣는 것은 확장의 install 의 몫이다");
        long at = Files.getLastModifiedTime(file()).toMillis();
        Files.setLastModifiedTime(file(), java.nio.file.attribute.FileTime.fromMillis(at - 60_000));
        settled();
        assertEquals(at - 60_000, Files.getLastModifiedTime(file()).toMillis(), "같으면 다시 쓰지 않는다");
    }

    @Test void 화면에서_바꾸면_저장하고_apply_가_돈다() throws Exception {
        told = 0;
        change("height", 7L);
        change("hide", true);
        assertEquals(7L, value("height"));
        assertEquals("7", settings.get(EXT, "height"));
        assertEquals(List.of("setting-apply:" + EXT + "/height=7"), applied, "apply 를 적지 않은 항목은 값만");
        assertEquals(2, told);
        end("height", 0);
        assertEquals(Set.of(), pending);
        change("height", 70L);
        change("gone", true);
        assertEquals("7", settings.get(EXT, "height"), "받을 수 없는 값");
        assertEquals(1, applied.size());
    }

    @Test void 새_값은_화면이_아니라_저장된_값에서_셈한다() throws Exception {
        for (int i = 0; i < 2; i++) settings.change(EXT, "height", now -> (Long) now + 1);
        assertEquals(7L, value("height"));
        settings.change(EXT, "reset", now -> { throw new AssertionError("값이 없는 항목"); });
    }

    @Test void 확장이_바꾼_값에는_apply_가_돌지_않는다() throws Exception {
        assertTrue(settings.set(EXT, "height", "3"));
        assertEquals(3L, value("height"));
        assertEquals(List.of(), applied);
        assertEquals(Set.of(), pending);
        for (String[] bad : new String[][] {{"height", "30"}, {"height", "x"}, {"none", "1"}, {"picture", "/etc/passwd"}, {"reset", "true"}})
            assertFalse(settings.set(EXT, bad[0], bad[1]), bad[0]);
        assertFalse(settings.set("example.other", "height", "3"));
        assertNull(settings.get(EXT, "reset"), "값이 없는 항목");
        assertNull(settings.get(EXT, "none"));
        assertEquals("", settings.get(EXT, "picture"));
    }

    /** 엔진이 지우는 중이라고 적어 두었다. Services 가 놓을 때까지 목록은 그대로다 */
    private void removing() {
        Records.Entry e = records.get(EXT);
        records.put(EXT, new Records.Entry(EXT, e.version(), "removing", e.origin(), null, e.dir(), "base", false, List.of(), List.of(), List.of()));
        ready = false;
    }

    @Test void 지우는_동안이나_지운_뒤에는_값을_쓰지_않는다() throws Exception {
        removing();
        for (int i = 0; i < 2; i++) {
            assertEquals(4, settings.now().size(), "아직 놓지 않아 줄은 보인다");
            change("hide", true);
            change("height", 8L);
            assertFalse(settings.set(EXT, "height", "8"));
            assertEquals(i == 0, Files.exists(file()), "지운 설정 폴더를 다시 만들지 않는다");
            Files.deleteIfExists(file());   // 엔진이 '같이 지우기' 로 지웠다
            Files.deleteIfExists(file().getParent());
            records.remove(EXT);
        }
        assertEquals(Set.of(), pending);
        assertEquals(List.of(), applied);
    }

    @Test void 올리는_동안_바꾼_값은_남고_끝나면_돈다() throws Exception {
        Records.Entry e = records.get(EXT);
        records.put(EXT, new Records.Entry(EXT, e.version(), "updating", e.origin(), null, e.dir(), "base", false, List.of(), List.of(), List.of()));
        ready = false;
        change("height", 8L);
        ready = true;
        install("1.1.0", List.of(number(5, 9)));
        assertEquals(8L, value("height"));
        assertEquals(List.of("setting-apply:" + EXT + "/height=8"), applied);
    }

    @Test void 업데이트로_범위가_바뀌면_맞지_않는_값은_기본값이_된다() throws Exception {
        change("height", 9L);
        end("height", 0);
        install("1.1.0", List.of(number(2, 4)));
        assertEquals(2L, value("height"));
        assertEquals(1, new JSONObject(Files.readString(file())).length(), "없어진 항목의 값은 버린다");
    }

    // ================= 그림 =================
    private List<String> pictures() throws IOException {
        Path dir = file().getParent().resolve("images/picture");
        if (!Files.exists(dir)) return List.of();
        try (var all = Files.list(dir)) { return all.map(p -> p.getFileName().toString()).sorted().toList(); }
    }

    /** 게스트 경로의 값이 가리키는 파일의 내용 */
    private String picture() throws IOException { return Files.readString(new File(root, (String) value("picture")).toPath()); }

    private void bundle(String image, String content) throws IOException {
        Path p = new File(root, records.get(EXT).dir()).toPath().resolve(image);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
    }

    @Test void 후보를_고르면_설정_폴더에_옮긴_것이_값이_된다() throws Exception {
        bundle("assets/dawn.jpg", "새벽");
        assertTrue(settings.choose(EXT, "picture", "assets/dawn.jpg"));
        String path = "/" + root.toPath().relativize(file().getParent()) + "/images/picture/assets+dawn.jpg";
        assertEquals(path, value("picture"));
        assertEquals("새벽", picture());
        assertEquals(List.of("setting-apply:" + EXT + "/picture=" + path), applied);
        assertEquals(path, settings.get(EXT, "picture"));
        assertEquals(0, scratch.list().length);
        install("1.1.0", List.of(number(5, 9), PICTURE));
        assertEquals("새벽", picture(), "설치 폴더가 바뀌어도 남는다");
    }

    @Test void 폰의_그림을_고르면_지금_것과_앞의_것만_남는다() throws Exception {
        for (String photo : List.of("하나", "둘", "셋")) {
            assertTrue(settings.photo(EXT, "picture", photo));
            assertEquals(photo, picture());
            end("picture", 0);
        }
        assertEquals(2, pictures().size(), "앞의 것은 확장이 아직 읽고 있을 수 있다");
        assertEquals(3, Set.copyOf(applied).size(), "고를 때마다 경로가 다르다");
        change("picture", "");
        assertEquals("", settings.get(EXT, "picture"));
        assertTrue(applied.get(3).endsWith("picture="));
        assertTrue(settings.photo(EXT, "picture", "넷"));
        assertEquals(1, pictures().size());
        assertEquals(0, scratch.list().length);
    }

    @Test void 읽지_못한_그림은_지금_값을_바꾸지_않는다() throws Exception {
        settings.photo(EXT, "picture", "하나");
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> settings.photo(EXT, "picture", ""));
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> settings.choose(EXT, "picture", "night.png"), "묶음에서 사라진 후보");
        assertEquals("하나", picture());
        assertEquals(1, pictures().size());
        assertEquals(0, scratch.list().length);
    }

    @Test void 후보가_아니거나_링크_너머의_것은_옮기지_않는다() throws Exception {
        bundle("secret.png", "후보가 아님");
        for (String bad : List.of("secret.png", "../secret.png", "")) assertFalse(settings.choose(EXT, "picture", bad), bad);
        for (String other : List.of("height", "none")) {
            assertFalse(settings.choose(EXT, other, "night.png"));
            assertFalse(settings.photo(EXT, other, "하나"));
        }
        assertFalse(settings.photo("example.other", "picture", "하나"));
        Files.writeString(scratch.toPath().resolve("app"), "앱의 것");
        Files.createSymbolicLink(new File(root, records.get(EXT).dir() + "/night.png").toPath(), scratch.toPath().resolve("app"));
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> settings.choose(EXT, "picture", "night.png"));
        assertEquals(List.of(), pictures());
        assertEquals("", value("picture"));
    }

    @Test void 그림을_줄이는_사이에_확장을_지우면_폴더를_다시_만들지_않는다() throws Exception {
        during = () -> {
            removing();
            assertEquals(4, settings.now().size(), "줄이는 동안에도 화면은 값을 읽는다");
        };
        assertFalse(settings.photo(EXT, "picture", "하나"));
        assertEquals(List.of(), pictures());
        assertEquals(0, scratch.list().length);
    }

    @Test void 그림의_자리를_제_폴더로_이어_두었으면_그_안의_것을_지우지_않는다() throws Exception {
        Path mine = Files.createDirectories(home().toPath().resolve("Pictures")), images = file().getParent().resolve("images");
        Files.writeString(mine.resolve("family.jpg"), "가족");
        Files.createDirectories(images);
        Files.createSymbolicLink(images.resolve("picture"), mine);
        assertTrue(settings.photo(EXT, "picture", "하나"));
        assertEquals("하나", picture());
        assertEquals("가족", Files.readString(mine.resolve("family.jpg")));
    }

    // ================= 모니터 바탕화면의 배경 (규격 3.8 의 desktop, ADR-0060) =================
    private static final Map<String, Object> BOTH = Map.of("id", "both", "type", "image", "label", Map.of("en", "Both"), "pocketop", "wallpaper", "desktop", "wallpaper",
            "choices", List.of(Map.of("image", "in/dawn.png"), Map.of("image", "in/dusk.png")));
    private static final Map<String, Object> SCREEN = Map.of("id", "screen", "type", "image", "label", Map.of("en", "Screen"), "desktop", "wallpaper", "choices", List.of(Map.of("image", "in/dawn.png")));

    private static String name(String path) { return path.substring(path.lastIndexOf('/') + 1); }

    private void engine(String image) { engine(EXT, image); }

    /** 엔진이 걸고 적는 장부 */
    private void engine(String ext, String image) {
        try {
            Path book = Files.createDirectories(home().toPath().resolve(".local/state/pocketop/engine")).resolve("wallpapers.json");
            JSONObject all = Files.exists(book) ? new JSONObject(Files.readString(book)) : new JSONObject();
            all.remove(ext);
            if (!image.isEmpty()) all.put(ext, new JSONObject(Map.of("value", "file://" + image, "waiting", false)));
            Files.writeString(book, all.toString());
        } catch (IOException | org.json.JSONException e) { throw new IllegalStateException(e); }
    }

    private void both() throws Exception {
        install("1.1.0", List.of(BOTH, SCREEN));
        bundle("in/dawn.png", "새벽");
        bundle("in/dusk.png", "저녁");
    }

    @Test void 한_번_고르면_폰과_모니터에_함께_걸리고_모니터만_다르게도_된다() throws Exception {
        both();
        assertTrue(settings.choose(EXT, "both", "in/dawn.png"));
        assertEquals(List.of("in+dawn.png latest"), hung);
        assertEquals("kept-in+dawn.png", seen());
        hanging.accept(0);
        assertEquals(Set.of(), pending);
        settings.photo(EXT, "screen", "하나");
        hanging.accept(0);
        assertTrue(hung.get(1).matches("photo-.*latest"), hung.toString());
        assertEquals("kept-in+dawn.png", seen(), "폰은 그대로");
        settled();
        assertEquals(2, hung.size(), "맞으면 다시 걸지 않는다");
        change("screen", "");
        hanging.accept(0);
        change("both", "");
        hanging.accept(0);
        assertEquals(List.of("in+dawn.png latest", ""), hung.subList(2, 4));
        assertNull(seen());
        assertEquals(List.of(), failed);
    }

    @Test void 거는_사이에_또_고르거나_앱이_죽어도_마지막에_고른_것이_걸린다() throws Exception {
        both();
        settings.choose(EXT, "both", "in/dawn.png");
        settings.choose(EXT, "both", "in/dusk.png");
        assertEquals(1, hung.size());
        hanging.accept(0);
        assertEquals("in+dusk.png latest", hung.get(1));
        fresh();   // 끝을 보지 못했다
        settled();
        assertEquals("in+dusk.png latest", hung.get(2));
        hanging.accept(3);   // 다른 엔진 일이 돈다
        assertEquals(3, hung.size());
        settled();
        hanging.accept(0);
        assertEquals(4, hung.size());
        assertEquals(Set.of(), pending);
        settings.choose(EXT, "both", "in/dawn.png");
        hanging.accept(1);
        assertEquals(List.of("both"), failed);
        assertEquals(Set.of(), pending);
    }

    @Test void 데스크탑이_없거나_쉬는_동안_고른_것은_쓸_수_있게_된_뒤에_걸린다() throws Exception {
        both();
        ubuntu = Fit.Ubuntu.BASE;
        settings.choose(EXT, "both", "in/dawn.png");
        assertEquals("kept-in+dawn.png", seen());
        ubuntu = Fit.Ubuntu.DESKTOP;
        ready = false;
        settled();
        assertEquals(List.of(), hung);
        ready = true;
        settled();
        assertEquals(List.of("in+dawn.png latest"), hung);
        hanging.accept(0);
        engine("");   // 우분투를 처음부터 다시 깔아 엔진의 장부가 없다
        settled();
        assertEquals("in+dawn.png", hung.get(1));
        hanging.accept(0);
        install("1.2.0", List.of(HIDE));
        assertEquals("", hung.get(2), "새 판에 그 항목이 없다");
    }

    @Test void 확장은_사람이_제_사진을_골라_둔_동안에만_다음_사진으로_넘긴다() throws Exception {
        both();
        assertFalse(settings.set(EXT, "both", "in/dusk.png"), "사람이 아무것도 고르지 않았다");
        settings.choose(EXT, "both", "in/dawn.png");
        hanging.accept(0);
        turns.set(WallpaperTurns.THEME, "x", new File("theme.png"), true, Map.of());
        assertTrue(settings.set(EXT, "both", "in/dusk.png"));
        assertEquals("in+dusk.png", hung.get(1), "맨 위로 올리지 않는다");
        hanging.accept(0);
        assertEquals("kept-theme.png", seen(), "그 위에 고른 것은 그대로");
        assertTrue(settings.get(EXT, "both").endsWith("/in+dusk.png"));
        for (String bad : List.of("", "in/none.png", settings.get(EXT, "both"), "/etc/passwd")) assertFalse(settings.set(EXT, "both", bad), bad);
        settings.photo(EXT, "both", "하나");
        hanging.accept(0);
        assertFalse(settings.set(EXT, "both", "in/dusk.png"), "사람이 폰의 그림을 골랐다");
        change("both", "");
        hanging.accept(0);
        assertFalse(settings.set(EXT, "both", "in/dusk.png"), "'없음' 을 골랐다");
        assertEquals(4, hung.size());
    }

    @Test void 걸려_있는_그림의_파일은_지우지_않는다() throws Exception {
        both();
        settings.choose(EXT, "both", "in/dawn.png");
        hanging.accept(0);
        ready = false;   // 우분투를 쓰지 않는 동안 거듭 고른다
        for (String photo : List.of("하나", "둘", "셋")) settings.photo(EXT, "both", photo);
        assertTrue(Files.exists(file().getParent().resolve("images/both/in+dawn.png")));
        ready = true;
        settled();
        hanging.accept(0);
        settings.photo(EXT, "both", "넷");
        assertFalse(Files.exists(file().getParent().resolve("images/both/in+dawn.png")));
    }

    // ================= 폰 화면의 배경 (규격 3.8 의 pocketop, 6장) =================
    private static final Map<String, Object> WALL = Map.of("id", "wall", "type", "image", "label", Map.of("en", "Wall"), "choices", List.of(Map.of("image", "in/dawn.png")), "pocketop", "wallpaper", "apply", List.of("dock"));

    private String seen() { return pocketop.get(io.github.gjaku1031.pocketop.settings.PocketopSettings.PHONE_WALLPAPER); }

    @Test void 고른_그림이_폰_화면의_배경도_되고_지우면_앞의_것으로_돌아간다() throws Exception {
        turns.set(WallpaperTurns.THEME, "", new File("theme.png"), true, Map.of());
        install("1.1.0", List.of(WALL, PICTURE));
        assertEquals("kept-theme.png", seen());
        bundle("in/dawn.png", "새벽");
        assertTrue(settings.choose(EXT, "wall", "in/dawn.png"));
        assertEquals("kept-in+dawn.png", seen());
        settings.photo(EXT, "picture", "하나");
        assertEquals("kept-in+dawn.png", seen(), "pocketop 을 적지 않은 항목은 배경과 상관없다");
        change("wall", "");
        assertEquals("kept-theme.png", seen());
        settings.choose(EXT, "wall", "in/dawn.png");
        removing();
        settled();
        records.remove(EXT);
        settled();
        assertEquals("kept-theme.png", seen());
        assertEquals(Set.of("kept-theme.png"), pocketop.pictures);
    }

    @Test void 배경은_값이_달라졌을_때만_다시_맞춘다() throws Exception {
        install("1.1.0", List.of(WALL));
        bundle("in/dawn.png", "새벽");
        settings.choose(EXT, "wall", "in/dawn.png");
        Map<String, String> before = new HashMap<>(pocketop.saved);
        Records.Entry e = records.get(EXT);
        File folder = new File(root, e.dir()), aside = new File(root, "aside");
        assertTrue(folder.renameTo(aside));
        settled();
        assertEquals(List.of(), settings.now());
        assertEquals(before, pocketop.saved, "우분투를 다시 까는 동안에는 기록만 있다: 배경은 그대로");
        assertTrue(aside.renameTo(folder));
        pocketop.saved.clear();   // 앱의 설정만 잃었다
        settled();
        assertEquals("kept-in+dawn.png", seen());
        install("1.2.0", List.of(HIDE));
        assertNull(seen(), "새 판에 그 항목이 없다");
    }

    @Test void 배경으로_쓸_수_없는_그림은_값도_바꾸지_않는다() throws Exception {
        install("1.1.0", List.of(WALL));
        pocketop.unreadable = true;
        bundle("in/dawn.png", "깨짐");
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> settings.choose(EXT, "wall", "in/dawn.png"));
        assertEquals("", value("wall"));
        assertNull(seen());
        assertEquals(List.of(), applied);
    }

    @Test void 우분투가_없는_폰에서도_배경을_고르고_우분투로_옮겨도_그대로다() throws Exception {
        install("1.1.0", List.of(WALL, HIDE));
        bundle("in/dawn.png", "새벽");
        onPhone();
        assertEquals(List.of("wall"), settings.now().stream().map(s -> s.item().id()).toList());
        Files.createDirectories(new File(root, "phone/" + EXT + "/in").toPath());
        Files.writeString(new File(root, "phone/" + EXT + "/in/dawn.png").toPath(), "새벽");
        ready = false;
        assertTrue(settings.choose(EXT, "wall", "in/dawn.png"));
        assertEquals("kept-in+dawn.png", seen());
        assertFalse(Files.exists(file().getParent()), "우분투의 홈을 만들지 않는다");
        fresh();
        settled();
        ExtensionSettings.Shown wall = settings.now().get(0);
        assertTrue(wall.item().picked(wall.value(), wall.item().choices().get(0)), "앱이 다시 떠도 고른 것을 안다");
        ready = true;
        install("1.1.0", List.of(WALL, HIDE));
        assertEquals("새벽", Files.readString(new File(root, (String) value("wall")).toPath()), "그림이 확장이 읽을 자리로 왔다");
        assertEquals("kept-in+dawn.png", seen());
        assertEquals(List.of("setting-apply:" + EXT + "/wall=" + value("wall")), applied, "미룬 apply 는 우분투에서 돈다");
        assertFalse(new File(phoneHome(), SettingStore.CONFIGS + "/" + EXT).exists());
    }

    @Test void 폰에서_지운_확장은_폰에_둔_그림도_없어진다() throws Exception {
        install("1.1.0", List.of(WALL));
        onPhone();
        settings.photo(EXT, "wall", "하나");
        assertTrue(new File(phoneHome(), SettingStore.CONFIGS + "/" + EXT).exists());
        records.remove(EXT);
        settled();
        assertFalse(new File(phoneHome(), SettingStore.CONFIGS + "/" + EXT).exists());
        assertEquals(Map.of(), pocketop.saved);
        assertEquals(Set.of(), pocketop.pictures);
    }

    // ================= 앱의 배경 사진 (이 저장소 #177) =================
    private static final String APP = ExtensionSetting.APP;

    private List<String> app() { return settings.app().stream().map(s -> s.item().id() + "=" + name((String) s.value()).replaceFirst("-.*", "")).toList(); }

    /** 확장이 하나도 없는 새 설치 */
    private void bare() throws Exception {
        records.clear();
        io.github.gjaku1031.pocketop.guest.Trees.removeTree(home());
        fresh();
        settled();
        assertEquals(List.of(), settings.now());
    }

    private void choose(String id, String photo) throws Exception { assertTrue(settings.photo(APP, id, photo)); }

    private void clear(String id) throws Exception { settings.change(APP, id, now -> ""); }

    /** 폰 화면에 앱에서 고른 사진이 보인다 */
    private boolean mine() { return seen() != null && seen().startsWith("kept-photo-"); }

    @Test void 확장이_없어도_고른_사진이_두_화면에_걸리고_다시_켜도_같고_고르지_않음이면_앞의_것이다() throws Exception {
        bare();
        turns.set(WallpaperTurns.THEME, "", new File("theme.png"), true, Map.of());
        assertEquals(List.of("picture=", "monitor="), app());
        assertEquals(List.of(), hung, "고른 적이 없으면 엔진을 부르지 않는다");
        choose("picture", "바다");
        assertTrue(mine(), seen());
        assertTrue(hung.get(0).matches("photo-.*latest"), hung.toString());
        String path = (String) settings.app().get(0).value();
        assertEquals("바다", Files.readString(new File(root, path).toPath()), "모니터에 걸 사본이 우분투에 있다");
        hanging.accept(0);
        Map<String, String> before = new HashMap<>(pocketop.saved);
        fresh();
        settled();
        assertEquals(List.of("picture=photo", "monitor="), app());
        assertEquals(before, pocketop.saved);
        assertEquals(1, hung.size(), "이미 걸려 있다");
        clear("picture");
        assertEquals("kept-theme.png", seen());
        assertEquals("", hung.get(1));
        hanging.accept(0);
        assertEquals(Set.of(), pending);
        assertEquals(List.of(), failed);
    }

    @Test void 모니터만_다르게_골랐다가_빼면_위와_같은_사진이다() throws Exception {
        bare();
        choose("picture", "바다");
        hanging.accept(0);
        String phone = seen();
        choose("monitor", "산");
        hanging.accept(0);
        assertEquals(phone, seen(), "폰 화면은 그대로");
        assertFalse(hung.get(0).equals(hung.get(1)));
        clear("monitor");
        assertEquals(hung.get(0), hung.get(2));
    }

    @Test void 데스크탑이_없으면_폰_화면만_바뀌고_모니터_줄이_없고_생기면_그때_걸린다() throws Exception {
        bare();
        choose("monitor", "산");
        hanging.accept(0);
        for (Fit.Ubuntu none : new Fit.Ubuntu[] {Fit.Ubuntu.NONE, Fit.Ubuntu.BASE}) {
            io.github.gjaku1031.pocketop.guest.Trees.removeTree(home());   // 우분투를 지웠다
            ubuntu = none;
            ready = none != Fit.Ubuntu.NONE;
            hung.clear();
            fresh();
            settled();
            assertEquals(1, app().size());
            choose("picture", "바다");
            assertTrue(mine(), seen());
            assertEquals(List.of(), hung);
            assertFalse(home().exists(), "없는 우분투의 홈을 만들면 나중에 설치가 그것을 옛 홈으로 안다");
        }
        ubuntu = Fit.Ubuntu.DESKTOP;
        settled();
        assertEquals(List.of("picture=photo", "monitor=photo"), app(), "모니터에 골라 둔 것도 남아 있다");
        assertEquals(1, hung.size());
        assertEquals("산", Files.readString(new File(root, (String) settings.app().get(1).value()).toPath()));
    }

    @Test void 옛_확장의_사진은_그대로이고_확장을_지워도_앱에서_고른_것은_남는다() throws Exception {
        both();
        settings.choose(EXT, "both", "in/dawn.png");
        hanging.accept(0);
        fresh();   // 앱을 올렸다
        settled();
        assertEquals("kept-in+dawn.png", seen());
        assertEquals(1, hung.size());
        choose("picture", "바다");
        hanging.accept(0);
        assertTrue(mine(), seen());
        clear("picture");
        hanging.accept(0);
        assertEquals("kept-in+dawn.png", seen(), "앱의 것을 빼면 확장의 것이 나온다");
        choose("picture", "바다");
        hanging.accept(0);
        removing();
        records.remove(EXT);
        settled();
        assertTrue(mine(), seen());
        assertEquals(List.of("picture=photo", "monitor="), app());
        clear("picture");
        assertNull(seen(), "지운 확장의 것은 되살아나지 않는다");
    }

    @Test void 설정과_우분투를_잃어도_고른_사진에서_다시_걸린다() throws Exception {
        bare();
        choose("picture", "바다");
        hanging.accept(0);
        String before = seen();
        pocketop.saved.clear();
        pending = new TreeSet<>();
        io.github.gjaku1031.pocketop.guest.Trees.removeTree(home());
        fresh();
        settled();
        assertTrue(mine(), before);
        assertEquals(2, hung.size());
        assertEquals("바다", Files.readString(new File(root, (String) settings.app().get(0).value()).toPath()));
    }

    @Test void 고르지_않은_것도_적어_두어_복원하면_그때처럼_된다() throws Exception {
        bare();
        Path file = ownHome().toPath().resolve(SettingStore.CONFIGS + "/" + APP + "/settings.json");
        String none = Files.readString(file);
        choose("picture", "바다");
        hanging.accept(0);
        Files.writeString(file, none);   // 고르기 전의 백업을 복원했다
        fresh();
        settled();
        assertEquals(List.of("picture=", "monitor="), app());
        assertNull(seen());
        assertEquals("", hung.get(1));
    }

    @Test void 사진을_우분투로_옮기지_못하면_알리고_폰_화면은_바뀐다() throws Exception {
        bare();
        Files.createDirectories(home().toPath().resolve(".config/pocketop/ext"));
        Files.writeString(home().toPath().resolve(".config/pocketop/ext/" + APP), "폴더 자리에 파일");
        choose("picture", "바다");
        assertTrue(mine(), seen());
        assertEquals(List.of(), hung);
        assertEquals(List.of("picture"), failed);
        assertEquals(0, scratch.list().length);
    }

    @Test void 확장은_앱의_배경_사진을_대지_못한다() {
        assertFalse(APP.matches("[a-z0-9]+(-[a-z0-9]+)*(\\.[a-z0-9]+(-[a-z0-9]+)*)?"), "확장의 id 가 될 수 있으면 폴더와 장부가 겹친다");
    }

    // ================= apply =================
    @Test void 도는_동안_바뀐_값은_마지막_것으로_한_번만_더_돈다() throws Exception {
        for (long v : new long[] {1, 2, 3}) change("height", v);
        end("height", 1);   // 앞 값의 실패는 뒤 값이 덮는다
        end("height", 0);
        assertEquals(List.of("setting-apply:" + EXT + "/height=1", "setting-apply:" + EXT + "/height=3"), applied);
        assertEquals(List.of(), failed);
        assertEquals(Set.of(), pending);
    }

    @Test void 확장이_apply_안에서_제_값을_고쳐도_다시_돌지_않는다() throws Exception {
        change("height", 8L);
        settings.set(EXT, "height", "6");
        end("height", 0);
        assertEquals(1, applied.size());
        assertEquals(6L, value("height"));
    }

    @Test void 실패하면_값은_두고_한_번_알린다() throws Exception {
        change("height", 8L);
        end("height", 143);
        assertEquals(List.of("height"), failed);
        assertEquals(8L, value("height"));
        settled();
        assertEquals(1, applied.size(), "실패한 것을 거듭 돌리지 않는다");
    }

    @Test void 쓸_수_없을_때_바꾼_것은_쓸_수_있게_되면_마지막_값으로_한_번_돈다() throws Exception {
        ready = false;
        change("height", 8L);
        change("height", 9L);
        assertEquals(List.of(), applied);
        fresh();   // 앱이 다시 떠도
        settled();
        assertEquals(List.of(), applied, "아직 쓸 수 없다");
        ready = true;
        settled();
        settled();
        assertEquals(List.of("setting-apply:" + EXT + "/height=9"), applied);
        end("height", 0);
        settled();
        assertEquals(1, applied.size());
    }

    @Test void 도는_사이에_내려지거나_앱이_죽으면_다시_돈다() throws Exception {
        change("height", 8L);
        ready = false;
        end("height", Actions.HELD);   // 확장을 올리느라 내렸다
        assertEquals(List.of(), failed);
        assertEquals(1, applied.size());
        ready = true;
        settled();
        assertEquals(2, applied.size());
        fresh();   // 끝난 소식을 받기 전에 앱이 죽었다
        settled();
        assertEquals(3, applied.size());
        end("height", 0);
        assertEquals(Set.of(), pending);
    }

    @Test void 내린_소식이_놓은_뒤에_오면_그때_바로_다시_돈다() throws Exception {
        change("height", 8L);
        settled();   // 올리기가 소식보다 먼저 끝났다
        assertEquals(1, applied.size(), "아직 도는 줄 안다");
        end("height", Actions.HELD);
        assertEquals(List.of(), failed);
        assertEquals(2, applied.size());
        end("height", 0);
        assertEquals(Set.of(), pending);
    }

    @Test void 띄우지_못했으면_남겨_두고_다음에_한다() throws Exception {
        change("height", 8L);
        end("height", Actions.NEVER);
        assertEquals(1, applied.size(), "곧바로 다시 하면 끝없이 돈다");
        assertEquals(List.of(), failed);
        settled();
        assertEquals(2, applied.size());
    }

    @Test void 지운_확장의_미룬_것은_잊는다() throws Exception {
        ready = false;
        change("height", 8L);
        records.clear();
        settled();
        assertEquals(Set.of(), pending);
        assertEquals(List.of(), settings.now());
    }
}
