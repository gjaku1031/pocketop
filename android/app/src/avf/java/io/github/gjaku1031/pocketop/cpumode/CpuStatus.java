package io.github.gjaku1031.pocketop.cpumode;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.cpulimit.CpuChoice.Look;
import io.github.gjaku1031.pocketop.cpulimit.CpuDesk;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** {@code pocketop cpu status} 의 글. 낮추고 있는지는 절전 모드로 말하고, 클럭 한도는 곁에만 적는다: 폰이 뜨거울 때 스스로 낮춘 값과 섞인다 */
final class CpuStatus {
    private CpuStatus() { }

    /**
     * @param look  고른 것과 짧은 상태
     * @param state {@link CpuDesk#state} 의 글. 상주가 답하지 않았으면 빈 글
     * @return 여러 줄의 상태
     */
    static String text(Look look, String state) {
        StringBuilder b = new StringBuilder(Texts.get(R.string.cpu_is, Texts.get(look.cool() ? R.string.cpu_cool : R.string.cpu_normal)));
        if (look.sub() != null) b.append('\n').append(look.sub());
        List<String> before = new ArrayList<>(), now = new ArrayList<>();
        for (String l : state.split("\n")) {
            String[] w = l.trim().split(" ");
            if (w.length == 2 && w[0].equals(CpuDesk.SAVER)) b.append('\n').append(Texts.get(w[1].equals("1") ? R.string.cpu_saver_on : R.string.cpu_saver_off));
            else if (w.length == 4 && w[0].equals(CpuDesk.CLOCK)) {
                if (!w[2].equals("0")) before.add(mhz(w[1], w[2]));
                now.add(mhz(w[1], w[3]));
            }
        }
        b.append('\n').append(now.isEmpty() ? Texts.get(R.string.cpu_clocks_unknown) : Texts.get(R.string.cpu_clocks, String.join(", ", now)));
        if (state.startsWith(CpuDesk.HELD) && !before.isEmpty()) b.append('\n').append(Texts.get(R.string.cpu_clocks_before, String.join(", ", before)));
        return b.toString();
    }

    private static String mhz(String policy, String khz) { return "cpu" + policy + " " + (khz.matches("[1-9]\\d{0,8}") ? String.format(Locale.ROOT, "%d", Long.parseLong(khz) / 1000) : "?"); }
}
