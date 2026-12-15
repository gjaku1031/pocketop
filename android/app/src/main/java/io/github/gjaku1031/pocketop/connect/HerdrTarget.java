package io.github.gjaku1031.pocketop.connect;

import java.util.function.IntPredicate;
import java.util.regex.Pattern;

/**
 * 지금 붙은 herdr (#372). 게스트 {@code pocketop-herdr} 가 herdr 를 띄우기 전에 {@code /run/pocketop/herdr-target} 에 한 줄을 더하고
 * herdr 가 끝나면 그 줄만 뺀다: 머신에 붙으면 "&lt;머신&gt; &lt;셸 pid&gt; &lt;터미널&gt;", 로컬 세션이면 "{@value #LOCAL} &lt;셸 pid&gt; &lt;터미널&gt;".
 * 터미널은 그 셸을 띄운 곳 ({@code POCKETOP_TERM}: 앱이 폰 터미널 셸 환경에 넣는 {@value #PHONE}, 데스크탑 세션(pocketop-desktop)이 내보내는 {@value #DESKTOP}).
 * 줄은 붙은 차례로 쌓이고 살아 있는 마지막 줄이 지금 붙은 것이다 (#412): 데스크탑 터미널의 탭 여럿·폰 터미널이 함께 붙어도
 * 마지막 것이 끝나면 그 앞에 붙어 아직 도는 것으로 돌아간다. 위 막대의 머신 칩·알림 패인 찾기(머신을 모르는 알림)가 읽는다.
 * 모니터 터미널(옛 {@code monitor} 줄)은 #412 ② 에서 없앴다: 그 줄은 읽을 때 버린다 (옛 판이 남긴 표시, ADR-0031 결정 4).
 * 셸이 죽어 남은 줄은 pid 로 걸러 낸다 ({@link #STALE}). 안드로이드 API 를 쓰지 않는다 (HerdrTargetTest).
 */
public final class HerdrTarget {
    /** 게스트 /run/pocketop 안 파일 이름 (원본 guest/assets/linux/pocketop-herdr) */
    public static final String FILE = "herdr-target";
    /** 로컬 herdr 세션의 표시 */
    public static final String LOCAL = "@local";
    /** 파일은 있는데 쓴 셸이 죽었다 (지워도 된다) */
    public static final String STALE = "";
    /** 폰 터미널(로컬 터미널)의 POCKETOP_TERM 값 (원본 PocketopActivity.newLocalTerminal) */
    public static final String PHONE = "phone";
    /** 데스크탑의 터미널의 POCKETOP_TERM 값 (원본 guest/assets/linux/pocketop-desktop.sh, #412) */
    public static final String DESKTOP = "desktop";
    /** 셸에 그대로 쳐도 되는 머신 이름 ({@link SshHosts} 와 같은 꼴) */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]*");

    private HerdrTarget() { }

    /**
     * 파일 글 → 붙은 것 (폰 터미널·데스크탑 터미널 어디든, #412): 살아 있는 마지막 줄의 머신 이름 또는 {@link #LOCAL}.
     * 맞는 줄은 있는데 쓴 셸이 모두 죽었으면 {@link #STALE}, 글이 없거나 맞는 줄이 없으면 null.
     * 꼴이 틀린 줄·모르는 터미널(옛 monitor 포함) 줄은 건너뛴다
     * @param alive pid 가 살아 있나 (폰에서는 /proc/&lt;pid&gt; 가 있나: 게스트 프로세스도 같은 사용자라 보인다)
     */
    public static String parse(String text, IntPredicate alive) {
        if (text == null) return null;
        String[] lines = text.split("\n");
        boolean stale = false;
        for (int i = lines.length - 1; i >= 0; i--) {
            String a = line(lines[i], alive);
            if (a == null) continue;
            if (!a.equals(STALE)) return a;
            stale = true;
        }
        return stale ? STALE : null;
    }

    /** 한 줄 → 머신·{@link #LOCAL}·{@link #STALE}(셸이 죽음), 꼴이 틀렸거나 모르는 터미널이면 null */
    private static String line(String text, IntPredicate alive) {
        String[] f = text.trim().split("\\s+");
        if (f.length < 2 || f.length > 3 || !(f[0].equals(LOCAL) || NAME.matcher(f[0]).matches())) return null;
        if (f.length == 3 && !(f[2].equals(PHONE) || f[2].equals(DESKTOP))) return null;
        int pid;
        try { pid = Integer.parseInt(f[1]); } catch (NumberFormatException e) { return null; }
        if (pid <= 0) return null;
        return alive.test(pid) ? f[0] : STALE;
    }

    /** 머신 칩이 보일 머신 (머신에 붙었을 때만, 아니면 null) */
    public static String machine(String attached) {
        return attached == null || attached.isEmpty() || attached.equals(LOCAL) ? null : attached;
    }

    /** herdr 에 붙어 있나 (머신이든 로컬이든) */
    public static boolean inHerdr(String attached) { return attached != null && !attached.isEmpty(); }
}
