package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 폰 화면의 기능에 닿는 명령 (ADR-0070 결정 2): 명령마다 등급·인자·거절과, 같은 기능 코드(포트)를 부르는지.
 * 카메라·마이크 켜기·즐겨찾기 만들기·화면 찍기는 폰 허용, 읽기는 늘, 나머지는 개발자 옵션이다.
 */
class ScreenCommandsTest {
    final Map<String, Object> stored = new HashMap<>();
    final List<String> did = new ArrayList<>();
    boolean developer = true;
    final Fakes.FakePhone phone = new Fakes.FakePhone();
    /** 포트가 돌려줄 이유 (null 이면 됨) */
    String refuse;

    final SettingsCommands.Port settings = new SettingsCommands.Port() {
        @Override public Object stored(String key) { return stored.get(key); }
        @Override public void store(String key, Object value) { did.add("store " + key + "=" + value); if (value == null) stored.remove(key); else stored.put(key, value); }
        @Override public void applied(String key) { did.add("applied " + key); }
        @Override public String unsupported(String key) { return null; }
        @Override public boolean hasUserFont() { return false; }
        @Override public List<TermTheme> importedThemes() { return new ArrayList<>(); }
    };

    final MonitorCommands.Port monitor = new MonitorCommands.Port() {
        private String say(String what) { did.add(what); return refuse; }
        @Override public String openDesktop() { return say("desktop open"); }
        @Override public String closeDesktop() { return say("desktop close"); }
        @Override public String openStream(String pc) { return say("stream open " + pc); }
        @Override public String closeStream() { return say("stream close"); }
        @Override public String openTerminal() { return say("terminal open"); }
        @Override public String closeTerminal() { return say("terminal close"); }
        @Override public String capture(boolean keyboard, Boolean on) { return say("capture " + (keyboard ? "keyboard" : "mouse") + " " + on); }
        @Override public String captureState() { return "잡기"; }
        @Override public String quit() { return say("quit"); }
        @Override public List<String[]> tiles() { return List.of(new String[]{"ubuntu", "우분투 데스크톱", "KDE", "on"}, new String[]{"fav:1", "빌드", "", "off"}); }
        @Override public String press(String id) { return say("press " + id); }
        @Override public String monitor() { return "모니터"; }
    };

    final MediaCommands.Port media = new MediaCommands.Port() {
        @Override public List<String[]> cameras() { return List.of(new String[]{"front", "전면"}, new String[]{"back", "후면"}, new String[]{"off", "끄기"}); }
        @Override public String cameraUser() { return null; }
        @Override public List<String[]> mics() { return List.of(new String[]{"builtin", "폰"}, new String[]{"7:Buds", "Buds"}, new String[]{"mute", "무음"}); }
        @Override public String micUser() { return "parecord"; }
        @Override public List<String[]> outputs() { return List.of(new String[]{"auto", "자동", "on"}, new String[]{"usb", "USB", "off"}); }
        @Override public String useOutput(String key) { did.add("output " + key); return null; }
        int vol = 50;
        @Override public int volume() { return vol; }
        @Override public void setVolume(int percent) { did.add("volume " + percent); vol = percent; }
    };

    final HomeCommands.Port home = new HomeCommands.Port() {
        @Override public String addFavourite(String kind, String name, String value) { did.add("fav " + kind + " " + name + " " + value); return refuse; }
        @Override public String removeFavourite(String id) { did.add("unfav " + id); return refuse; }
        @Override public List<String[]> notices() { return List.of(); }
        @Override public int waiting() { return 1; }
        @Override public void clearNotices() { did.add("clear"); }
        @Override public String side(boolean on) { did.add("side " + on); return null; }
        @Override public String wallpaper(String guestPath) { did.add("wallpaper " + guestPath); return null; }
        @Override public String tileIcon(String tile, String guestPath) { did.add("icon " + tile + " " + guestPath); return null; }
        @Override public String open(String url) { did.add("open " + url); return null; }
    };

    final WorkCommands.Port work = new WorkCommands.Port() {
        @Override public String running() { return ""; }
        @Override public String stop() { return null; }
        @Override public String wine() { return "Wine"; }
        @Override public String shot(String screen, String guestPath) { did.add("shot " + screen + " " + guestPath); return "찍음"; }
    };

    final Commands cs = new Commands(c -> ScreenPorts.add(c, new ScreenPorts(monitor, media, home, work), settings), new Gate(from -> developer));

    Exchange.Result run(Entrance from, String... argv) { return new Exchange(cs, phone, from).run(List.of(argv), t -> { }); }

    @Test void 등급은_읽기가_늘_켜기와_만들기와_찍기가_폰_허용_나머지는_개발자_옵션() {
        List<String> always = List.of("capture status", "tile list", "monitor status", "camera status", "mic status", "audio status",
                "notices list", "open", "job list", "wine status");
        List<String> phoneGrade = List.of("camera on", "mic on", "favourite add", "screen shot");
        for (Command c : cs.all()) {
            Grade want = always.contains(c.cli()) ? Grade.ALWAYS : phoneGrade.contains(c.cli()) ? Grade.PHONE : Grade.DEVELOPER;
            assertEquals(want, c.grade(), c.cli());
        }
        for (String n : always) assertNotNull(cs.parse(n).command, n);
    }

    @Test void 개발자_옵션이_꺼지면_바꾸는_명령은_막히고_읽기는_된다() {
        developer = false;
        assertEquals(Exit.DEVELOPER_OFF, run(Entrance.GUEST, "desktop", "open").reply().exit);
        assertEquals(Exit.DEVELOPER_OFF, run(Entrance.GUEST, "camera", "on").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "tile", "list").reply().exit);
        assertTrue(did.isEmpty(), did.toString());
    }

    @Test void 동작은_포트의_같은_기능을_부르고_이유를_그대로_전한다() {
        assertEquals(Exit.OK, run(Entrance.GUEST, "desktop", "open").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "stream", "open", "게임 PC").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "capture", "mouse", "off").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "capture", "keyboard").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "tile", "press", "fav:1").reply().exit);
        assertEquals(List.of("desktop open", "stream open 게임 PC", "capture mouse false", "capture keyboard null", "press fav:1"), did);
        refuse = "화면 없음";
        Reply r = run(Entrance.GUEST, "terminal", "open").reply();
        assertEquals(Exit.FAILED, r.exit);
        assertEquals("화면 없음", r.text);
        assertEquals(Exit.USAGE, run(Entrance.GUEST, "capture", "mouse", "maybe").reply().exit);
    }

    @Test void 종료는_예약으로_선언한다() {
        assertEquals(Command.Run.SCHEDULED, cs.parse("quit").command.run());
    }

    @Test void 카메라_켜기는_폰에서_허용해야_고른_카메라를_설정에_쓴다() {
        phone.allow = false;
        assertEquals(Exit.DENIED, run(Entrance.GUEST, "camera", "on", "back").reply().exit);
        assertTrue(did.isEmpty(), did.toString());
        assertTrue(phone.asked.get(0).contains("camera = \"back\""), phone.asked.toString());
        phone.allow = true;
        assertEquals(Exit.OK, run(Entrance.GUEST, "camera", "on", "2").reply().exit);
        assertEquals(List.of("store cameraFacing=back", "applied cameraFacing"), did);
    }

    @Test void 켜기는_끄는_값과_없는_장치를_묻기_전에_거절한다() {
        phone.allow = true;
        assertEquals(Exit.FAILED, run(Entrance.GUEST, "camera", "on", "off").reply().exit);
        assertEquals(Exit.FAILED, run(Entrance.GUEST, "mic", "on", "9").reply().exit);
        assertTrue(phone.asked.isEmpty(), phone.asked.toString());
    }

    @Test void 끄기는_허용_없이_끄는_값을_쓴다() {
        assertEquals(Exit.OK, run(Entrance.GUEST, "mic", "off").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "camera", "off").reply().exit);
        assertEquals(List.of("store micDevice=mute", "applied micDevice", "store cameraFacing=off", "applied cameraFacing"), did);
        assertTrue(phone.asked.isEmpty());
    }

    @Test void 상태는_고른_것과_쓰는_프로그램과_번호_목록() {
        stored.put(PocketopSettings.MIC_DEVICE, "7:Buds");
        String t = run(Entrance.GUEST, "mic", "status").reply().text;
        assertTrue(t.contains("* 2. Buds [7:Buds]"), t);
        assertTrue(t.contains("parecord"), t);
    }

    @Test void 설정_명령으로_카메라나_마이크를_켜는_옆길은_막는다() {
        Commands all = new Commands(c -> { SettingsCommands.add(c, settings); }, new Gate(from -> true));
        Exchange ex = new Exchange(all, phone, Entrance.GUEST);
        assertEquals(Exit.USAGE, ex.run(List.of("settings", "set", "cameraFacing", "front"), t -> { }).reply().exit);
        assertEquals(Exit.USAGE, ex.run(List.of("settings", "set", "micDevice", "builtin"), t -> { }).reply().exit);
        assertEquals(Exit.USAGE, ex.run(List.of("settings", "reset", "cameraFacing"), t -> { }).reply().exit);
        assertTrue(did.isEmpty(), did.toString());
        assertEquals(Exit.OK, ex.run(List.of("settings", "set", "cameraFacing", "off"), t -> { }).reply().exit);
        // 폰 화면(사람)은 그대로 고른다
        Exchange screen = new Exchange(all, phone, Entrance.SCREEN);
        assertEquals(Exit.OK, screen.run(List.of("settings", "set", "cameraFacing", "front"), t -> { }).reply().exit);
    }

    @Test void 켜는_쓰기를_가린다() {
        assertTrue(MediaCommands.turnsOn(PocketopSettings.CAMERA_FACING, "front"));
        assertTrue(MediaCommands.turnsOn(PocketopSettings.CAMERA_FACING, null));
        assertFalse(MediaCommands.turnsOn(PocketopSettings.CAMERA_FACING, "off"));
        assertTrue(MediaCommands.turnsOn(PocketopSettings.MIC_DEVICE, "7:Buds"));
        assertFalse(MediaCommands.turnsOn(PocketopSettings.MIC_DEVICE, "mute"));
        assertFalse(MediaCommands.turnsOn(PocketopSettings.PHONE_COLOR, "navy"));
    }

    @Test void 음량은_0에서_100과_up_down() {
        assertEquals(30, MediaCommands.level("30", 50));
        assertEquals(60, MediaCommands.level("up", 50));
        assertEquals(0, MediaCommands.level("down", 5));
        assertEquals(100, MediaCommands.level("100%", 5));
        assertThrows(Call.BadArgs.class, () -> MediaCommands.level("101", 5));
        assertEquals(Exit.OK, run(Entrance.GUEST, "audio", "volume", "up").reply().exit);
        assertEquals(List.of("volume 60"), did);
        assertEquals(Exit.USAGE, run(Entrance.GUEST, "audio", "use", "없는것").reply().exit);
    }

    @Test void 즐겨찾기_만들기는_폰_허용과_종류_검사를_지나_남은_낱말을_할_일로_받는다() {
        phone.allow = true;
        assertEquals(Exit.OK, run(Entrance.GUEST, "favourite", "add", "command", "make", "-C", "/tmp", "--name", "빌드").reply().exit);
        assertEquals(List.of("fav command 빌드 make -C /tmp"), did);
        assertTrue(phone.asked.get(0).contains("value = \"make -C /tmp\""), phone.asked.toString());
        assertEquals(Exit.USAGE, run(Entrance.GUEST, "favourite", "add", "web", "x").reply().exit);
    }

    @Test void 화면_찍기는_허용_전에_경로를_보고_셸_명령은_좁힌_경로만() {
        phone.allow = true;
        assertEquals(Exit.FAILED, run(Entrance.GUEST, "screen", "shot", "monitor", "/home/ubuntu/a.png").reply().exit);
        assertEquals(Exit.FAILED, run(Entrance.GUEST, "screen", "shot", "phone", "/sdcard/a b.png").reply().exit);
        assertEquals(Exit.FAILED, run(Entrance.GUEST, "screen", "shot", "phone", "/sdcard/../etc/a.png").reply().exit);
        assertTrue(phone.asked.isEmpty(), phone.asked.toString());
        assertEquals(Exit.OK, run(Entrance.GUEST, "screen", "shot", "phone", "/sdcard/Pictures/a.png").reply().exit);
        assertEquals(List.of("shot phone /sdcard/Pictures/a.png"), did);
        assertNull(WorkCommands.shotPathProblem("/sdcard/Pictures/Pocketop/monitor-201220-101010.png"));
        String sh = WorkCommands.shellShot(true, "/sdcard/Pictures/x.png");
        assertTrue(sh.contains("screencap -p -d \"$id\" '/sdcard/Pictures/x.png'"), sh);
        assertTrue(sh.contains("== 0)"), sh);
        assertTrue(WorkCommands.shellShot(false, "/sdcard/x.png").contains("== 1)"));
        assertThrows(IllegalArgumentException.class, () -> WorkCommands.shellShot(true, "/sdcard/x';rm -rf /;'.png"));
    }

    @Test void 서버에서는_켜기와_찍기와_파일과_명령_타일을_거절하고_나머지는_된다() {
        phone.allow = true;
        assertEquals(Exit.NOT_FROM_SERVER, run(Entrance.REMOTE, "camera", "on").reply().exit);
        assertEquals(Exit.NOT_FROM_SERVER, run(Entrance.REMOTE, "mic", "on").reply().exit);
        assertEquals(Exit.NOT_FROM_SERVER, run(Entrance.REMOTE, "screen", "shot").reply().exit);
        assertEquals(Exit.NOT_FROM_SERVER, run(Entrance.REMOTE, "wallpaper", "set", "/sdcard/a.png").reply().exit);
        assertEquals(Exit.NOT_FROM_SERVER, run(Entrance.REMOTE, "favourite", "add", "keys", "ctrl+c").reply().exit);
        assertTrue(phone.asked.isEmpty(), phone.asked.toString());
        assertTrue(did.isEmpty(), did.toString());
        assertEquals(Exit.OK, run(Entrance.REMOTE, "camera", "off").reply().exit);
        assertEquals(Exit.OK, run(Entrance.REMOTE, "tile", "list").reply().exit);
    }

    @Test void 멈출_것이_없으면_실패로_알린다() {
        assertEquals(Exit.FAILED, run(Entrance.GUEST, "job", "stop").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "job", "list").reply().exit);
    }

    @Test void 문서를_만들_때는_포트가_없어도_선언된다() {
        Commands doc = new Commands();
        ScreenPorts.add(doc, null, null);
        assertTrue(doc.all().size() >= 30, String.valueOf(doc.all().size()));
    }
}
