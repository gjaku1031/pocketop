package io.github.gjaku1031.pocketop.ui;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.connect.MachineStats;
import io.github.gjaku1031.pocketop.connect.MachineWatch;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.usage.ClaudeUsage;

/**
 * 머신 칩을 누르면 뜨는 모니터링 창 (#372, 사용자 12-05 줄임: 그래프·코어별·load 없음). 머리줄 = 머신 · OS · 가동,
 * 그 아래 CPU 전체·메모리·스왑·디스크를 같은 모양의 가로 막대 + 숫자 한 줄씩, 망은 ↓/↑ 속도 한 줄.
 * 창이 열려 있는 동안 {@link MachineWatch} 가 2초마다 새 값을 받는다.
 * 그리기는 {@link #render} 하나로, 데스크탑 위 막대의 창(#421, {@link DesktopBar})을 이것으로 적는다. 틀은 {@link Panel#frame}.
 */
public final class MachineDetail {
    public static final float W = 360;
    static final float PAD = 14, ROW = 24, NAME_W = 52, VALUE_W = 108;
    private static final PocketopPaint.Weight REG = PocketopPaint.Weight.REGULAR, M = PocketopPaint.Weight.MEDIUM, B = PocketopPaint.Weight.BOLD;

    private MachineDetail() { }

    /**
     * 창 안쪽을 (l, top) 에서 그리고 높이를 돌려준다. 재기만 하려면 그리지 않는 붓을 준다.
     * @param target 붙은 머신 (없으면 null), s = 마지막 값 (아직이면 null), statsAt = 그 값을 받은 때 (벽시계 ms, 없으면 0)
     */
    public static float render(PaintOps c, float l, float top, String target, MachineStats s, boolean failing, long statsAt) {
        float x = l + PAD, r = l + W - PAD, y = top + PAD;
        // 머리: 머신 · OS · 가동 | 갱신
        String title = target == null ? Texts.get(R.string.bar_no_machine) : target;
        text(c, title, x, y + 13, 15, B, Palette.TEXT, false);
        String right = failing ? Texts.get(R.string.bar_failed) : statsAt > 0 ? TopBarLine.time(statsAt) : "";
        text(c, right, r, y + 13, 11, REG, failing ? Palette.YELLOW : Palette.OVERLAY0, true);
        y += 20;
        if (s != null) {
            String sub = s.os + (s.os.isEmpty() || Double.isNaN(s.uptimeSec) ? "" : "  ·  ")
                    + (Double.isNaN(s.uptimeSec) ? "" : Texts.get(R.string.bar_uptime, ClaudeUsage.remaining((long) s.uptimeSec)));
            text(c, sub, x, y + 12, 12, REG, Palette.OVERLAY0, false);
            y += 20;
        }
        y += 4;
        if (target == null) {
            text(c, Texts.get(R.string.bar_local), x, y + 12, 12, REG, Palette.OVERLAY0, false);
            return y + 20 + PAD - top;
        }
        if (s == null) {
            text(c, Texts.get(R.string.bar_loading), x, y + 12, 12, REG, Palette.OVERLAY0, false);
            return y + 20 + PAD - top;
        }
        y = row(c, "CPU", Double.isNaN(s.cpu) ? "—" : s.cores.length > 0 ? Texts.get(R.string.bar_cores, MachineStats.pct(s.cpu), s.cores.length) : MachineStats.pct(s.cpu),
                s.cpu, x, r, y);
        y = row(c, Texts.get(R.string.bar_memory), used(s.memTotalKb, s.memTotalKb - Math.max(0, s.memAvailKb), s.memAvailKb >= 0), s.memFrac(), x, r, y);
        if (s.swapTotalKb > 0) y = row(c, Texts.get(R.string.bar_swap), used(s.swapTotalKb, s.swapTotalKb - Math.max(0, s.swapFreeKb), s.swapFreeKb >= 0), s.swapFrac(), x, r, y);
        if (s.diskTotalKb > 0) y = row(c, Texts.get(R.string.bar_disk), used(s.diskTotalKb, s.diskUsedKb, s.diskUsedKb >= 0), s.diskFrac(), x, r, y);
        text(c, Texts.get(R.string.bar_network), x, y + 15, 12, REG, Palette.SUBTEXT0, false);
        text(c, "↓ " + MachineStats.rate(s.rxBps) + "    ↑ " + MachineStats.rate(s.txBps), x + NAME_W, y + 15, 12, M, Palette.TEXT, false);
        y += ROW;
        return y + PAD - 6 - top;
    }

    /** "10G / 23G" */
    private static String used(long total, long used, boolean known) {
        if (total <= 0 || !known) return "—";
        return MachineStats.size(used) + " / " + MachineStats.size(total);
    }

    /** 한 줄: 이름 | 막대 | 숫자 (오른쪽 맞춤) */
    private static float row(PaintOps c, String name, String value, double frac, float x, float r, float y) {
        text(c, name, x, y + 15, 12, REG, Palette.SUBTEXT0, false);
        MeterPaint.bar(c, x + NAME_W, y + 8, r - VALUE_W - 8, 7, frac * 100);
        text(c, value, r, y + 15, 12, M, Palette.TEXT, true);
        return y + ROW;
    }

    private static void text(PaintOps c, String s, float x, float base, float size, PocketopPaint.Weight w, int color, boolean right) {
        c.text(s, x, base, size, w, color, right);
    }
}
