package io.github.gjaku1031.pocketop.appstop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 끄고, 또 끄고, 무엇보다 되돌린다 */
class StopDeskTest {
    private static final String CHAT = "com.example.chat", GAME = "com.example.game";
    private final FakePhone phone = new FakePhone();
    private final StopDesk desk = new StopDesk(phone, FakePhone.OWN, FakePhone.FAMILY);

    @AfterEach void end() { desk.restore(List.of()); }

    private static void until(String what, BooleanSupplier done) throws InterruptedException {
        for (long end = System.nanoTime() + 20_000_000_000L; !done.getAsBoolean(); Thread.sleep(10)) assertTrue(System.nanoTime() < end, what);
    }

    /** 바퀴 사이의 기다림을 건너뛴다 */
    private void spinUntil(String what, BooleanSupplier done) throws InterruptedException {
        until(what, () -> {
            synchronized (desk) { desk.notifyAll(); }
            return done.getAsBoolean();
        });
    }

    private boolean says(String line) { return desk.state().text().contains(line + "\n"); }

    @Test void 도는_앱을_끄고_남길_앱은_두며_아무것도_남기지_않는다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.running.put("com.example.keys", 900);
        assertTrue(desk.start(List.of()).ok());
        until("한 바퀴", () -> says("swept"));
        assertEquals(Set.of("com.example.keys"), phone.running.keySet());
        assertTrue(phone.disk.isEmpty());
        assertTrue(phone.ops.isEmpty());
        assertEquals(0, phone.count("cmd activity force-stop"));
    }

    @Test void 자꾸_뜨는_앱은_적은_뒤에_막고_되돌리면_풀린다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.stubborn.add(CHAT);
        desk.start(List.of());
        spinUntil("막기", () -> "ignore".equals(phone.ops.get(CHAT)));
        synchronized (phone) { assertTrue(phone.ran.indexOf("record " + CHAT) >= 0 && phone.ran.indexOf("record " + CHAT) < phone.ran.indexOf("cmd appops set --user 0 " + CHAT + " RUN_ANY_IN_BACKGROUND ignore")); }
        assertTrue(desk.restore(List.of()).ok());
        assertEquals("allow", phone.ops.get(CHAT));
        assertTrue(phone.disk.isEmpty());
        assertTrue(says("off"));
    }

    @Test void 적지_못하면_막지_않는다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.stubborn.add(CHAT);
        phone.diskBroken = true;
        desk.start(List.of());
        spinUntil("두기", () -> says("left " + CHAT));
        assertEquals(0, phone.count("cmd appops set"));
    }

    @Test void 사람이_막아_둔_앱은_적지도_풀지도_않는다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.immortal.add(CHAT);
        phone.ops.put(CHAT, "ignore");
        desk.start(List.of());
        spinUntil("두기", () -> says("left " + CHAT));
        desk.restore(List.of());
        assertEquals("ignore", phone.ops.get(CHAT));
    }

    @Test void 막아도_뜨는_앱은_두고_이름을_말한다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.immortal.add(CHAT);
        desk.start(List.of());
        spinUntil("두기", () -> says("left " + CHAT));
        assertEquals(StopRule.SQUEEZE_AFTER + StopRule.LEAVE_AFTER, phone.count("cmd activity stop-app"));
    }

    @Test void 앱이_없어지면_스스로_되돌린다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.stubborn.add(CHAT);
        desk.start(List.of());
        spinUntil("막기", () -> "ignore".equals(phone.ops.get(CHAT)));
        synchronized (phone) { phone.app = false; }
        spinUntil("되돌리기", () -> says("off") && "allow".equals(phone.ops.get(CHAT)));
        until("기록 지움", () -> phone.recorded().isEmpty());
    }

    @Test void 새_상주는_앞_상주가_남긴_것을_푼다() throws InterruptedException {
        phone.disk.add(CHAT);
        phone.ops.put(CHAT, "ignore");
        desk.recover();
        until("풀기", () -> phone.recorded().isEmpty());
        assertEquals("allow", phone.ops.get(CHAT));
    }

    @Test void 풀지_못한_것은_기록에_남고_지운_앱은_잊는다() {
        phone.disk.add(CHAT);
        phone.disk.add("com.example.removed");
        phone.fails.add("cmd appops");
        StopDesk.Answer a = desk.restore(List.of());
        assertFalse(a.ok());
        assertEquals("squeezed " + CHAT + "\n", a.text());
        assertEquals(Set.of(CHAT), phone.disk);
        phone.fails.clear();
    }

    @Test void 앱이_적어_둔_것도_푼다() {
        phone.ops.put(GAME, "ignore");
        assertTrue(desk.restore(List.of(GAME)).ok());
        assertEquals("allow", phone.ops.get(GAME));
    }

    @Test void 쓰는_중인_앱은_끝날_때까지_두고_그_뒤에_끈다() throws InterruptedException {
        String mic = "dumpsys appops --op RECORD_AUDIO";
        phone.answers.put(mic, "  Package " + CHAT + ":\n  Running start at: +1s\n");
        phone.running.put(CHAT, 200);
        assertTrue(desk.list(List.of()).text().contains("busy " + CHAT + "\n"));
        desk.start(List.of());
        until("한 바퀴", () -> says("swept"));
        assertTrue(says("busy " + CHAT));
        assertTrue(phone.running.containsKey(CHAT));
        synchronized (phone) { phone.answers.remove(mic); }
        spinUntil("끄기", () -> !phone.running.containsKey(CHAT));
    }

    @Test void 남길_앱을_더하면_막은_것을_푼다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.stubborn.add(CHAT);
        desk.start(List.of());
        spinUntil("막기", () -> "ignore".equals(phone.ops.get(CHAT)));
        desk.start(List.of(CHAT));
        spinUntil("풀기", () -> "allow".equals(phone.ops.get(CHAT)));
        until("기록", () -> phone.recorded().isEmpty());
        assertTrue(says("on"));
    }

    @Test void 끄는_명령이_없는_안드로이드에서는_시작하지_않는다() {
        phone.answers.put("cmd activity help", "  force-stop [--user <USER_ID>] <PACKAGE>\n");
        phone.running.put(CHAT, 900);
        assertEquals("unsupported", desk.start(List.of()).text());
        assertEquals("unsupported", desk.list(List.of()).text());
        assertTrue(phone.running.containsKey(CHAT));
    }

    @Test void 무엇을_남길지_모르면_끄지_않는다() throws InterruptedException {
        phone.fails.add("settings");
        phone.running.put(CHAT, 900);
        desk.start(List.of());
        until("그만둠", () -> says("off"));
        assertEquals(0, phone.count("cmd activity stop-app"));
    }

    /** 앱이 죽은 사이 상주가 풀었고, 그 뒤 사람이 배터리 설정에서 그 앱을 막았다. 앱의 낡은 사본이 그것을 푼다 */
    @Test void 사람이_나중에_막은_앱을_앱의_낡은_사본으로_풀지_않는다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.stubborn.add(CHAT);
        desk.start(List.of());
        spinUntil("막기", () -> "ignore".equals(phone.ops.get(CHAT)));
        synchronized (phone) { phone.app = false; }
        spinUntil("되돌리기", () -> says("off") && phone.recorded().isEmpty());
        synchronized (phone) { phone.ops.put(CHAT, "ignore"); }
        desk.restore(List.of(CHAT));
        assertEquals("ignore", phone.ops.get(CHAT));
    }

    @Test void 쓰는_중인_앱을_묻지_못해_아무것도_못_껐으면_한_바퀴를_끝냈다고_하지_않는다() throws InterruptedException {
        phone.running.put(CHAT, 900);
        phone.fails.add("dumpsys appops");
        desk.start(List.of());
        until("살핌", () -> phone.count("dumpsys appops") > 0);
        Thread.sleep(500);
        assertTrue(phone.running.containsKey(CHAT));
        assertFalse(says("swept"));
    }

    @Test void 다시_정하지_못해도_방금_남기라고_한_앱은_끄지_않는다() throws InterruptedException {
        desk.start(List.of());
        until("한 바퀴", () -> says("swept"));
        synchronized (phone) { phone.fails.add("cmd role"); }
        desk.start(List.of(CHAT));
        synchronized (phone) {
            phone.running.put(CHAT, 900);
            phone.running.put(GAME, 900);
        }
        spinUntil("다른 앱은 끔", () -> phone.count("cmd activity stop-app --user 0 " + GAME) > 0);
        assertEquals(0, phone.count("cmd activity stop-app --user 0 " + CHAT));
    }

    @Test void 기록이_없어졌으면_앱의_사본으로_풀고_풀지_못한_것은_기록에_남는다() {
        phone.ops.put(GAME, "ignore");
        phone.fails.add("cmd appops set");
        assertFalse(desk.restore(List.of(GAME)).ok());
        phone.fails.clear();
        assertTrue(desk.restore(List.of()).ok());
        assertEquals("allow", phone.ops.get(GAME));
    }

    @Test void 끄는_동안의_정리는_쉬는_앱만_아이콘이_없어도_하고_남길_앱은_둔다() throws InterruptedException {
        assertEquals("trimmed 0", desk.trim(), "무엇을 남길지 아직 모른다");
        desk.start(List.of(GAME));
        until("한 바퀴", () -> says("swept"));
        phone.running.put("com.example.sys.hidden", 950);
        phone.running.put(GAME, 950);
        phone.running.put("com.example.keys", 950);
        phone.running.put("com.example.store", 200);
        assertEquals("trimmed 1", desk.trim());
        assertEquals(1, phone.count("cmd activity kill --user 0 com.example.sys.hidden"));
        assertEquals(1, phone.count("cmd activity kill "));
    }
}
