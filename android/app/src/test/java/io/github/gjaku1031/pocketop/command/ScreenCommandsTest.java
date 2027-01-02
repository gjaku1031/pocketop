package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.NoGuest;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.TermTheme;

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
    };

    final MonitorCommands.Port monitor = new MonitorCommands.Port() {
        private String say(String what) { did.add(what); return refuse; }
        @Override public String openDesktop() { return say("desktop open"); }
        @Override public String closeDesktop() { return say("desktop close"); }
        @Override public String openStream(String pc) { return say("stream open " + pc); }
        @Override public String closeStream() { return say("stream close"); }
        @Override public String openTerminal() { return say("terminal open"); }
        @Override public String closeTerminal() { return say("terminal close"); }
        @Override public String secondScreenOn(boolean restart) { return say("second on" + (restart ? " restart" : "")); }
        @Override public String secondScreenOff() { return say("second off"); }
        @Override public String secondScreen() { return "켜짐"; }
        @Override public String capture(boolean keyboard, Boolean on) { return say("capture " + (keyboard ? "keyboard" : "mouse") + " " + on); }
        @Override public String captureState() { return "잡기"; }
        @Override public String quit() { return say("quit"); }
        @Override public List<String[]> tiles() { return List.of(new String[]{"ubuntu", "우분투 데스크톱", "KDE", "on"}, new String[]{"fav:1", "빌드", "", "off"}); }
        @Override public String press(String id) { return say("press " + id); }
        @Override public String monitor() { return "모니터"; }
        @Override public String retryRate() { return say("monitor retry"); }
        @Override public String phoneScreen(boolean on) { return say("phone-screen " + on); }
        @Override public String phoneScreenState() { return "폰 화면"; }
    };

    List<String[]> cameras = List.of(new String[]{"front", "전면", "1"}, new String[]{"back", "후면", "0"}, new String[]{"off", "끄기", ""});
    List<String[]> mics = List.of(new String[]{"builtin", "폰", "4"}, new String[]{"7:Buds", "Buds", "19"}, new String[]{"mute", "무음", ""});

    final MediaCommands.Port media = new MediaCommands.Port() {
        @Override public List<String[]> cameras() { return cameras; }
        @Override public String cameraUser() { return null; }
        @Override public List<String[]> mics() { return mics; }
        @Override public String micUser() { return "parecord"; }
        @Override public List<String[]> outputs() { return List.of(new String[]{"auto", "자동", "on"}, new String[]{"usb", "USB", "off"}); }
        @Override public String useOutput(String key) { did.add("output " + key); return null; }
        int vol = 50;
        @Override public int volume() { return vol; }
        @Override public void setVolume(int percent) { did.add("volume " + percent); vol = percent; }
        boolean mute;
        @Override public boolean muted() { return mute; }
        @Override public void setMuted(boolean m) { did.add(m ? "mute" : "unmute"); mute = m; }
    };

    final HomeCommands.Port home = new HomeCommands.Port() {
        @Override public String addFavourite(String kind, String name, String value) { did.add("fav " + kind + " " + name + " " + value); return refuse; }
        @Override public String removeFavourite(String id) { did.add("unfav " + id); return refuse; }
        @Override public List<String[]> notices() { return List.of(); }
        @Override public int waiting() { return 1; }
        @Override public void clearNotices() { did.add("clear"); }
        @Override public String side(boolean on) { did.add("side " + on); return null; }
        @Override public String tileIcon(String tile, String guestPath) { did.add("icon " + tile + " " + guestPath); return null; }
        @Override public String open(String url) { did.add("open " + url); return null; }
    };

    final WorkCommands.Port work = new WorkCommands.Port() {
        @Override public String running() { return ""; }
        @Override public String stop() { return null; }
        @Override public String wine() { return "Wine"; }
        @Override public String shot(String screen, String guestPath) { did.add("shot " + screen + " " + guestPath); return "찍음"; }
    };

    final InputCommands.Port input = new InputCommands.Port() {
        @Override public String keys(int[] codes, boolean real) { did.add((real ? "real " : "keys ") + java.util.Arrays.toString(codes)); return refuse; }
        @Override public String click(int x, int y, String button) { did.add("click " + x + " " + y + " " + button); return refuse; }
    };
    /** 가짜 진단 낱말의 답 */
    String debugAnswer = "가짜 답";
    final DebugCommands.Port debugPort = (area, rest) -> { did.add("debug " + area + " [" + rest + "]"); return debugAnswer; };

    long clock = 0;
    final Commands cs = new Commands(c -> ScreenPorts.add(c, new ScreenPorts(monitor, media, home, work, input, debugPort), settings), new Gate(from -> developer, () -> clock));

    /** 부를 때마다 시계를 한 창만큼 밀어 되풀이 한도에 걸리지 않게 (한도 시험만 끈다) */
    boolean tick = true;

    Exchange.Result run(Entrance from, String... argv) { if (tick) clock += ScreenTakeLimit.WINDOW_MS; return new Exchange(cs, phone, from).run(List.of(argv), t -> { }); }

    @Test void 우분투가_데스크탑을_내리지_못하면_껐다고_답하지_않는다() {
        Guest was = Guest.get();
        boolean[] stays = {true};
        Guest.use(new NoGuest() {
            @Override public void closeDesktop() throws java.io.IOException {
                did.add("wait");
                if (stays[0]) throw new java.io.IOException("systemctl is still running");
            }
        });
        try {
            Exchange.Result r = run(Entrance.ADB, "desktop", "close");
            assertEquals(Exit.FAILED, r.reply().exit, r.reply().text);
            stays[0] = false;
            assertFalse(run(Entrance.ADB, "desktop", "close").reply().error);
            assertEquals(List.of("desktop close", "wait", "desktop close", "wait"), did);
            refuse = "화면 없음";
            did.clear();
            run(Entrance.ADB, "desktop", "close");
            assertEquals(List.of("desktop close"), did, "끄라고 하지 못했으면 기다리지 않는다");
        } finally { Guest.use(was); }
    }

    @Test void 등급은_읽기가_늘_켜기와_만들기와_찍기가_폰_허용_나머지는_개발자_옵션() {
        List<String> always = List.of("capture status", "second-screen status", "tile list", "monitor status", "camera status", "mic status", "audio status",
                "notices list", "open", "job list", "wine status", "phone-screen on", "phone-screen status");
        List<String> phoneGrade = List.of("camera on", "mic on", "favourite add", "screen shot");
        for (Command c : cs.all()) {
            Grade want = always.contains(c.cli()) ? Grade.ALWAYS : phoneGrade.contains(c.cli()) ? Grade.PHONE : Grade.DEVELOPER;
            assertEquals(want, c.grade(), c.cli());
        }
        for (String n : always) assertNotNull(cs.parse(n).command, n);
    }

    @Test void 폰_화면은_개발자_옵션으로_끄고_켜기는_늘_된다() {
        Reply r = run(Entrance.GUEST, "phone-screen", "off").reply();
        assertEquals(Exit.OK, r.exit, r.text);
        assertEquals("폰 화면", r.text);
        developer = false;
        assertNotEquals(Exit.OK, run(Entrance.GUEST, "phone-screen", "off").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "phone-screen", "on").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "phone-screen", "status").reply().exit);
        assertEquals(List.of("phone-screen false", "phone-screen true"), did);
        developer = true;
        refuse = "연결된 모니터 없음";
        r = run(Entrance.GUEST, "phone-screen", "off").reply();
        assertNotEquals(Exit.OK, r.exit);
        assertTrue(r.text.contains("연결된 모니터 없음"), r.text);
    }

    @Test void 입력_넣기는_개발자_옵션이고_기본은_앱_입구로_묻지_않는다() {
        Reply r = run(Entrance.GUEST, "input", "key", "Enter").reply();
        assertEquals(Exit.OK, r.exit, r.text);
        assertEquals(Exit.OK, run(Entrance.GUEST, "input", "combo", "ctrl+space").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "input", "combo", "ctrl", "alt", "t").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "input", "click", "10", "20", "right").reply().exit);
        assertEquals(List.of("keys [66]", "keys [113, 62]", "keys [113, 57, 48]", "click 10 20 right"), did);
        assertTrue(phone.asked.isEmpty(), "기본 길은 폰에 묻지 않는다: " + phone.asked);
        developer = false;
        assertEquals(Exit.DEVELOPER_OFF, run(Entrance.GUEST, "input", "key", "a").reply().exit);
    }

    @Test void 입력_넣기의_real_은_폰_허용을_받고_창에_키를_보인다() {
        phone.allow = false;
        Reply r = run(Entrance.GUEST, "input", "combo", "ctrl+c", "--real").reply();
        assertEquals(Exit.DENIED, r.exit, r.text);
        assertTrue(did.isEmpty(), "거절하면 넣지 않는다");
        assertTrue(phone.asked.get(0).contains("ctrl+c") && phone.asked.get(0).contains("앞에 있는 앱"), phone.asked.toString());
        phone.allow = true;
        assertEquals(Exit.OK, run(Entrance.GUEST, "input", "key", "a", "--real").reply().exit);
        assertEquals(List.of("real [29]"), did);
    }

    @Test void 입력_넣기는_키보드_키만_받고_폰의_키와_모르는_이름은_묻기_전에_거절한다() {
        phone.allow = true;
        for (String[] argv : new String[][]{{"input", "key", "home_button"}, {"input", "key", "power"}, {"input", "key", "back"}, {"input", "key", "volume_up"},
                {"input", "key", "ctrl+c"}, {"input", "combo", "a+b+c+d+e+f+g"}, {"input", "combo", "a+a"}, {"input", "key", "26"}, {"input", "combo", "3; reboot"},
                {"input", "click", "-1", "5"}, {"input", "click", "5", "99999"}, {"input", "click", "5", "5", "side"}}) {
            Reply r = run(Entrance.GUEST, argv).reply();
            assertTrue(r.error, String.join(" ", argv) + " → " + r.text);
        }
        assertTrue(did.isEmpty(), did.toString());
        assertTrue(phone.asked.isEmpty(), phone.asked.toString());
        // 폰의 키(홈 3·뒤로 4·전원 26·볼륨 24/25·앱 전환 187)는 표에 없다
        for (int phoneKey : new int[]{3, 4, 24, 25, 26, 82, 187}) assertFalse(InputCommands.KEYS.containsValue(phoneKey), String.valueOf(phoneKey));
        assertEquals("input keyboard keyevent 66", InputCommands.shellLine(new int[]{66}));
        assertEquals("input keyboard keycombination 113 31", InputCommands.shellLine(new int[]{113, 31}));
        assertThrows(IllegalArgumentException.class, () -> InputCommands.shellLine(new int[]{3}));
    }

    @Test void input_move_는_누르지_않고_옮기기만_한다() {
        assertEquals(Exit.OK, run(Entrance.GUEST, "input", "move", "5", "6").reply().exit);
        assertEquals(List.of("click 5 6 "), did, "버튼이 빈 글이면 옮기기만");
        assertTrue(run(Entrance.GUEST, "input", "move", "5").reply().error);
        assertTrue(run(Entrance.GUEST, "input", "move", "-1", "6").reply().error);
    }

    @Test void debug_는_adb_입구에서만_개발자_옵션으로_돈다() {
        Reply r = run(Entrance.ADB, "debug", "pace", "raw", "30", "8").reply();
        assertEquals(Exit.OK, r.exit, r.text);
        assertEquals("가짜 답", r.text);
        assertEquals(List.of("debug pace [raw 30 8]"), did, "낱말 뒤 글은 그대로 넘긴다");
        did.clear();
        assertEquals(Exit.NOT_A_COMMAND, run(Entrance.GUEST, "debug", "crash", "native").reply().exit, "게스트(우분투의 프로그램)는 부르지 못한다");
        assertEquals(Exit.NOT_FROM_SERVER, run(Entrance.REMOTE, "debug", "crash", "native").reply().exit);
        assertTrue(did.isEmpty(), did.toString());
        developer = false;
        assertEquals(Exit.DEVELOPER_OFF, run(Entrance.ADB, "debug", "notice").reply().exit);
        assertTrue(did.isEmpty());
    }

    @Test void debug_는_목록의_낱말만_받고_못_했다는_답은_실패로_돌려준다() {
        assertTrue(run(Entrance.ADB, "debug", "app", "ubuntu").reply().error, "모니터 앱 열기는 desktop open·stream open 으로 옮겼다");
        assertTrue(run(Entrance.ADB, "debug", "click", "1", "2").reply().error, "누르기는 input click 으로 옮겼다");
        assertTrue(did.isEmpty());
        debugAnswer = "실패: 모니터 화면 없음";
        Reply r = run(Entrance.ADB, "debug", "monitor").reply();
        assertEquals(Exit.FAILED, r.exit);
        assertEquals("모니터 화면 없음", r.text);
        debugAnswer = "쓰는 법: mouse circle [초]";
        assertEquals(Exit.FAILED, run(Entrance.ADB, "debug", "mouse", "circle", "x").reply().exit);
        debugAnswer = DebugCommands.NO_SCREEN;
        assertEquals(Exit.FAILED, run(Entrance.ADB, "debug", "keyboard").reply().exit);
    }

    @Test void 도움말은_adb_에서만_debug_를_보인다() {
        TestCatalog t = new TestCatalog();
        t.developer = true;
        assertFalse(t.run(Entrance.GUEST, "help").reply().text.contains("debug <area>"));
        String adb = t.run(Entrance.ADB, "help").reply().text;
        assertTrue(adb.contains("debug <area> [words]"), adb);
    }

    @Test void 진짜_길에는_meta_를_묻기_전에_거절한다() {
        // 안드로이드의 시스템 단축키(Meta+H 홈 등)가 될 수 있다 (리뷰 cmd-input 권고 3). 기본 길(데스크톱의 ⌘ 조합)은 된다
        phone.allow = true;
        for (String[] argv : new String[][]{{"input", "combo", "meta+h", "--real"}, {"input", "key", "rmeta", "--real"}}) {
            Reply r = run(Entrance.GUEST, argv).reply();
            assertTrue(r.error, String.join(" ", argv) + " → " + r.text);
        }
        assertTrue(phone.asked.isEmpty(), phone.asked.toString());
        assertTrue(did.isEmpty(), did.toString());
        assertEquals(Exit.OK, run(Entrance.GUEST, "input", "combo", "meta+e").reply().exit);
        assertEquals(List.of("keys [117, 33]"), did);
    }

    @Test void 입력_넣기는_서버에서_안_된다() {
        for (String[] argv : new String[][]{{"input", "key", "a"}, {"input", "combo", "ctrl+c"}, {"input", "click", "1", "1"}})
            assertEquals(Exit.NOT_FROM_SERVER, run(Entrance.REMOTE, argv).reply().exit, String.join(" ", argv));
        assertTrue(did.isEmpty());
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
        assertTrue(phone.asked.get(0).contains("camera = \"후면\" [\"back\"]"), phone.asked.toString());
        phone.allow = true;
        assertEquals(Exit.OK, run(Entrance.GUEST, "camera", "on", "2").reply().exit);
        assertEquals(List.of("store cameraFacing=back", "applied cameraFacing"), did);
    }

    /** 허용을 기다리는 동안 목록이 바뀌는 까닭마다: 번호가 다른 장치를 가리킴·빠짐·같은 열쇠의 다른 장치 */
    @Test void 허용한_바로_그_장치가_아니면_켜지_않는다() {
        phone.allow = true;
        for (String arg : new String[]{"2", "usb"}) {
            for (List<String[]> later : List.of(
                    List.of(new String[]{"front", "전면", "1"}, new String[]{"back", "후면", "0"}, new String[]{"off", "끄기", ""}),
                    List.of(new String[]{"front", "전면", "1"}, new String[]{"usb", "USB 카메라", "101"}, new String[]{"off", "끄기", ""}))) {
                cameras = List.of(new String[]{"front", "전면", "1"}, new String[]{"usb", "USB 카메라", "100"}, new String[]{"off", "끄기", ""});
                phone.whileApproving = () -> cameras = later;
                Reply r = run(Entrance.GUEST, "camera", "on", arg).reply();
                assertEquals(Exit.FAILED, r.exit, r.text);
                assertTrue(r.text.contains("usb"), r.text);
            }
        }
        phone.whileApproving = () -> mics = List.of(new String[]{"builtin", "폰", "4"}, new String[]{"mute", "무음", ""});
        assertEquals(Exit.FAILED, run(Entrance.GUEST, "mic", "on", "7:Buds").reply().exit);
        assertTrue(did.isEmpty(), did.toString());
    }

    @Test void 허용한_장치가_목록에서_자리만_옮겼으면_그_장치를_켠다() {
        phone.allow = true;
        phone.whileApproving = () -> mics = List.of(new String[]{"builtin", "폰", "4"}, new String[]{"3:새것", "새것", "20"}, new String[]{"7:Buds", "Buds", "19"}, new String[]{"mute", "무음", ""});
        assertEquals(Exit.OK, run(Entrance.GUEST, "mic", "on", "2").reply().exit);
        assertTrue(phone.asked.get(0).contains("\"Buds\" [\"7:Buds\"]"), phone.asked.toString());
        assertEquals(List.of("store micDevice=7:Buds", "applied micDevice"), did);
    }

    @Test void 기본_장치도_목록에_없으면_묻지_않는다() {
        phone.allow = true;
        cameras = List.<String[]>of(new String[]{"off", "끄기", ""});
        Reply r = run(Entrance.GUEST, "camera", "on").reply();
        assertEquals(Exit.FAILED, r.exit);
        assertTrue(r.text.contains("front"), r.text);
        assertTrue(phone.asked.isEmpty(), phone.asked.toString());
    }

    @Test void 장치_이름의_줄바꿈은_허용_창에서_보이는_꼴이_된다() {
        phone.allow = true;
        mics = List.of(new String[]{"7:a\n\nb", "a\n\nb", "19"}, new String[]{"mute", "무음", ""});
        assertEquals(Exit.OK, run(Entrance.GUEST, "mic", "on", "1").reply().exit);
        assertTrue(phone.asked.get(0).contains("\"a\\n\\nb\""), phone.asked.toString());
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
        assertTrue(did.isEmpty(), did.toString());
        assertTrue(phone.asked.isEmpty(), "켜는 명령이 따로 있는 열쇠는 허용 창도 띄우지 않는다");
        assertEquals(Exit.OK, ex.run(List.of("settings", "set", "cameraFacing", "off"), t -> { }).reply().exit);
        // 폰 화면(사람)은 그대로 고른다
        Exchange screen = new Exchange(all, phone, Entrance.SCREEN);
        assertEquals(Exit.OK, screen.run(List.of("settings", "set", "cameraFacing", "front"), t -> { }).reply().exit);
    }

    @Test void 되돌리기는_꺼진_카메라와_마이크를_켜지_않고_답에_적는다() {
        Commands all = new Commands(c -> { SettingsCommands.add(c, settings); }, new Gate(from -> true));
        stored.put(PocketopSettings.CAMERA_FACING, "off");
        stored.put(PocketopSettings.MIC_DEVICE, "mute");
        stored.put(PocketopSettings.PHONE_COLOR, "black");
        Reply r = new Exchange(all, phone, Entrance.GUEST).run(List.of("settings", "reset", "cameraFacing"), t -> { }).reply();
        assertEquals(Exit.OK, r.exit);
        assertTrue(r.text.contains("cameraFacing"), r.text);
        assertEquals("off", stored.get(PocketopSettings.CAMERA_FACING));
        phone.allow = true;
        r = new Exchange(all, phone, Entrance.GUEST).run(List.of("settings", "reset-all"), t -> { }).reply();
        assertEquals(Exit.OK, r.exit);
        assertEquals("off", stored.get(PocketopSettings.CAMERA_FACING), "reset-all (명령) 뒤에도 꺼진 채");
        assertEquals("mute", stored.get(PocketopSettings.MIC_DEVICE));
        assertNull(stored.get(PocketopSettings.PHONE_COLOR), "다른 열쇠는 되돌린다");
        assertTrue(r.text.contains("cameraFacing, micDevice"), r.text);
        // 켜져 있던 것을 되돌리는 것(켜짐 → 기본 켜짐)은 그대로
        stored.put(PocketopSettings.CAMERA_FACING, "back");
        assertEquals(Exit.OK, new Exchange(all, phone, Entrance.GUEST).run(List.of("settings", "reset", "cameraFacing"), t -> { }).reply().exit);
        assertNull(stored.get(PocketopSettings.CAMERA_FACING));
        // 폰 화면의 되돌리기는 사람이 한 것이라 그대로 지운다
        stored.put(PocketopSettings.MIC_DEVICE, "mute");
        assertEquals(Exit.OK, new Exchange(all, phone, Entrance.SCREEN).run(List.of("settings", "reset", "micDevice"), t -> { }).reply().exit);
        assertNull(stored.get(PocketopSettings.MIC_DEVICE));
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

    @Test void 음소거와_풀기는_음량을_바꾸지_않는다() {
        assertEquals(Boolean.TRUE, MediaCommands.mute(" MUTE "));
        assertEquals(Boolean.FALSE, MediaCommands.mute("unmute"));
        assertNull(MediaCommands.mute("up"));
        assertEquals(Exit.OK, run(Entrance.GUEST, "audio", "volume", "mute").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "audio", "volume", "unmute").reply().exit);
        assertEquals(List.of("mute", "unmute"), did);
        assertEquals(Exit.USAGE, run(Entrance.GUEST, "audio", "volume", "loud").reply().exit);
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
        String dir = WorkCommands.SHOT_DIR;
        for (String bad : List.of("/home/ubuntu/a.png", "/sdcard/a.png", "/sdcard/Pictures/a.png", dir + "a b.png", dir + "../a.png", dir + "x/a.png",
                dir + ".a.png", dir + "a.jpg", "/sdcard/Android/data/com.example/a.png"))
            assertEquals(Exit.FAILED, run(Entrance.GUEST, "screen", "shot", "phone", bad).reply().exit, bad);
        assertTrue(phone.asked.isEmpty(), phone.asked.toString());
        assertEquals(Exit.OK, run(Entrance.GUEST, "screen", "shot", "phone", dir + "a.png").reply().exit);
        assertEquals(List.of("shot phone " + dir + "a.png"), did);
        assertTrue(phone.asked.get(0).contains("Pocketop"), "허용 창에 그대로 찍힌다는 경고: " + phone.asked);
        assertNull(WorkCommands.shotPathProblem(dir + "monitor-201220-101010.png"));
        String sh = WorkCommands.shellShot(true, dir + "x.png");
        assertTrue(sh.contains("screencap -p -d \"$id\" '" + dir + "x.png'"), sh);
        assertTrue(sh.contains("touch '" + dir + ".nomedia'"), "갤러리에 잡히지 않게: " + sh);
        assertTrue(sh.contains("== 0)"), sh);
        assertTrue(WorkCommands.shellShot(false, dir + "x.png").contains("== 1)"));
        assertThrows(IllegalArgumentException.class, () -> WorkCommands.shellShot(true, dir + "x';rm -rf /;'.png"));
    }

    @Test void 카메라_마이크_켜기의_허용_창은_끌_때까지_모든_프로그램이_쓴다고_알린다() {
        phone.allow = true;
        assertEquals(Exit.OK, run(Entrance.GUEST, "camera", "on").reply().exit);
        assertTrue(phone.asked.get(0).contains("front"), phone.asked.toString());
        assertTrue(phone.asked.get(0).contains("camera off"), phone.asked.toString());
    }

    @Test void 서버에서는_허용_목록의_명령만_되고_나머지는_허용_창_전에_거절한다() {
        phone.allow = true;
        for (String[] argv : new String[][]{{"camera", "on"}, {"mic", "on"}, {"screen", "shot"}, {"tile", "icon", "fav:1", "/sdcard/a.png"},
                {"favourite", "add", "keys", "ctrl+c"}, {"tile", "press", "fav:1"}, {"notices", "list"}, {"notices", "clear"}, {"open", "https://example.com"},
                {"desktop", "close"}, {"terminal", "open"}, {"capture", "mouse", "off"}, {"quit"}, {"favourite", "remove", "fav:1"}})
            assertEquals(Exit.NOT_FROM_SERVER, run(Entrance.REMOTE, argv).reply().exit, String.join(" ", argv));
        assertTrue(phone.asked.isEmpty(), phone.asked.toString());
        assertTrue(did.isEmpty(), did.toString());
        assertEquals(Exit.OK, run(Entrance.REMOTE, "camera", "off").reply().exit);
        assertEquals(Exit.OK, run(Entrance.REMOTE, "tile", "list").reply().exit);
        assertEquals(Exit.OK, run(Entrance.REMOTE, "desktop", "open").reply().exit);
        // 우분투에서는 그대로 된다
        assertEquals(Exit.OK, run(Entrance.GUEST, "notices", "list").reply().exit);
    }

    @Test void 화면을_빼앗는_명령은_입구마다_되풀이_한도가_있다() {
        tick = false;
        for (int i = 0; i < ScreenTakeLimit.MAX; i++) assertEquals(Exit.OK, run(Entrance.GUEST, "terminal", "open").reply().exit, "번째 " + i);
        Reply r = run(Entrance.GUEST, "desktop", "open").reply();
        assertEquals(Exit.TOO_OFTEN, r.exit, "한도는 화면을 빼앗는 명령끼리 같이 센다");
        assertEquals(Exit.OK, run(Entrance.GUEST, "tile", "list").reply().exit, "읽기는 세지 않는다");
        assertEquals(Exit.OK, run(Entrance.ADB, "terminal", "open").reply().exit, "다른 입구는 따로 센다");
        clock += ScreenTakeLimit.PAUSE_MS;
        assertEquals(Exit.OK, run(Entrance.GUEST, "terminal", "open").reply().exit, "쉰 뒤에는 다시");
        for (String n : ScreenPorts.TAKES_SCREEN) assertTrue(cs.parse(n).command.isTakingScreen(), n);
        // 폰 화면에서 사람이 누른 것은 세지 않는다
        for (int i = 0; i < ScreenTakeLimit.MAX * 2; i++) assertEquals(Exit.OK, run(Entrance.SCREEN, "terminal", "open").reply().exit);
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

    @Test void 둘째_화면을_켜고_끄고_본다() {
        assertEquals(Exit.OK, run(Entrance.GUEST, "second-screen", "on").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "second-screen", "on", "--restart").reply().exit);
        assertEquals(Exit.OK, run(Entrance.GUEST, "second-screen", "off").reply().exit);
        assertEquals(List.of("second on", "second on restart", "second off"), did);
        assertEquals("켜짐", run(Entrance.GUEST, "second-screen", "status").reply().text);
        refuse = "데스크톱 없음";
        assertEquals("데스크톱 없음", run(Entrance.GUEST, "second-screen", "on").reply().text);
    }
}
