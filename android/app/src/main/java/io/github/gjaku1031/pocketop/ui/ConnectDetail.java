package io.github.gjaku1031.pocketop.ui;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.connect.MachineCheck;
import io.github.gjaku1031.pocketop.connect.MachineLines;
import io.github.gjaku1031.pocketop.connect.SshCheck;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 데스크탑 위 막대의 연결 칩을 누르면 뜨는 연결 목록 창 (#421 모양, 보기만 #412 ②·사용자 12-07). 목록은 게스트 ~/.ssh/config 의 머신이다.
 * 머신마다 높이가 같은 두 줄: 1줄 상태 점 · 이름 · 지연, 2줄 주소 · Tailscale · OS · CPU · RAM 열 ({@link MachineLines}). 모르는 값은 같은 자리에 —.
 * 지금 붙어 있는 머신이 맨 위(강조, '붙어 있음'), 닿지 않는 머신은 맨 아래(흐리게). 창 아래 작은 꼬리 줄은 마지막 확인 시각.
 * <p>
 * 고르지 않는다: 줄을 눌러도 붙지 않는다 (머신은 데스크탑 터미널에서 이름을 쳐서 붙는다, #422). 그래서 누를 줄의 자리(rows·host)를 넘기지 않는다.
 * 그리기는 {@link #render} 하나 (옛 모니터 터미널 연결 창 #372 와 같은 자리·크기). 안드로이드 API 를 쓰지 않는다 (DesktopBarTest).
 */
public final class ConnectDetail {
    private ConnectDetail() { }

    /** 창 너비, 머신 한 줄(두 줄) 높이, 꼬리 줄 높이, 위아래 여백 */
    public static final float W = 580, ROW_H = 46, FOOT_H = 26, PAD = 6;
    /** 2줄 열의 시작 x (글 왼쪽 기준). 차례는 {@link MachineLines#COLUMNS} */
    static final float[] COL_X = {0, 135, 262, 396, 466};
    /** 보이는 머신 수 상한 ({@code MachineDirectory.MAX_HOSTS} 와 같다) */
    public static final int MAX_ROWS = 8;
    private static final String DOT = "●";
    private static final PocketopPaint.Weight REG = PocketopPaint.Weight.REGULAR, M = PocketopPaint.Weight.MEDIUM;

    /** 머신 한 줄 */
    public static final class Row {
        final String host;
        /** 상태 점 색, 오른쪽 글과 그 색 (0 = 기본) */
        final int dot, rightColor;
        final String right;
        /** 2줄 열 ({@link MachineLines#columns}) */
        final String[] cols;
        /** 흐리게 (닿지 않음·인증 실패·Windows) · 지금 붙은 머신 */
        final boolean dim, here;

        Row(String host, int dot, String right, int rightColor, String[] cols, boolean dim, boolean here) {
            this.host = host; this.dot = dot; this.right = right; this.rightColor = rightColor; this.cols = cols; this.dim = dim; this.here = here;
        }

        /** 마지막 확인 값(info, 아직이면 null)으로 한 줄. attached = 지금 붙은 머신 (없으면 null) */
        public static Row of(String host, MachineCheck.Info info, String attached) {
            SshCheck.State st = info == null ? null : info.check.state;
            int c;
            if (st == null) c = Palette.OVERLAY0;
            else switch (st) {
                case OK: c = Palette.GREEN; break;
                case AUTH: case HOST_KEY: c = Palette.YELLOW; break;
                case UNREACHABLE: c = Palette.RED; break;
                default: c = Palette.OVERLAY0; break;
            }
            boolean windows = info != null && info.windows;
            return new Row(host, c, MachineLines.right(st, info == null ? -1 : info.latencyMs),
                    st == SshCheck.State.OK ? Palette.SUBTEXT0 : st == null ? 0 : c,
                    info == null ? MachineLines.columns(null, null, false) : MachineLines.columns(info.address, info.stats, windows),
                    windows || (st != null && st != SshCheck.State.OK), host.equals(attached));
        }

        /** 그림을 바꾸는 칸을 이은 글 (같으면 같은 그림): 값이 바뀔 때만 다시 그리려고 */
        String key() { return host + '|' + dot + '|' + right + '|' + rightColor + '|' + String.join("\u0002", cols) + '|' + dim + here; }
    }

    /**
     * 보일 차례: 붙은 머신 → 그 밖 → 닿지 않음·인증 실패. 상한 {@link #MAX_ROWS} 까지 (넘는 것은 꼬리의 '외 n개').
     * 창을 열 때 한 번 정하고 열린 동안 바꾸지 않는다 (줄이 움직이지 않게, #372)
     */
    public static List<String> order(List<String> hosts, Function<String, MachineCheck.Info> info, String attached) {
        List<String> top = new ArrayList<>(), mid = new ArrayList<>(), bottom = new ArrayList<>();
        for (String h : hosts.size() > MAX_ROWS ? hosts.subList(0, MAX_ROWS) : hosts) {
            MachineCheck.Info i = info.apply(h);
            if (h.equals(attached)) top.add(h);
            else if (i != null && i.check.state != SshCheck.State.OK) bottom.add(h);
            else mid.add(h);
        }
        top.addAll(mid);
        top.addAll(bottom);
        return top;
    }

    /** 그림을 바꾸는 값을 모두 이은 글 (DesktopBarFeed 가 같으면 다시 그리지 않는다) */
    public static String key(List<Row> rows, int hidden, long checkedAt) {
        StringBuilder b = new StringBuilder().append(hidden).append('@').append(checkedAt);
        for (Row r : rows) b.append('\u0001').append(r.key());
        return b.toString();
    }

    /**
     * 창 안쪽을 (l, top) 에서 그리고 높이를 돌려준다 (틀은 부르는 쪽, {@link DesktopBar#panel}).
     * @param rows      보일 줄 (비면 '머신 없음')
     * @param hidden    상한을 넘어 못 보인 머신 수
     * @param checkedAt 마지막으로 확인한 때 (벽시계 ms, 아직이면 0)
     */
    public static float render(PaintOps p, float l, float top, List<Row> rows, int hidden, long checkedAt) {
        float r = l + W, y = top + PAD, textL = l + 34, textR = r - 14;
        if (rows.isEmpty()) {
            p.text(Texts.get(R.string.bar_no_hosts), textL, y + 26, 14, M, Palette.OVERLAY0, false);
            y += 42;
        }
        for (Row row : rows) {
            if (row.here) p.fillRound(l + 5, y + 1, r - 5, y + ROW_H - 1, 8, Palette.SURFACE0);
            float base1 = y + 19;
            p.text(DOT, l + 14, base1 - 1, 10, REG, row.dot, false);
            p.text(row.host, textL, base1, 14, M, row.dim ? Palette.OVERLAY0 : Palette.TEXT, false);
            if (row.here) p.text(Texts.get(R.string.bar_here), textL + p.measure(row.host, 14, M) + 8, base1, 11, REG, Palette.GREEN, false);
            if (!row.right.isEmpty())
                p.text(row.right, textR, base1, 13, M, row.dim ? Palette.OVERLAY0 : row.rightColor != 0 ? row.rightColor : Palette.SUBTEXT0, true);
            int color = row.dim ? Palette.SURFACE1 : Palette.SUBTEXT0;
            float base2 = y + 37;
            for (int k = 0; k < row.cols.length && k < COL_X.length; k++) {
                String s = row.cols[k];
                if (s == null || s.isEmpty()) continue;
                // 다음으로 글이 있는 열 앞까지 쓸 수 있다
                float limit = textR;
                for (int j = k + 1; j < row.cols.length && j < COL_X.length; j++)
                    if (row.cols[j] != null && !row.cols[j].isEmpty()) { limit = textL + COL_X[j] - 8; break; }
                float x = textL + COL_X[k];
                p.text(p.fit(s, limit - x, 12, REG), x, base2, 12, REG, color, false);
            }
            y += ROW_H;
        }
        if (hidden > 0) {
            p.text(Texts.get(R.string.bar_more, hidden), textL, y + FOOT_H / 2f + 5, 12, REG, Palette.OVERLAY0, false);
            y += FOOT_H;
        }
        p.text(checkedAt == 0 ? Texts.get(R.string.bar_checking) : TopBarLine.time(checkedAt), textL, y + FOOT_H / 2f + 5, 12, REG, Palette.OVERLAY0, false);
        y += FOOT_H;
        return y + PAD - top;
    }
}
