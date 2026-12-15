package io.github.gjaku1031.pocketop.ui;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.usage.ClaudeUsage;

import java.util.ArrayList;
import java.util.List;

/**
 * 사용량 칩을 누르면 뜨는 창 (#372): 5h·7d 막대와 초기화까지 남은 시간, 갱신 시각, 모델별 주간 한도(API 가 주는 만큼, 스크립트의
 * "Fable 7d" 같은 Claude 한도). 창 제목은 에이전트 이름 없이 "USAGE" (사용자 12-05: 나중에 Codex 등 다른 에이전트 사용량도 이 창에
 * 묶음으로 붙인다). 지금 줄들은 작은 'Claude' 묶음 머리 아래에 Claude 주황 막대(85% 부터 빨강).
 * 값은 게스트 사용량 스크립트가 30초마다 준다 (usage/GuestClaudeUsage).
 * 그리기는 {@link #render} 하나로, 데스크탑 위 막대의 창(#421, {@link DesktopBar})을 이것으로 적는다. 틀은 {@link Panel#frame}.
 */
public final class UsageDetail {
    public static final float W = 290;
    static final float PAD = 14, BIG_H = 44, ROW_H = 22;
    private static final PocketopPaint.Weight REG = PocketopPaint.Weight.REGULAR, M = PocketopPaint.Weight.MEDIUM, B = PocketopPaint.Weight.BOLD;

    private UsageDetail() { }

    /** 창 안쪽을 (l, top) 에서 그리고 높이를 돌려준다. u = 마지막 사용량 (아직이면 null), now = elapsedRealtime (남은 시간·묵은 정도) */
    public static float render(PaintOps c, float l, float top, ClaudeUsage u, long now) {
        float r = l + W - PAD, x = l + PAD, y = top + PAD;
        long wall = System.currentTimeMillis();
        // 머리: 제목 | 갱신 시각
        text(c, "USAGE", x, y + 13, 14, B, Palette.TEXT, false);
        if (u != null) {
            int col = u.failed ? Palette.YELLOW : Palette.OVERLAY0;
            long at = u.syncedWall(now, wall);
            if (at < 0) text(c, u.syncedAt(now), r, y + 13, 11, REG, col, true);
            else c.since(PaintOps.Since.AGO, at, u.syncedBefore(), u.syncedAfter(), r, y + 13, 11, REG, col, true);
        }
        y += 24;
        // 에이전트 묶음 머리: 지금은 Claude 하나
        text(c, "Claude", x, y + 12, 11, B, MeterPaint.CLAUDE, false);
        y += 18;
        if (u == null) {
            text(c, Texts.get(R.string.bar_loading), x, y + 12, 12, REG, Palette.OVERLAY0, false);
            return y + 20 + PAD - top;
        }
        if (u.needsLogin()) {
            text(c, Texts.get(R.string.bar_login_how), x, y + 12, 12, REG, Palette.YELLOW, false);
            y += 20;
        }
        String[][] big = {{"5h", Texts.get(R.string.bar_5h)}, {"7d", Texts.get(R.string.bar_7d)}};
        for (String[] b : big) {
            ClaudeUsage.Limit lim = TopBarLine.limit(u, b[0]);
            if (lim == null) continue;
            text(c, b[1], x, y + 12, 12, M, Palette.SUBTEXT0, false);
            reset(c, u, lim, now, wall, x + 44, y + 12, false);
            text(c, Math.round(lim.pct) + "%", r, y + 13, 14, B, MeterPaint.claudeColor(lim.pct), true);
            MeterPaint.bar(c, x, y + 20, r, 7, lim.pct, MeterPaint.claudeColor(lim.pct));
            y += BIG_H;
        }
        // 모델별 주간: 5h·7d 가 아닌 Claude 한도들
        List<ClaudeUsage.Limit> more = new ArrayList<>();
        for (ClaudeUsage.Limit lim : u.limits)
            if ("claude".equals(lim.provider) && !"5h".equals(lim.label) && !"7d".equals(lim.label)) more.add(lim);
        if (!more.isEmpty()) {
            c.fillRound(x, y, r, y + 1, 0, Palette.SURFACE0);
            y += 6;
            text(c, Texts.get(R.string.bar_models), x, y + 12, 11, B, Palette.OVERLAY0, false);
            y += 18;
            for (ClaudeUsage.Limit lim : more) {
                float base = y + 14;
                String name = lim.label.endsWith(" 7d") ? lim.label.substring(0, lim.label.length() - 3) : lim.label;
                text(c, name, x, base, 12, REG, Palette.SUBTEXT0, false);
                float barL = x + 70, barR = r - 92;
                MeterPaint.bar(c, barL, y + 8, barR, 5, lim.pct, MeterPaint.claudeColor(lim.pct));
                text(c, Math.round(lim.pct) + "%", barR + 36, base, 12, M, Palette.TEXT, true);
                reset(c, u, lim, now, wall, r, base, true);
                y += ROW_H;
            }
        }
        return y + PAD - 6 - top;
    }

    /** '↻ 남은 시간' (리셋 시각을 모르면 '↻ —') */
    private static void reset(PaintOps c, ClaudeUsage u, ClaudeUsage.Limit lim, long now, long wall, float x, float base, boolean right) {
        long at = u.resetWall(lim, now, wall);
        if (at < 0) text(c, "↻ —", x, base, 11, REG, Palette.OVERLAY0, right);
        else c.since(PaintOps.Since.LEFT, at, "↻ ", "", x, base, 11, REG, Palette.OVERLAY0, right);
    }

    private static void text(PaintOps c, String s, float x, float base, float size, PocketopPaint.Weight w, int color, boolean right) {
        c.text(s, x, base, size, w, color, right);
    }
}
