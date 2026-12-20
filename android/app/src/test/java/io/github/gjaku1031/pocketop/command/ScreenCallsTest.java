package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** 설정 화면과 명령줄이 같은 명령으로 같은 값을 다룬다 (#15 완료 조건) */
class ScreenCallsTest {
    private final Map<String, Object> store = new ConcurrentHashMap<>();
    private final AtomicInteger inside = new AtomicInteger(), most = new AtomicInteger();
    private final Commands cs = new Commands();
    private final Fakes.FakePhone phone = new Fakes.FakePhone();
    private final ExecutorService taps = Executors.newSingleThreadExecutor(), pool = Executors.newCachedThreadPool();
    private final ScreenCalls screen = new ScreenCalls(cs, phone, taps, pool);
    {
        SettingsCommands.add(cs, new SettingsCommands.Port() {
            @Override public Object stored(String key) { return store.get(key); }
            @Override public void store(String key, Object value) {
                most.accumulateAndGet(inside.incrementAndGet(), Math::max);
                try { Thread.sleep(5); } catch (InterruptedException e) { throw new AssertionError(e); }
                if (value == null) store.remove(key); else store.put(key, value);
                inside.decrementAndGet();
            }
            @Override public void applied(String key) { }
            @Override public String unsupported(String key) { return null; }
        });
        DeveloperCommands.add(cs, new DeveloperCommands.Port() {
            @Override public void set(boolean on) { store.put(PocketopSettings.DEVELOPER, on); }
            @Override public boolean on() { return Boolean.TRUE.equals(store.get(PocketopSettings.DEVELOPER)); }
        });
    }

    @AfterEach void stop() { taps.shutdownNow(); pool.shutdownNow(); }

    private Reply tap(String name, Supplier<Map<String, String>> args) throws Exception { return press(name, args).get(10, TimeUnit.SECONDS); }

    private CompletableFuture<Reply> press(String name, Supplier<Map<String, String>> args) {
        CompletableFuture<Reply> r = new CompletableFuture<>();
        screen.run(name, args, r::complete);
        return r;
    }

    /** 게스트 명령줄로 온 부름 */
    private Reply guest(String name, Map<String, String> args) {
        return cs.run(new Call(cs.find(name), new JSONObject(args), Commands.phoneIo(phone, t -> { })));
    }

    @Test void 화면에서_바꾼_값을_명령줄이_같게_읽는다() throws Exception {
        assertFalse(tap("settings_set", () -> Map.of("key", "phoneTextSize", "value", "28")).error);
        assertTrue(guest("settings_get", Map.of("key", "phoneTextSize")).text.startsWith("phoneTextSize = 28"));
        assertFalse(tap("settings_set", () -> Map.of("key", "phoneColor", "value", "black")).error);
        assertTrue(guest("settings_get", Map.of("key", "phoneColor")).text.startsWith("phoneColor = black"));
        // 직접 고른 색: 창이 넘기는 꼴과 명령줄이 받는 꼴이 같다. 밝은 색은 글이 읽히게 어둡게 맞춰 적는다
        assertFalse(tap("settings_set", () -> Map.of("key", "phoneColor", "value", "#203040")).error);
        assertTrue(guest("settings_get", Map.of("key", "phoneColor")).text.startsWith("phoneColor = #203040"));
        assertFalse(tap("settings_set", () -> Map.of("key", "phoneColor", "value", "#FFFFFF")).error);
        assertTrue(guest("settings_get", Map.of("key", "phoneColor")).text.startsWith("phoneColor = " + io.github.gjaku1031.pocketop.settings.BackgroundColor.pick("#ffffff")));
        assertTrue(tap("settings_set", () -> Map.of("key", "phoneColor", "value", "plum")).error, "없앤 미리 둔 색");
    }

    @Test void 명령줄이_바꾼_값을_화면이_같게_보인다() {
        // 화면은 저장된 값을 SettingsPage 로 그린다: 저장된 꼴(정수·글)이 화면이 읽는 꼴과 같아야 한다
        assertFalse(guest("settings_set", Map.of("key", "phoneTextSize", "value", "40")).error);
        assertFalse(guest("settings_set", Map.of("key", "language", "value", "en")).error);
        assertEquals(40, store.get(PocketopSettings.PHONE_TEXT_SIZE));
        assertEquals("en", store.get(PocketopSettings.LANGUAGE));
    }

    @Test void 잇달아_누른_더하기는_누른_만큼_간다() throws Exception {
        store.put(PocketopSettings.PHONE_TEXT_SIZE, 20);
        CompletableFuture<Reply> last = null;
        for (int i = 0; i < 5; i++)
            last = press("settings_set", () -> Map.of("key", "phoneTextSize", "value", String.valueOf((Integer) store.get(PocketopSettings.PHONE_TEXT_SIZE) + 1)));
        last.get(10, TimeUnit.SECONDS);
        assertEquals(25, store.get(PocketopSettings.PHONE_TEXT_SIZE));
    }

    @Test void 화면과_명령줄이_같이_바꿔도_하나씩_돈다() throws Exception {
        CountDownLatch done = new CountDownLatch(8);
        for (int i = 0; i < 8; i++) {
            String v = String.valueOf(20 + i);
            if (i % 2 == 0) screen.run("settings_set", () -> Map.of("key", "phoneTextSize", "value", v), r -> done.countDown());
            else pool.execute(() -> { guest("settings_set", Map.of("key", "phoneTextSize", "value", v)); done.countDown(); });
        }
        assertTrue(done.await(10, TimeUnit.SECONDS));
        assertEquals(1, most.get());
    }

    @Test void 개발자_옵션은_허용해야_켜지고_settings_set_으로는_못_켠다() throws Exception {
        assertTrue(tap("developer_on", Map::of).error);
        assertFalse(store.containsKey(PocketopSettings.DEVELOPER));
        assertFalse(phone.asked.get(0).contains("Claude"), "사람이 화면에서 누른 것이다: " + phone.asked);
        phone.allow = true;
        assertFalse(tap("developer_on", Map::of).error);
        assertEquals(true, store.get(PocketopSettings.DEVELOPER));
        assertFalse(tap("developer_off", Map::of).error);
        assertEquals(2, phone.asked.size(), "끄기는 묻지 않는다");
        assertTrue(guest("settings_set", Map.of("key", PocketopSettings.DEVELOPER, "value", "true")).error);
    }

    @Test void 허용을_기다리는_동안에도_설정은_바뀐다() throws Exception {
        CountDownLatch asking = new CountDownLatch(1), answer = new CountDownLatch(1);
        ScreenCalls slow = new ScreenCalls(cs, new Phone() {
            @Override public boolean approve(String title, String message) throws InterruptedException { asking.countDown(); return answer.await(10, TimeUnit.SECONDS); }
            @Override public char[] secret(String title, String hint) { return null; }
        }, taps, pool);
        CompletableFuture<Reply> on = new CompletableFuture<>();
        slow.run("developer_on", Map::of, on::complete);
        assertTrue(asking.await(10, TimeUnit.SECONDS));
        assertFalse(tap("settings_set", () -> Map.of("key", "phoneTextSize", "value", "28")).error);
        assertFalse(guest("settings_set", Map.of("key", "phoneTextSize", "value", "29")).error);
        answer.countDown();
        assertFalse(on.get(10, TimeUnit.SECONDS).error);
    }
}
