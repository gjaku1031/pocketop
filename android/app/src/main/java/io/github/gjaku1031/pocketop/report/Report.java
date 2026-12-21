package io.github.gjaku1031.pocketop.report;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.log.LogPick;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 문제 보고 한 장. 미리보기, 파일, 공유가 모두 이 글 하나를 쓴다: 사람이 본 것과 나가는 것이 같다.
 * 만드는 길은 {@link #of} 하나이고 모든 줄이 {@link Redactor} 를 지난다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class Report {
    private final String summary;
    private final List<String> lines;

    /** 가리지 않은 글로는 만들 수 없게 감춘다 */
    private Report(String summary, List<String> lines) { this.summary = summary; this.lines = lines; }

    /**
     * 앱 판과 기기·능력표
     *
     * @return 머리 여러 줄 (가린 것)
     */
    public String summary() { return summary; }

    /**
     * 보고의 모든 줄
     *
     * @return 가린 줄들 (바꿀 수 없는 목록)
     */
    public List<String> lines() { return lines; }

    /** 묶음 하나에 담는 글의 상한. 넘으면 오래된 10초 줄({@link LogPick#periodic})부터, 그래도 넘으면 오래된 앞쪽을 빼고 뺀 줄 수를 적는다 */
    static final int SECTION_CHARS = 200 << 10;
    /** 한 줄의 상한 */
    static final int LINE_CHARS = 600;
    /** 가리기 전에 보는 한 줄의 상한 */
    private static final int RAW_CHARS = 4000;

    /**
     * 보고의 묶음 하나.
     * @param log  로그다: 이 폰이 아는 이름을 다 모으지 못했으면({@link Redactor#complete}) 빼고 뺐다고 적는다
     * @param note 제목 바로 아래에 늘 적는 우리 말 한 줄 (없으면 null). 줄이 넘쳐 앞이 잘려도 남는다
     */
    public record Section(String title, List<String> lines, boolean log, String note) {
        /**
         * 로그
         *
         * @param title 묶음 제목 (보이는 글)
         * @param lines 로그 줄들
         */
        public Section(String title, List<String> lines) { this(title, lines, true, null); }
        /** 우리가 고른 값만 적은 묶음 (모니터, 설정) */
        static Section facts(String title, List<String> lines) { return new Section(title, lines, false, null); }
    }

    /**
     * 묶음들을 가리고 줄여 보고를 만든다. 가리지 않은 글로 보고를 만드는 길은 이것 하나다.
     *
     * @param summary  머리 (앱 판과 기기·능력표, 여러 줄)
     * @param sections 묶음들 (차례대로 적는다)
     * @param known    이 폰이 아는 이름으로 거르는 것. 로그에서 찾은 이름을 더해 쓴다
     * @return 가린 보고
     */
    public static Report of(String summary, List<Section> sections, Redactor known) {
        Redactor redactor = known;
        for (Section s : sections) redactor = redactor.and(LogPick.names(s.lines));
        List<String> head = clean(List.of(summary.split("\n")), redactor), out = new ArrayList<>(head);
        for (Section s : sections) {
            out.add("");
            out.add("== " + redactor.clean(s.title) + " ==");
            if (s.note != null) out.add(redactor.clean(s.note));
            if (s.log && !redactor.complete() && !s.lines.isEmpty()) {
                out.add(Texts.get(R.string.report_no_names));
                continue;
            }
            List<String> kept = clean(s.lines, redactor);
            int before = kept.size();
            kept = thin(kept);
            if (kept.size() < before) out.add(Texts.get(R.string.report_thinned, before - kept.size()));
            int from = kept.size(), chars = 0;
            while (from > 0 && (chars += kept.get(from - 1).length() + 1) <= SECTION_CHARS) from--;
            if (from > 0) out.add(Texts.get(R.string.report_cut, from));
            if (kept.isEmpty()) out.add(Texts.get(R.string.report_nothing));
            out.addAll(kept.subList(from, kept.size()));
        }
        return new Report(String.join("\n", head), List.copyOf(out));
    }

    /**
     * logcat 을 실행하지 못했을 때 앱 로그 묶음에 적을 말: 아래의 줄은 그때까지의 옛 기록이다. 적지 않으면 옛 로그가 지금 것처럼 읽힌다.
     *
     * @param runs logcat 을 실행할 수 있다
     * @param kept 파일에 남은 앱 로그
     * @return 남은 기록의 마지막 시각이 든 한 줄. 실행할 수 있으면 null
     */
    static String unreadNote(boolean runs, List<String> kept) {
        if (runs) return null;
        for (int n = kept.size() - 1; n >= 0; n--) {
            String at = LogPick.time(kept.get(n));
            if (at != null) return Texts.get(R.string.report_app_log_unread, at);
        }
        return Texts.get(R.string.report_app_log_unread_empty);
    }

    /** 상한을 넘는 만큼 오래된 10초 줄을 뺀다: 그 줄이 묶음을 다 채워 정작 일이 일어난 줄이 밀려나지 않게 */
    private static List<String> thin(List<String> lines) {
        int over = -SECTION_CHARS;
        for (String l : lines) over += l.length() + 1;
        List<String> out = new ArrayList<>();
        for (String l : lines) {
            if (over > 0 && LogPick.periodic(l)) over -= l.length() + 1;
            else out.add(l);
        }
        return out;
    }

    /** 자르기는 가린 뒤에 한다: 먼저 자르면 값의 앞부분만 남아 꼴을 알아보지 못한다 */
    static List<String> clean(List<String> lines, Redactor redactor) {
        List<String> out = new ArrayList<>();
        for (String l : lines) {
            // 파일 하나가 줄바꿈 없이 이어지기도 한다. 낱말 사이에서 잘라 값의 조각이 남지 않게 한다
            String s = redactor.clean(l.length() > RAW_CHARS ? l.substring(0, Math.max(0, l.lastIndexOf(' ', RAW_CHARS))) : l);
            out.add(s.length() > LINE_CHARS ? s.substring(0, LINE_CHARS) + "…" : s);
        }
        return out;
    }

    /**
     * 파일에 쓸 글 전체.
     *
     * @return 줄들을 줄바꿈으로 이은 글 (끝에 줄바꿈)
     */
    public String text() { return String.join("\n", lines) + "\n"; }

    /**
     * 설정값. 설정 표({@link PocketopSettings#ITEMS})에 있는 것만, 값도 표가 아는 것만 적는다. 그 밖의 값(이어폰의 이름 등)은 바꾼 적이 있다는 것만.
     * @param stored 저장된 설정 (키 → 값)
     * @return 설정마다 한 줄
     */
    public static List<String> settings(Map<String, ?> stored) {
        List<String> out = new ArrayList<>();
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) {
            Object v = stored.get(i.key);
            String said;
            if (v == null) continue;   // 기본값 그대로
            if (i instanceof PocketopSettings.Slider) said = v instanceof Number ? String.valueOf(v) : null;
            else {
                PocketopSettings.Choice c = (PocketopSettings.Choice) i;
                said = List.of(c.values).contains(String.valueOf(v)) || c.custom() && String.valueOf(v).matches("\\d{1,4}") ? String.valueOf(v) : null;
            }
            out.add(i.key + " = " + (said == null ? Texts.get(R.string.report_other_value) : said));
        }
        return out;
    }
}
