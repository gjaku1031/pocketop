package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.command.DebugCommands.Word;
import io.github.gjaku1031.pocketop.gui.GuiCommands;
import io.github.gjaku1031.pocketop.input.MouseCircle;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * 진단 낱말의 해석: 명령 {@code debug <낱말>} 이 부르는 처리기({@link Word})를 만드는 곳. 받은 글을 읽어 주인의 일을 부르고 답 글을 만든다 —
 * 낱말과 답 글은 tools/debug 스크립트와 docs/DEBUGGING.md 가 쓰니 함부로 바꾸지 않는다. 주인의 일은 함수로 받아 안드로이드 없이 시험한다
 * (DebugCommandsTest). 붙이기는 주인이 한다 (PocketopDebugWords·PhoneScreen).
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class DebugWords {
    private DebugWords() { }

    /** gui mouse 가 부르는 Pocketop 의 마우스 재기 */
    public interface MouseMeasure {
        /**
         * 진짜 마우스가 들어오는 입구로 원 그리기를 시작한다 (돌던 것은 바꾼다). 사람 손 없이 "마우스를 움직일 때" 를 재려고.
         *
         * @param c 원의 시간·반지름·빠르기
         * @return 마우스 잡기가 켜져 있어 커서를 보이면 true
         */
        boolean circle(MouseCircle c);
        /** @return 원 그리기를 멈췄으면 true, 돌고 있지 않았으면 false */
        boolean stop();
        /**
         * 마우스 지연을 잰다.
         *
         * @param seconds     잴 시간 (초, 1~{@value #LAG_MAX_SECONDS})
         * @param waitSeconds 시작 전 기다림 (초, 0~{@value #LAG_MAX_WAIT}): 디버그 인텐트가 모니터 화면을 흔드는 동안을 건너뛴다
         * @return 답 한 줄
         */
        String lag(int seconds, int waitSeconds);
        /**
         * 잡은 마우스를 박자에 묶지 않고 받을지 고른다 (견줘 보는 스위치, 다시 띄우면 on).
         *
         * @param on true 면 박자에 묶지 않는다
         * @return 답 한 줄
         */
        String unbuffered(boolean on);
        /**
         * 커서 레이어의 표시 시각을 받는 길을 고른다.
         *
         * @param way stats·sparse·swap 가운데 하나
         * @return 답 한 줄
         */
        String probe(String way);
    }

    /** 낱말 뒤 글의 첫 낱말, 없으면 orElse */
    private static String first(String rest, String orElse) { return rest.isEmpty() ? orElse : rest.split("\\s+")[0]; }

    /** 첫 낱말 뒤의 글 (띄어쓰기째) */
    private static String afterFirst(String rest) { return rest.isEmpty() ? "" : rest.substring(rest.split("\\s+")[0].length()).trim(); }

    // ================= 옛 키: 게스트 명령·스트리밍 =================
    /**
     * guicmd: 컴포지터 명령 하나. 연결 전이면 GuiClient 가 쥐었다가 보낸다.
     *
     * @param gui 컴포지터에 명령을 보내는 길
     * @return 디버그 낱말
     */
    public static Word guicmd(GuiCommands gui) {
        return c -> gui.cmd(c) ? "보냄 (결과는 files/gui/cmd.log)" : "연결되면 보냄 (결과는 files/gui/cmd.log)";
    }

    /**
     * moon: {@link MoonlightStream#debug}. 화면에 PIN 안내·영상이 보여야 하는 명령은 모니터 앱부터 문라이트로.
     *
     * @param app  지금 모니터 앱
     * @param open 모니터 앱을 바꾸는 것
     * @param moon 문라이트 한 줄 명령을 돌고 답하는 것
     * @return 디버그 낱말
     */
    public static Word moon(Supplier<MonitorApp> app, Consumer<MonitorApp> open, Function<String, String> moon) {
        return c -> {
            if (MoonlightStream.opensMonitorApp(c) && app.get() != MonitorApp.MOONLIGHT) open.accept(MonitorApp.MOONLIGHT);
            return moon.apply(c);
        };
    }

    /**
     * pocketopquit: 종료 타일의 시험용 길.
     *
     * @param quit Pocketop 끄기 (무선 디버깅은 그대로). 막았으면 그 까닭, 끄기 시작했으면 null
     * @return 디버그 낱말
     */
    public static Word pocketopQuit(Supplier<String> quit) {
        return rest -> {
            String blocked = quit.get();
            return blocked == null ? "끄는 중 (무선 디버깅은 그대로, 진행은 로그 PocketopQuit)" : "막음: " + blocked;
        };
    }

    /**
     * wireless [다시 켤 초 1~60]: 무선 디버깅 타일을 누른 것.
     * 끄면 VM 의 adb 도 끊긴다: 초를 주면 backOnAfter 가 그만큼 뒤에 다시 켠다.
     * 값이 1~60 정수가 아니면 누르지 않고 쓰는 법을 답한다: 끄기만 하고 되돌리지 못하는 일을 막는다.
     *
     * @param on          무선 디버깅이 지금 확실히 켜져 있는가 (모르면 false: 뒤집다가 켜지 않게)
     * @param toggle      타일을 누른다. 뒤집은 뒤 상태({@link #WIRELESS_ON}·{@link #WIRELESS_OFF}) 또는 못 바꾼 까닭
     * @param backOnAfter 그만큼(초) 뒤에 다시 켜는 것
     * @return 디버그 낱말
     */
    public static Word wireless(java.util.function.BooleanSupplier on, Supplier<String> toggle, IntConsumer backOnAfter) {
        return rest -> {
            int back = rest.isEmpty() ? 0 : backSeconds(first(rest, ""));
            if (back < 0) return "쓰는 법: wireless [다시 켤 초 1~60]";
            // 무선 디버깅 켜기는 명령으로 두지 않는다 (ADR-0070): 켜져 있을 때 끄고 되돌리는 시험만 받는다
            if (!on.getAsBoolean()) return "실패: 무선 디버깅이 꺼져 있거나 켜졌는지 모름 (켜기는 폰 화면에서만)";
            String r = toggle.get();
            if (back == 0 || !r.equals(WIRELESS_OFF)) return r;
            backOnAfter.accept(back);
            return r + " (" + back + "초 뒤 다시 켬)";
        };
    }

    /** 무선 디버깅 타일을 누른 뒤의 답: 켜졌다 ({@link #wireless} 의 toggle 이 낸다) */
    public static final String WIRELESS_ON = "켜짐";
    /** 무선 디버깅 타일을 누른 뒤의 답: 꺼졌다. 이때만 다시 켤 초를 건다 */
    public static final String WIRELESS_OFF = "꺼짐";

    /** gui wireless 의 다시 켤 초: 1~60 정수면 그 값, 아니면 -1 (잘못된 값) */
    static int backSeconds(String s) {
        try {
            int n = Integer.parseInt(s.trim());
            return n >= 1 && n <= 60 ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * 우분투 설치를 adb 로: 처음 설치는 우분투가 없어 게스트 명령으로 부를 수 없다.
     * guest base | free <MB>|off. 나머지(상태·갱신·데스크톱·다시 설치·멈추기)는 pocketop "ubuntu …"
     *
     * @param guest 낱말 뒤 글을 받아 설치 일꾼을 부르고 답하는 것
     * @return 디버그 낱말
     */
    public static Word guest(Function<String, String> guest) {
        return rest -> {
            String sub = rest.isEmpty() ? "" : rest.split("\\s+")[0];
            // 우분투 상태·갱신·데스크톱·다시 설치·멈추기는 명령 코어로 옮겼다 (ADR-0070): 같은 등급과 폰 허용을 지난다
            if (!sub.equals("base") && !sub.equals("free")) return "실패: pocketop \"ubuntu …\" 로 옮김 (pocketop \"help ubuntu\"). 여기는 base·free 만";
            return guest.apply(rest);
        };
    }

    // ================= gui mouse: 마우스 재기 =================
    /** 마우스 지연 재기의 기본·최대 시간과 가장 긴 기다림 (초) */
    static final int LAG_SECONDS = 10, LAG_MAX_SECONDS = 120, LAG_MAX_WAIT = 60;

    private static final String GUI_MOUSE_USAGE = "mouse circle [초] [반지름px] [초당 바퀴] | mouse stop | mouse lag [초] [기다림초]"
            + " | mouse unbuffered on|off | mouse probe stats|sparse|swap";

    /**
     * mouse circle [초] [반지름px] [초당 바퀴] | mouse stop: "마우스를 움직일 때" 측정을 사람 없이.
     * 끝나면 저절로 멈추고, 그 사이 진짜 마우스가 움직이면 멈춘다. 버튼·휠은 건드리지 않는다.
     * mouse lag [초] [기다림초] | mouse unbuffered on|off: 마우스 지연 재기와, 견줘 볼 스위치
     * (Pocketop 을 다시 띄우면 on 으로 돌아간다). 기다림초는 디버그 인텐트가 모니터 화면을 흔드는 동안을 건너뛰려는 것 (pace raw 와 같다).
     * mouse probe stats|sparse|swap: 마우스 지연 재기가 커서 레이어의 표시 시각을 받는 길 (다시 띄우면 안드로이드 15 부터 stats)
     *
     * @param m 마우스 재기
     * @return 디버그 낱말
     */
    public static Word mouse(MouseMeasure m) {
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
    /**
     * headline claude|keyboard|…|off: 폰 머리줄 상태 글을 그 경우로 (스크린샷용). 빈 값 = off (진짜 값).
     *
     * @param fake 경우 이름을 받아 머리줄을 바꾸고 답하는 것
     * @return 디버그 낱말
     */
    public static Word headline(Function<String, String> fake) {
        return rest -> fake.apply(first(rest, "off"));
    }

    /**
     * 폰 화면 페이지 (스크린샷용): 모니터 앱은 그대로, 폰만. 빈 값 = home. 페이지의 꼴은 화면이 정한다 (명령은 화면을 모른다).
     *
     * @param pages 페이지 enum (이름을 대문자로 맞춰 찾는다)
     * @param show  그 페이지로 가고 그린 타일·줄을 답한다 (실기에서 그린 것과 견준다)
     * @param <P>   페이지의 형
     * @return 디버그 낱말
     */
    public static <P extends Enum<P>> Word page(Class<P> pages, Function<P, String> show) {
        return rest -> {
            String name = first(rest, "home");
            P p;
            try { p = Enum.valueOf(pages, name.toUpperCase(java.util.Locale.ROOT)); }
            catch (IllegalArgumentException e) { return "모르는 페이지: " + name; }
            return "폰 페이지 " + p + ": " + show.apply(p);
        };
    }

    /**
     * 머리줄 잠깐 알림 (실기 확인용): toast info|warn &lt;글&gt; = 5초 뒤 사라진다, toast progress &lt;글&gt; = 진행 글, toast end = 진행 글 끝.
     *
     * @param toast    알림의 꼴과 글을 받아 머리줄에 띄우고 답하는 것
     * @param progress 진행 글을 받아 띄우고 답하는 것 (null 이면 진행 글 끝)
     * @return 디버그 낱말
     */
    public static Word toast(BiFunction<PhoneHeadline.Toast, String, String> toast, Function<String, String> progress) {
        return rest -> {
            String[] a = rest.split("\\s+");
            if (a.length == 1 && a[0].equals("end")) return progress.apply(null);
            if (a.length > 1 && a[0].equals("progress")) return progress.apply(afterFirst(rest));
            PhoneHeadline.Toast k = a.length > 1 ? PhoneHeadline.Toast.of(a[0]) : null;
            if (k == null) return "쓰는 법: toast info|warn|progress <글> | toast end";
            return toast.apply(k, afterFirst(rest));
        };
    }

    /**
     * 모니터 화면 한 줄. monitor notice [글] = 폰 화면의 모니터 상태 창을 그 글로 (빈 글이면 '외부 모니터 없음'),
     * monitor rates = 폰 화면의 주사율 목록 창, monitor help = 폰 화면의 케이블 안내 창
     *
     * @param state  모니터 화면 상태 한 줄 (낱말 뒤가 비었을 때)
     * @param notice 글을 받아 모니터 상태 창을 띄우고 답하는 것
     * @param rates  주사율 목록 창을 띄우고 답하는 것
     * @param help   케이블 안내 창을 띄우고 답하는 것
     * @return 디버그 낱말
     */
    public static Word monitor(Supplier<String> state, Function<String, String> notice, Supplier<String> rates, Supplier<String> help) {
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
     * 게스트 웹캠: status(빈 값) = 상태 한 줄과 카메라 목록, use &lt;번호|off&gt; = 카메라 고르기 (use 뒤 글 그대로).
     * 프레임을 꺼내는 명령은 두지 않는다 (사용자 결정)
     *
     * @param use    use 뒤 글을 받아 카메라를 고르고 답하는 것
     * @param status 상태 한 줄과 카메라 목록
     * @return 디버그 낱말
     */
    public static Word camera(Function<String, String> use, Supplier<String> status) {
        return rest -> {
            if (rest.startsWith("use")) return use.apply(rest.substring(3));
            if (!rest.isEmpty() && !rest.equals("status")) return "쓰는 법: camera [status] | camera use <번호|off>";
            return status.get();
        };
    }
}
