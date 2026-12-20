package io.github.gjaku1031.pocketop.screen.phone;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * 모니터 요약 (폰 화면 상태 묶음에 든다): 설정의 모니터 묶음({@link SettingsPage})과 주사율 창({@link RateWindow})이 이 값 하나를 본다.
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 *
 * @param name          모니터 이름 ({@code Display.getName}). 모니터가 없으면 null
 * @param width         지금 모드의 가로 px (모르면 0)
 * @param height        지금 모드의 세로 px
 * @param hz            도는 주사율 ({@code ActualRefresh.hz}): Display 모드 값은 120Hz 로 도는 모니터를 60Hz 로 알린다 (F-39). 모르면 0
 * @param rates         걸 수 있는 주사율 (지금 해상도의 모드와 그 대체 주사율, 정수 Hz, 오름차순)
 * @param picked        고른 주사율 (설정 {@code monitorHz}, 다음에 꽂을 때 건다). 이 폰에서 고를 수 없으면 0 (능력표)
 * @param problem       모니터 상태 글 ('외부 모니터 없음'·'모니터 깨어나는 중' 등, 모니터 상태 창이 띄우는 것). 문제가 없으면 null
 * @param plugged       USB-C 에 꽂힌 것은 보이는데 모니터가 한참 없다 ({@link CableHelp#late}). 모니터가 있으면 false
 */
public record MonitorSummary(String name, int width, int height, double hz, List<Integer> rates, int picked, String problem, boolean plugged) {
    /** 주사율 목록 창의 한 줄: 지금 도는 것이면 current, 고른 것이면 picked */
    record Rate(int hz, boolean current, boolean picked) {
        String text() { return hz + "Hz"; }

        /** 설정에 넣을 수 있는 값인가. TV 가 알리는 24Hz 같은 것은 범위 밖이라 보이기만 한다 */
        boolean settable() { return ((PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.MONITOR_HZ)).pick(String.valueOf(hz)) != null; }
    }

    /**
     * 누르면 주사율 목록 창을 띄우는 줄, 그 창의 제목
     *
     * @return 글 (앱 언어)
     */
    public static String rateLabel() { return Texts.get(R.string.monitor_rate); }

    /** 모니터를 아직 모를 때 (묶음의 기본값) */
    public static final MonitorSummary NONE = new MonitorSummary(null, 0, 0, 0, List.of(), 0, null);

    /**
     * 케이블 안내 없이 모니터 요약을 만든다 (plugged 는 false).
     *
     * @param name    모니터 이름, 없으면 null
     * @param width   가로 px (모르면 0)
     * @param height  세로 px (모르면 0)
     * @param hz      도는 주사율 (모르면 0)
     * @param rates   걸 수 있는 주사율 (정수 Hz, 오름차순)
     * @param picked  고른 주사율, 고를 수 없으면 0
     * @param problem 모니터 상태 글, 문제가 없으면 null
     */
    public MonitorSummary(String name, int width, int height, double hz, List<Integer> rates, int picked, String problem) {
        this(name, width, height, hz, rates, picked, problem, false);
    }

    public MonitorSummary {
        rates = List.copyOf(rates);
    }

    /**
     * 모니터가 붙어 있는지.
     *
     * @return 이름이 있으면 참
     */
    public boolean connected() { return name != null; }

    /** 설정의 묶음 이름이자 모니터 상태 창의 제목 */
    static String title() { return Texts.get(R.string.monitor_title); }

    /**
     * 해상도 글.
     *
     * @return "2560×1440" 꼴, 모르면 "—"
     */
    public String resolution() { return width > 0 && height > 0 ? width + "×" + height : "—"; }

    /**
     * 도는 주사율. 고른 값이 아직 안 걸렸으면 무엇을 하면 되는지도
     *
     * @return 글 (재는 중이면 "—")
     */
    public String rateText() {
        if (hz <= 0) return "—";   // 재는 중: 다 재면 고른 값과 견준다
        return pickWaits() ? Texts.get(R.string.monitor_rate_waits, hzText(hz), picked + "Hz") : hzText(hz);
    }

    /**
     * 고른 값이 다음에 꽂을 때를 기다린다. 이 모니터에 없는 값(기본 120 과 60Hz 모니터)은 꽂아도 걸리지 않으니 아니다
     *
     * @return 기다리면 참
     */
    public boolean pickWaits() { return hz > 0 && picked != Math.round(hz) && rates.contains(picked); }

    /**
     * 이 폰에서 주사율을 고를 수 있다
     *
     * @return 고를 수 있으면 참
     */
    public boolean canPick() { return picked > 0; }

    /** 고른 주사율을 이 모니터가 알리지 않는다: 꽂힌 그대로 돈다. 도는 값을 모를 때는 말하지 않는다: 목록에 없는 값으로 돌 수도 있다 (F-39) */
    boolean pickMissing() { return canPick() && hz > 0 && rateList().stream().noneMatch(Rate::picked); }

    /**
     * 주사율 목록 창: 걸 수 있는 주사율을 오름차순으로, 지금 도는 것(정수로 반올림해 같은 것)에 표시.
     * 도는 값이 목록에 없으면 (Display 모드가 낮게 알리는 F-39) 그 값을 끼워 표시한다. 도는 값을 모르면 표시 없음
     */
    List<Rate> rateList() {
        TreeSet<Integer> all = new TreeSet<>(rates);
        long cur = hz > 0 ? Math.round(hz) : -1;
        if (cur > 0) all.add((int) cur);
        List<Rate> out = new ArrayList<>();
        for (int r : all) out.add(new Rate(r, r == cur, r == picked));
        return out;
    }

    /** 119.998 → '120Hz' (정수로 반올림) */
    static String hzText(double hz) { return String.format(Locale.US, "%dHz", Math.round(hz)); }

    /**
     * 걸 수 있는 주사율: 지금 해상도(curW x curH)인 모드의 주사율과 그 모드의 대체 주사율({@code Display.Mode.getAlternativeRefreshRates})을
     * 정수 Hz 로 반올림해 겹침 없이 오름차순. w·h·hz·alt 는 같은 번호끼리 모드 하나 (alt 의 칸은 null 이어도 된다)
     */
    static List<Integer> rates(int curW, int curH, int[] w, int[] h, float[] hz, float[][] alt) {
        TreeSet<Integer> out = new TreeSet<>();
        for (int i = 0; i < hz.length; i++) {
            if (w[i] != curW || h[i] != curH) continue;
            if (hz[i] > 0) out.add(Math.round(hz[i]));
            if (alt != null && i < alt.length && alt[i] != null) for (float a : alt[i]) if (a > 0) out.add(Math.round(a));
        }
        return new ArrayList<>(out);
    }
}
