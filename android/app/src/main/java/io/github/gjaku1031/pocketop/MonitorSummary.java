package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * 모니터 요약 (#464, 폰 덱 상태 묶음에 든다): 홈의 ⓘ 모니터 타일 부제와 모니터 정보 페이지의 줄을 이 값 하나로 그린다.
 * 예전엔 머리줄이 알릴 것이 없을 때 '16px · 모니터 DELL S2725DC 2560x1440' 을 회색으로 띄웠다 (사용자 12-08: 투박하다 → 타일로).
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 *
 * @param name          모니터 이름 ({@code Display.getName}). 모니터가 없으면 null
 * @param width         지금 모드의 가로 px (모르면 0)
 * @param height        지금 모드의 세로 px
 * @param hz            도는 주사율 (#270 {@code ActualRefresh.hz}): Display 모드 값은 120Hz 로 도는 모니터를 60Hz 로 알린다 (F-39). 모르면 0
 * @param rates         걸 수 있는 주사율 (지금 해상도의 모드와 그 대체 주사율, 정수 Hz, 오름차순)
 * @param picked        고른 주사율 (설정 {@code monitorHz}, 다음에 꽂을 때 건다). 이 폰에서 고를 수 없으면 0 (능력표)
 * @param phoneTextSize 폰 터미널 글자 크기 px (설정 {@code phoneTextSize}: 모니터 값이 아니라 이름을 바로 써서 보인다)
 * @param pacer         기준 화면 상태
 * @param problem       모니터 상태 글 ('외부 모니터 없음'·'모니터 깨어나는 중' 등, 모니터 상태 창이 띄우는 것). 문제가 없으면 null
 */
record MonitorSummary(String name, int width, int height, double hz, List<Integer> rates, int picked, int phoneTextSize,
                      PacesetterStatus pacer, String problem) {
    /**
     * 모니터 정보 페이지의 한 줄. 그리는 쪽은 줄 이름 글이 아니라 종류로 고른다: 문제 글(상태)은 주황, 주사율 줄은 누르면 주사율 목록 창 (#474)
     */
    record Row(String label, String value, Kind kind) {
        enum Kind { PLAIN, PROBLEM, RATES }

        Row(String label, String value) { this(label, value, Kind.PLAIN); }
    }

    /** 주사율 목록 창의 한 줄 (#474): 지금 도는 것이면 current, 고른 것이면 picked (#31) */
    record Rate(int hz, boolean current, boolean picked) {
        String text() { return hz + "Hz"; }

        /** 설정에 넣을 수 있는 값인가. TV 가 알리는 24Hz 같은 것은 범위 밖이라 보이기만 한다 */
        boolean settable() { return ((DeckSettings.Choice) DeckSettings.item(DeckSettings.MONITOR_HZ)).pick(String.valueOf(hz)) != null; }
    }

    /** 모니터 정보 페이지에서 누르면 주사율 목록 창을 띄우는 줄 (#474), 그 창의 제목 */
    static String rateLabel() { return Texts.get(R.string.monitor_rate); }

    /** 모니터를 아직 모를 때 (묶음의 기본값) */
    static final MonitorSummary NONE = new MonitorSummary(null, 0, 0, 0, List.of(), 0, 0, PacesetterStatus.NO_MONITOR, null);

    MonitorSummary {
        rates = List.copyOf(rates);
    }

    boolean connected() { return name != null; }

    /** ⓘ 타일 이름 (사용자 12-09). 모니터 정보 페이지와 모니터 상태 창의 제목이기도 하다 */
    static String title() { return Texts.get(R.string.monitor_title); }

    /**
     * ⓘ 타일 부제: 이름 앞 낱말 · 지금 도는 주사율 ('DELL · 120Hz', 사용자 12-09). 주사율을 모르면 이름만, 모니터가 없으면 '없음'
     */
    String tileSub() {
        if (!connected()) return Texts.get(R.string.monitor_none);
        String first = name.trim().isEmpty() ? title() : name.trim().split("\\s+")[0];
        return hz > 0 ? first + " · " + hzText(hz) : first;
    }

    /**
     * 모니터 정보 페이지의 줄 (사용자 12-09): 상태(문제가 있을 때만), 이름, 해상도, 주사율(도는 값, 누르면 목록 #474. 고른 것이 도는 것과 다르면 같이 #31), 폰 터미널 글자 크기, 기준 화면.
     * 모니터가 없으면 이름 '없음' 과 글자 크기·기준 화면만
     */
    List<Row> rows() {
        List<Row> out = new ArrayList<>();
        if (problem != null) out.add(new Row(Texts.get(R.string.monitor_state), problem, Row.Kind.PROBLEM));
        out.add(new Row(Texts.get(R.string.monitor_name), connected() ? name : Texts.get(R.string.monitor_none)));
        if (connected()) {
            out.add(new Row(Texts.get(R.string.monitor_resolution), width > 0 && height > 0 ? width + "×" + height : "—"));
            out.add(new Row(rateLabel(), rateText(), Row.Kind.RATES));
        }
        out.add(new Row(Texts.get(R.string.monitor_phone_text), phoneTextSize + "px"));
        out.add(new Row(Texts.get(R.string.monitor_pacesetter), pacer.sub()));
        return out;
    }

    /** 도는 주사율. 고른 값이 아직 안 걸렸으면 무엇을 하면 되는지도 (#133) */
    String rateText() {
        if (hz <= 0) return "—";   // 재는 중: 다 재면 고른 값과 견준다
        return pickWaits() ? Texts.get(R.string.monitor_rate_waits, hzText(hz), picked + "Hz") : hzText(hz);
    }

    /** 고른 값이 다음에 꽂을 때를 기다린다. 이 모니터에 없는 값(기본 120 과 60Hz 모니터)은 꽂아도 걸리지 않으니 아니다 */
    boolean pickWaits() { return hz > 0 && picked != Math.round(hz) && rates.contains(picked); }

    /** 이 폰에서 주사율을 고를 수 있다 */
    boolean canPick() { return picked > 0; }

    /** 고른 주사율을 이 모니터가 알리지 않는다: 꽂힌 그대로 돈다. 도는 값을 모를 때는 말하지 않는다: 목록에 없는 값으로 돌 수도 있다 (F-39) */
    boolean pickMissing() { return canPick() && hz > 0 && rateList().stream().noneMatch(Rate::picked); }

    /**
     * 주사율 목록 창 (#474): 걸 수 있는 주사율을 오름차순으로, 지금 도는 것(정수로 반올림해 같은 것)에 표시.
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
