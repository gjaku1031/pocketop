package io.github.gjaku1031.pocketop.connect;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 연결 창의 머신 한 줄 (#372, 사용자 12-05: 두 줄·열 맞춤). 1줄 = 상태 점 · 이름 · 오른쪽에 지연({@link #right}),
 * 2줄 = 고정 폭 열 {@link #COLUMNS}: 주소 · Tailscale · OS · CPU · RAM ({@link #columns}). 모르는 값은 같은 자리에 {@link #UNKNOWN}.
 * 안드로이드 API 를 쓰지 않는다 (MachineLinesTest).
 */
public final class MachineLines {
    private MachineLines() { }

    /** 2줄 열 이름 (차례대로) */
    @NotShown("열의 차례. 화면에는 값만 나온다")
    public static final String[] COLUMNS = {"주소", "Tailscale", "OS", "CPU", "RAM"};
    /** 모르는 값의 자리표시 */
    public static final String UNKNOWN = "—";

    /** 1줄 오른쪽: "38ms" · "됨"(지연 모름) · "닿지 않음" … · 아직 확인 전이면 {@link #UNKNOWN} */
    public static String right(SshCheck.State state, long latencyMs) {
        if (state == null || state == SshCheck.State.CHECKING) return UNKNOWN;
        if (state == SshCheck.State.OK) return latencyMs >= 0 ? latencyMs + "ms" : state.text();
        return state.text();
    }

    /**
     * 2줄 열들. Windows 는 OS 열에 'Windows' 이고 CPU·RAM 은 비운다 (값을 읽지 않는다: 그 글이 옆 열까지 쓴다)
     * @param address ssh 가 실제로 붙는 주소 ({@code ssh -G} 의 hostname, 모르면 null)
     * @param s 머신 값 (못 받았으면 null)
     */
    public static String[] columns(String address, MachineStats s, boolean windows) {
        String[] c = new String[COLUMNS.length];
        c[0] = address == null || address.isEmpty() ? UNKNOWN : address;
        c[1] = s == null || s.tsIp.isEmpty() ? UNKNOWN : s.tsIp + (s.tsPath != MachineStats.Path.UNKNOWN ? " " + s.tsPath.text() : "");
        if (windows) {
            c[2] = "Windows";
            c[3] = "";
            c[4] = "";
            return c;
        }
        c[2] = s == null || s.os.isEmpty() ? UNKNOWN : s.os;
        c[3] = s == null || Double.isNaN(s.cpu) ? UNKNOWN : "CPU " + MachineStats.pct(s.cpu);
        c[4] = s == null || Double.isNaN(s.memFrac()) ? UNKNOWN : "RAM " + MachineStats.pct(s.memFrac());
        return c;
    }
}
