package io.github.gjaku1031.pocketop;

import android.util.Log;

import io.github.gjaku1031.pocketop.DebugCommands.Word;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.extension.ExtensionSetting;
import io.github.gjaku1031.pocketop.extension.ExtensionSettings.Shown;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.BackupRunner;
import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.gui.GuiCommands;
import io.github.gjaku1031.pocketop.input.MouseCircle;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.function.BiFunction;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 디버그 명령의 해석 (#483): 처리기({@link Word})를 만드는 곳. 받은 글을 읽어 주인의 일을 부르고 답 글을 만든다 —
 * 명령 이름·답 글은 tools/debug 스크립트와 docs/DEBUGGING.md 가 쓰니 바꾸지 않는다. 주인의 일은 함수로 받아 안드로이드 없이 시험한다
 * (DebugCommandsTest). 붙이기는 주인이 한다 (PocketopDebugWords·PhoneScreen).
 */
@NotShown("디버그 인텐트의 답과 로그")
final class DebugWords {
    private DebugWords() { }

    /** 메인 스레드에서 나중에 (누르고 떼기 사이) */
    interface Delay { void post(Runnable r, long delayMs); }

    /** 모니터 좌표 (x, y) 에 무엇을 한다 */
    interface Point { void at(int x, int y); }

    /** gui mouse 가 부르는 Pocketop 의 마우스 재기 (#187·#233·#256) */
    interface MouseMeasure {
        /** 진짜 마우스가 들어오는 입구로 원 그리기 시작 (돌던 것은 바꾼다, #187). 마우스 잡기가 켜져 있어 커서를 보이면 true */
        boolean circle(MouseCircle c);
        /** 원 그리기를 멈춘다. 돌고 있었으면 true */
        boolean stop();
        /** 마우스 지연을 waitSeconds 초 뒤부터 seconds 초 동안 잰다 (#233). 답 */
        String lag(int seconds, int waitSeconds);
        /** 잡은 마우스를 박자에 묶지 않고 받을지 (#233). 답 */
        String unbuffered(boolean on);
        /** 커서 레이어의 표시 시각을 받는 길 (#256): stats·sparse·swap. 답 */
        String probe(String way);
    }

    /** mouse 키가 부르는 진짜 마우스 입구 (#247·#314) */
    interface MouseEntry {
        /** 넣을 수 없는 까닭 (모니터 화면 없음·마우스 잡기 꺼짐, #247). 넣을 수 있으면 null */
        String blocked();
        /** 커서를 모니터 좌표 (x, y) 로 */
        void move(int x, int y);
    }

    /** gui extension 이 부르는 폰 화면의 일: 누르고 바꾸는 것은 화면에서 한 것과 같은 길이다 (#40) */
    interface ExtensionPocketop {
        /** 지금 홈에 그린, 확장이 붙인 타일 */
        List<TileGrid.Tile> tiles();
        void press(TileGrid.Tile t);
        List<Shown> settings();
        /** 그 설정 줄을 누른다 */
        void press(Shown s);
        /** 값을 바꾼다. apply 도 돈다 */
        void change(Shown s, Object to);
    }

    /** 낱말 뒤 글의 첫 낱말, 없으면 orElse */
    private static String first(String rest, String orElse) { return rest.isEmpty() ? orElse : rest.split("\\s+")[0]; }

    /** 첫 낱말 뒤의 글 (띄어쓰기째) */
    private static String afterFirst(String rest) { return rest.isEmpty() ? "" : rest.substring(rest.split("\\s+")[0].length()).trim(); }

    // ================= 키 =================
    /** guicmd: 컴포지터 명령 하나. 연결 전이면 GuiClient 가 쥐었다가 보낸다 */
    static Word guicmd(GuiCommands gui) {
        return c -> gui.cmd(c) ? "보냄 (결과는 files/gui/cmd.log)" : "연결되면 보냄 (결과는 files/gui/cmd.log)";
    }

    /** moon: {@link MoonlightStream#debug}. 화면에 PIN 안내·영상이 보여야 하는 명령은 모니터 앱부터 문라이트로 */
    static Word moon(java.util.function.BooleanSupplier on, Supplier<MonitorApp> app, Consumer<MonitorApp> open, Function<String, String> moon) {
        return c -> {
            if (!on.getAsBoolean()) return "실패: 게임 스트리밍이 꺼져 있다 (" + FEATURE_USAGE + ")";
            if (MoonlightStream.opensMonitorApp(c) && app.get() != MonitorApp.MOONLIGHT) open.accept(MonitorApp.MOONLIGHT);
            return moon.apply(c);
        };
    }

    static final String FEATURE_USAGE = "feature game-streaming [on|off|erase]";

    /** feature: 앱에 실려 나오는 확장을 깔고 지운다 (#41). 마켓의 단추와 같은 길이다. erase 는 '같이 지우기'. 인자가 없으면 지금 상태 */
    static Word feature(io.github.gjaku1031.pocketop.extension.AppFeatures features) {
        return c -> {
            String[] a = c.trim().split("\\s+");
            io.github.gjaku1031.pocketop.extension.AppFeatures.Feature f = io.github.gjaku1031.pocketop.extension.AppFeatures.Feature.of(a[0]);
            if (f == null || a.length > 2) return "쓰는 법: " + FEATURE_USAGE;
            List<String> users = List.of();
            switch (a.length == 1 ? "" : a[1]) {
                case "": break;
                case "on": features.install(f); break;
                case "off": users = features.remove(f, false); break;
                case "erase": users = features.remove(f, true); break;
                default: return "쓰는 법: " + FEATURE_USAGE;
            }
            return f.id + ": " + (features.on(f) ? "켜짐" : "꺼짐") + (users.isEmpty() ? "" : " — 쓰는 확장이 있어 지우지 않음: " + String.join(", ", users));
        };
    }

    static final String MOUSE_USAGE = "move X Y";

    /**
     * mouse 키 (#247·#314): {@code move X Y} — 진짜 마우스 입구로 Pocketop 커서를 모니터 좌표로 옮긴다. 데스크탑이면 게스트가 커서 아래에
     * 맞춰 바꾸는 커서 그림을 Pocketop 커서 자리에서 본다 (데스크탑 커서 진단). 누르기는 {@code gui click} (컴포지터로 바로).
     * 문라이트에서는 받지 않는다: 이동량이 PC 로 간다
     */
    static Word mouseInput(Supplier<MonitorApp> app, MouseEntry entry) {
        return c -> {
            String[] a = c.split("\\s+");
            if (!a[0].equals("move")) return "모르는 명령: " + a[0] + " (" + MOUSE_USAGE + ")";
            int x, y;
            try { x = num(a, 1); y = num(a, 2); }
            catch (NumberFormatException | ArrayIndexOutOfBoundsException e) { return "쓰는 법: " + MOUSE_USAGE; }
            if (x < 0 || y < 0) return "모르는 값: " + x + "," + y + " — 모니터 좌표는 0 이상 (" + MOUSE_USAGE + ")";
            if (a.length > 3) return "모르는 값: " + a[3] + " — 옮기기에는 수식키·버튼이 없다 (" + MOUSE_USAGE + ")";
            if (app.get() == MonitorApp.MOONLIGHT) return "실패: 문라이트 중 (이동량이 PC 로 간다)";
            String blocked = entry.blocked();
            if (blocked != null) return blocked;
            entry.move(x, y);
            return "넣음: 옮기기 " + x + "," + y;
        };
    }

    // ================= gui 낱말: 모니터 앱·Pocketop =================
    /** app ubuntu|moonlight: 옛 이름 terminal·browser 는 데스크탑 (ADR-0031 결정 1). 모르는 이름은 열지 않는다 */
    static Word app(Consumer<MonitorApp> open) {
        return rest -> {
            String name = first(rest, null);
            MonitorApp app = MonitorApp.of(name);
            if (app == null) return "모르는 값: " + (name != null ? name : "(이름 없음)") + " — ubuntu|moonlight (열지 않음)";
            open.accept(app);
            return "모니터 앱 " + app.id;
        };
    }

    static Word quit(Runnable quitDesktop) {
        return rest -> { quitDesktop.run(); return "데스크탑 끔"; };
    }

    /** pocketopquit: 종료 타일의 시험용 길 (#496). quit = Pocketop 끄기 (무선 디버깅은 그대로), 막았으면 그 까닭 */
    static Word pocketopQuit(Supplier<String> quit) {
        return rest -> {
            String blocked = quit.get();
            return blocked == null ? "끄는 중 (무선 디버깅은 그대로, 진행은 로그 PocketopQuit)" : "막음: " + blocked;
        };
    }

    /**
     * wireless [다시 켤 초 1~60]: 무선 디버깅 타일을 누른 것 (#499). toggle = 뒤집은 뒤 상태 또는 못 바꾼 까닭.
     * 끄면 VM 의 adb 도 끊긴다: 초를 주면 backOnAfter 가 그만큼 뒤에 다시 켠다.
     * 값이 1~60 정수가 아니면 누르지 않고 쓰는 법을 답한다 (#528: 끄기만 하고 되돌리지 못하는 일을 막는다)
     */
    static Word wireless(Supplier<String> toggle, IntConsumer backOnAfter) {
        return rest -> {
            int back = rest.isEmpty() ? 0 : backSeconds(first(rest, ""));
            if (back < 0) return "쓰는 법: wireless [다시 켤 초 1~60]";
            String r = toggle.get();
            if (back == 0 || !r.equals(PocketopActivity.WIRELESS_OFF)) return r;
            backOnAfter.accept(back);
            return r + " (" + back + "초 뒤 다시 켬)";
        };
    }

    /** gui wireless 의 다시 켤 초: 1~60 정수면 그 값, 아니면 -1 (잘못된 값) */
    static int backSeconds(String s) {
        try {
            int n = Integer.parseInt(s.trim());
            return n >= 1 && n <= 60 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** export &lt;비밀번호&gt;: start = 시작했으면 null, 못 하면 그 까닭. 비밀번호는 답 줄에 남지 않는다 (답 줄은 첫 낱말만) */
    static Word export(Function<char[], String> start) {
        return rest -> {
            if (rest.isEmpty()) return "쓰는 법: export <비밀번호>";
            String refused = start.apply(rest.toCharArray());
            return refused == null ? "내보내기 시작 (진행은 로그 Pocketop 의 export 줄)" : "실패: " + refused;
        };
    }

    /** restoretest &lt;비밀번호&gt;: 마지막으로 내보낸 파일을 풀어 보기 (바꾸지 않음). start 의 답 그대로 */
    static Word restoreTest(Function<char[], String> start) {
        return rest -> rest.isEmpty() ? "쓰는 법: restoretest <비밀번호>" : start.apply(rest.toCharArray());
    }

    /**
     * 우분투 설치를 adb 로 (#230):
     * guest status | base | refresh | desktop | reinstall [wipe] | cancel | free <MB>|off. 빈 값 = status
     */
    static Word guest(Function<String, String> guest) {
        return rest -> guest.apply(rest.isEmpty() ? "status" : rest);
    }

    // ================= gui 낱말: 데스크탑 입력 (컴포지터로 바로, 한글 조합·클릭 전 확정을 거치지 않는다) =================
    static Word move(GuiCommands gui) {
        return rest -> {
            String[] a = rest.split("\\s+");
            try { return sent(gui.move(num(a, 0), num(a, 1))); }
            catch (NumberFormatException | ArrayIndexOutOfBoundsException e) { return "쓰는 법: move X Y"; }
        };
    }

    /** click·rclick X Y: Pocketop 커서를 그 자리에 보이고(point, 모니터에서 어디를 눌렀는지 보이게) 옮기고 누르고 뗀다 */
    static Word click(boolean right, GuiCommands gui, Point point, Delay later) {
        String usage = (right ? "rclick" : "click") + " X Y";
        int btn = right ? GuiClient.BTN_RIGHT : GuiClient.BTN_LEFT;
        return rest -> {
            String[] a = rest.split("\\s+");
            int x, y;
            try { x = num(a, 0); y = num(a, 1); }
            catch (NumberFormatException | ArrayIndexOutOfBoundsException e) { return "쓰는 법: " + usage; }
            point.at(x, y);
            // 옮기기가 버려졌으면(연결 없음) 누르기·떼기를 잡지 않는다: 그새 연결되면 엉뚱한 자리를 누른다
            if (!gui.move(x, y)) return sent(false);
            later.post(() -> gui.button(btn, true), 60);
            later.post(() -> gui.button(btn, false), 140);
            return sent(true);
        };
    }

    static Word key(GuiCommands gui, Delay later) {
        return rest -> {
            int k;
            try { k = Integer.parseInt(rest.split("\\s+")[0]); }
            catch (NumberFormatException e) { return "쓰는 법: key <evdev>"; }
            if (!gui.key(k, true)) return sent(false);
            later.post(() -> gui.key(k, false), 60);
            return sent(true);
        };
    }

    /** combo 29 57 = Ctrl+Space (스캔코드, 누르고 거꾸로 뗀다) */
    static Word combo(GuiCommands gui, Delay later) {
        return rest -> {
            String usage = "쓰는 법: combo <evdev> <evdev> …";
            if (rest.isEmpty()) return usage;
            String[] a = rest.split("\\s+");
            int[] cs = new int[a.length];
            try { for (int j = 0; j < a.length; j++) cs[j] = Integer.parseInt(a[j]); }
            catch (NumberFormatException e) { return usage; }
            // 눌린 데까지만 뗀다 (중간에 연결이 끊기면 나머지는 누르지 않는다)
            int pressed = 0;
            while (pressed < cs.length && gui.key(cs[pressed], true)) pressed++;
            if (pressed == 0) return sent(false);
            int n = pressed;
            later.post(() -> { for (int j = n - 1; j >= 0; j--) gui.key(cs[j], false); }, 80);
            return n == cs.length ? sent(true) : "실패: " + n + "/" + cs.length + " 개만 누름 (컴포지터 연결이 끊김)";
        };
    }

    /** 입력은 연결이 없으면 GuiClient 가 버린다 (늦게 들어가면 엉뚱한 곳을 누른다) */
    private static String sent(boolean ok) { return ok ? "보냄" : "버림: 컴포지터에 연결 안 됨 (데스크탑을 띄운 뒤 다시)"; }

    private static int num(String[] a, int i) { return Integer.parseInt(a[i]); }

    // ================= gui mouse: 마우스 재기 =================
    /** 마우스 지연 재기의 기본·최대 시간과 가장 긴 기다림 (초) */
    static final int LAG_SECONDS = 10, LAG_MAX_SECONDS = 120, LAG_MAX_WAIT = 60;

    private static final String GUI_MOUSE_USAGE = "mouse circle [초] [반지름px] [초당 바퀴] | mouse stop | mouse lag [초] [기다림초]"
            + " | mouse unbuffered on|off | mouse probe stats|sparse|swap";

    /**
     * mouse circle [초] [반지름px] [초당 바퀴] | mouse stop (#187): "마우스를 움직일 때" 측정을 사람 없이.
     * 끝나면 저절로 멈추고, 그 사이 진짜 마우스가 움직이면 멈춘다. 버튼·휠은 건드리지 않는다.
     * mouse lag [초] [기다림초] | mouse unbuffered on|off (#233): 마우스 지연 재기와, 견줘 볼 스위치
     * (Pocketop 을 다시 띄우면 on 으로 돌아간다). 기다림초는 디버그 인텐트가 모니터 화면을 흔드는 동안을 건너뛰려는 것 (pace raw 와 같다).
     * mouse probe stats|sparse|swap (#256): 마우스 지연 재기가 커서 레이어의 표시 시각을 받는 길 (다시 띄우면 안드로이드 15 부터 stats)
     */
    static Word mouse(MouseMeasure m) {
        return rest -> {
            try {
                return mouse(m, rest.isEmpty() ? new String[0] : rest.split("\\s+"));
            } catch (NumberFormatException e) {   // 숫자가 아님
                return "쓰는 법: " + GUI_MOUSE_USAGE;
            }
        };
    }

    private static String mouse(MouseMeasure m, String[] a) {
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "circle": {
                double s = a.length > 1 ? Double.parseDouble(a[1]) : MouseCircle.DEFAULT_SECONDS;
                double r = a.length > 2 ? Double.parseDouble(a[2]) : MouseCircle.DEFAULT_RADIUS;
                double t = a.length > 3 ? Double.parseDouble(a[3]) : MouseCircle.DEFAULT_TURNS;
                MouseCircle c;
                try { c = MouseCircle.of(s, r, t); }
                catch (IllegalArgumentException e) { return "모르는 값: " + e.getMessage() + " (" + GUI_MOUSE_USAGE + ")"; }
                boolean shown = m.circle(c);
                return "원 그리기 시작: " + c.describe() + " (진짜 마우스가 움직이면 멈춤" + (shown ? ")" : ". 마우스 잡기 꺼짐: 커서는 숨은 채)");
            }
            case "stop": return m.stop() ? "멈춤" : "돌고 있지 않음";
            case "lag": {
                int s = a.length > 1 ? Integer.parseInt(a[1]) : LAG_SECONDS;
                int w = a.length > 2 ? Integer.parseInt(a[2]) : 0;
                if (s < 1 || s > LAG_MAX_SECONDS) return "모르는 값: " + s + "초 — 1~" + LAG_MAX_SECONDS + " (" + GUI_MOUSE_USAGE + ")";
                if (w < 0 || w > LAG_MAX_WAIT) return "모르는 값: 기다림 " + w + "초 — 0~" + LAG_MAX_WAIT + " (" + GUI_MOUSE_USAGE + ")";
                return m.lag(s, w);
            }
            case "unbuffered": {
                String v = a.length > 1 ? a[1] : "";
                if (!v.equals("on") && !v.equals("off")) return "쓰는 법: " + GUI_MOUSE_USAGE;
                return m.unbuffered(v.equals("on"));
            }
            case "probe": {
                String v = a.length > 1 ? a[1] : "";
                if (!v.equals("stats") && !v.equals("sparse") && !v.equals("swap")) return "쓰는 법: " + GUI_MOUSE_USAGE;
                return m.probe(v);
            }
            default: return "쓰는 법: " + GUI_MOUSE_USAGE;
        }
    }

    // ================= gui 낱말: 폰 화면·머리줄·모니터 =================
    /** headline claude|keyboard|…|off (#303): 폰 머리줄 상태 글을 그 경우로. 빈 값 = off (진짜 값) */
    static Word headline(Function<String, String> fake) {
        return rest -> fake.apply(first(rest, "off"));
    }

    /** 폰 화면 페이지 (#303 스크린샷): 모니터 앱은 그대로, 폰만. show = 그 페이지로 가고 그린 타일·줄 (실기 비교, #482). 빈 값 = home */
    static Word page(Function<PhoneScreenTiles.Page, String> show) {
        return rest -> {
            String name = first(rest, "home");
            PhoneScreenTiles.Page p;
            try { p = PhoneScreenTiles.Page.valueOf(name.toUpperCase(java.util.Locale.ROOT)); }
            catch (IllegalArgumentException e) { return "모르는 페이지: " + name; }
            return "폰 페이지 " + p + ": " + show.apply(p);
        };
    }

    /**
     * 머리줄 잠깐 알림 (#461 실기): toast info|warn &lt;글&gt; = 5초 뒤 사라진다, toast progress &lt;글&gt; = 진행 글, toast end = 진행 글 끝.
     * progress 는 글, null 이면 진행 글 끝
     */
    static Word toast(BiFunction<PhoneHeadline.Toast, String, String> toast, Function<String, String> progress) {
        return rest -> {
            String[] a = rest.split("\\s+");
            if (a.length == 1 && a[0].equals("end")) return progress.apply(null);
            if (a.length > 1 && a[0].equals("progress")) return progress.apply(afterFirst(rest));
            PhoneHeadline.Toast k = a.length > 1 ? PhoneHeadline.Toast.of(a[0]) : null;
            if (k == null) return "쓰는 법: toast info|warn|progress <글> | toast end";
            return toast.apply(k, afterFirst(rest));
        };
    }

    static final String EXTENSION_USAGE = "extension | extension tile <확장>/<타일> | extension setting <확장>/<항목> [값]";

    /** extension: 확장이 붙인 타일과 설정 줄을 보이고 누른다. 설정은 값을 주면 그 값으로 바꾼다 (값의 꼴은 {@code pocketop-ext set} 과 같다) */
    static Word extension(ExtensionPocketop pocketop) {
        return rest -> {
            String[] a = rest.split("\\s+", 3);
            if (rest.isEmpty()) {
                return "타일 " + pocketop.tiles().stream().map(t -> t.id + " '" + t.label + "'" + (t.dim ? " 쉼(" + t.sub + ")" : t.alert ? " 실패" : "")).collect(Collectors.joining(" | "))
                        + " — 설정 " + pocketop.settings().stream().map(s -> s.key() + " " + s.item().type() + value(s)).collect(Collectors.joining(" | "));
            }
            if (a[0].equals("tile") && a.length == 2) {
                for (TileGrid.Tile t : pocketop.tiles()) if (t.id.equals(a[1])) {
                    if (t.dim) return "누르지 않음: " + t.id + " 은 쉰다 (" + t.sub + ")";
                    pocketop.press(t);
                    return "누름: " + t.id;
                }
                return "모르는 값: " + a[1] + " — 홈에 그런 확장 타일이 없다";
            }
            if (a[0].equals("setting") && a.length > 1) {
                for (Shown s : pocketop.settings()) if (s.key().equals(a[1])) {
                    ExtensionSetting.Type type = s.item().type();
                    if (a.length == 2) {
                        if (type == ExtensionSetting.Type.NUMBER) return "모르는 값: " + type + " 줄은 누르는 것이 아니다 (" + EXTENSION_USAGE + ")";
                        pocketop.press(s);
                        return "누름: " + s.key();
                    }
                    Object to = type == ExtensionSetting.Type.IMAGE ? null : s.item().parse(a[2]);   // 그림은 앱이 옮겨 둔 것만 값이 된다
                    if (to == null) return "모르는 값: " + s.key() + " 이(가) 받을 수 없다";
                    pocketop.change(s, to);
                    return "바꿈: " + s.key();
                }
                return "모르는 값: " + a[1] + " — 그런 설정 항목이 없다";
            }
            return "쓰는 법: " + EXTENSION_USAGE;
        };
    }

    /** 사람이 친 글은 로그에 남기지 않고 길이만 */
    private static String value(Shown s) {
        if (!s.item().valued()) return "";
        return s.item().type() == ExtensionSetting.Type.TEXT ? " (" + ((String) s.value()).length() + "자)" : " " + s.value();
    }

    /** 키보드·마우스 잡기 (#391): 타일·단축키와 같은 길로 뒤집는다 (머리줄 '키보드 잡기 꺼짐' 확인). 빈 값 = 지금 상태만 */
    static Word capture(Runnable toggleKeyboard, Runnable toggleMouse, Supplier<String> describe) {
        return rest -> {
            String what = first(rest, "");
            if (what.equals("keyboard")) toggleKeyboard.run();
            else if (what.equals("mouse")) toggleMouse.run();
            else if (!what.isEmpty()) return "쓰는 법: capture [keyboard|mouse]";
            return describe.get();
        };
    }

    /**
     * 모니터 화면 한 줄 (#337 폰 관문). monitor notice [글] = 폰 화면의 모니터 상태 창을 그 글로 (#464, 빈 글이면 '외부 모니터 없음'),
     * monitor rates = 폰 화면의 주사율 목록 창 (#474), monitor help = 폰 화면의 케이블 안내 창 (#143)
     */
    static Word monitor(Supplier<String> state, Function<String, String> notice, Supplier<String> rates, Supplier<String> help) {
        return rest -> {
            String[] a = rest.split("\\s+");
            if (a.length == 1 && a[0].equals("rates")) return rates.get();
            if (a.length == 1 && a[0].equals("help")) return help.get();
            if (a[0].equals("notice")) {
                String t = afterFirst(rest);
                return notice.apply(t.isEmpty() ? "외부 모니터 없음" : t);
            }
            return rest.isEmpty() ? state.get() : "쓰는 법: monitor | monitor notice [글] | monitor rates | monitor help";
        };
    }

    /**
     * 게스트 웹캠 (#420 T12): status(빈 값) = 상태 한 줄과 카메라 목록, use &lt;번호|off&gt; = 카메라 고르기 (use 뒤 글 그대로).
     * 프레임을 꺼내는 명령은 두지 않는다 (사용자 결정)
     */
    static Word camera(Function<String, String> use, Supplier<String> status) {
        return rest -> {
            if (rest.startsWith("use")) return use.apply(rest.substring(3));
            if (!rest.isEmpty() && !rest.equals("status")) return "쓰는 법: camera [status] | camera use <번호|off>";
            return status.get();
        };
    }

    // ================= Pocketop 백업 (gui export·restoretest, 백업 진행 module #480) =================
    /** 뒷 스레드 하나를 띄우는 길 (운영: 새 Thread, 시험: 바로 돌림) */
    interface Spawn { void start(String name, Runnable r); }

    /** 운영의 뒷 스레드 */
    static final Spawn THREAD = (name, r) -> new Thread(r, name).start();

    /** 잡은 백업 일 하나 */
    private interface BackupWork { void run(BackupRunner.Run run) throws java.io.IOException, InterruptedException; }

    /** gui export: 시작했으면 null, 못 하면 그 까닭 (다른 백업이 도는 중·화면 없음). 진행·결과는 module 이 로그(export 줄)와 머리줄로 */
    static String startExport(BackupRunner backups, char[] password, Spawn spawn) {
        BackupRunner.Run run;
        try { run = backups.tryStart(BackupRunner.Kind.EXPORT); }
        catch (ShownFailure e) { java.util.Arrays.fill(password, '\0'); return FailureText.text(e); }
        boolean handed = false;
        try {
            inBackground(run, "pocketop-backup", r -> r.export(password, null, t -> { }), spawn);
            handed = true;
            return null;
        } finally {
            if (!handed) { run.close(); java.util.Arrays.fill(password, '\0'); }
        }
    }

    /**
     * gui restoretest: 시험 풀기를 시작하고 답 한 줄. files/import 를 가져오기와 같이 써서 같은 바쁨 검사를 거친다 (#480 T15).
     * 손잡이는 뒷 스레드로 넘겼을 때만 그쪽이 닫는다: 파일 찾기가 어떤 예외로 끝나도 여기서 푼다
     */
    static String startRestoreTest(BackupRunner backups, char[] password, Spawn spawn) {
        BackupRunner.Run run;
        try { run = backups.tryStart(BackupRunner.Kind.RESTORE_TEST); }
        catch (ShownFailure e) { java.util.Arrays.fill(password, '\0'); return "실패: " + FailureText.text(e); }
        boolean handed = false;
        try {
            String from = run.findLastExport();
            inBackground(run, "pocketop-restoretest", r -> r.restore(password, t -> { }), spawn);   // 진행은 module 의 restoretest 줄
            handed = true;
            return "시작: " + from + " (진행은 restoretest 줄)";
        } catch (ShownFailure e) {
            return "실패: " + FailureText.text(e);
        } catch (RuntimeException e) {   // 다운로드 폴더 읽기의 SecurityException 등
            return "실패: " + FailureText.of(PocketopActivity.TAG, "시험 풀기를 하지 못했어요", e);
        } finally {
            if (!handed) { run.close(); java.util.Arrays.fill(password, '\0'); }
        }
    }

    /**
     * 잡은 백업을 뒷 스레드에서 돌리고 손잡이를 닫는다. 무엇으로 끝나든(Error 포함) 그 스레드에서 멈춘다: 던지면 Pocketop 프로세스가 죽는다.
     * 까닭은 module 이 '<종류> 실패: …' 로그 줄(내보내기는 머리줄 주황 알림도)로 이미 남겼다
     */
    private static void inBackground(BackupRunner.Run run, String name, BackupWork work, Spawn spawn) {
        spawn.start(name, () -> {
            try (BackupRunner.Run held = run) { work.run(held); }
            catch (Throwable e) { Log.i(PocketopActivity.TAG, name + " 멈춤 (까닭은 위의 실패 줄)"); }
        });
    }
}
