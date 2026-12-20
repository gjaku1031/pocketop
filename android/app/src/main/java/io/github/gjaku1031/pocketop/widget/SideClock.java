package io.github.gjaku1031.pocketop.widget;

import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Calendar;
import java.util.Locale;

/** 폰 화면 오른쪽 칸과 머리줄의 시계 글자 */
public final class SideClock {
    private SideClock() { }

    /**
     * 예: {@code 11.28 05:49 (토)}, 영어면 {@code 11.28 05:49 (Sat)}. 폰의 시간대로 월.일 24시간, 앱 언어의 짧은 요일
     * (사용자 12-05: 영문 대문자 SAT 대신, 한국어 요일은 한 글자)
     *
     * @param ms 벽시계 (ms)
     * @return 시계 글
     */
    public static String format(long ms) {
        Calendar c = Calendar.getInstance(Locale.US);
        c.setTimeInMillis(ms);
        return String.format(Locale.US, "%02d.%02d %02d:%02d (%s)", c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Texts.locale()));
    }
}
