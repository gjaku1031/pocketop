package io.github.gjaku1031.pocketop.herdr;

import io.github.gjaku1031.pocketop.guest.HerdrHome;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 게스트 herdr 를 쓰게 Pocketop 이 게스트 파일에 하는 글 고치기 (ADR-0029 결정 1·5, #332). 파일을 읽고 쓰는 일은 {@link GuestHerdr}.
 * 모두 "바꿀 것이 없으면 같은 글" 을 돌려준다: 부르는 쪽은 같으면 쓰지 않는다. 안드로이드 API 를 쓰지 않는다 (HerdrGuestTextTest).
 */
public final class HerdrGuestText {
    private HerdrGuestText() { }

    /** 게스트에 herdr 가 없을 때 받는 곳: GitHub 릴리스의 최신 안정판(미리보기 판은 latest 가 아니다), linux aarch64 */
    public static final String RELEASE_URL = "https://github.com/herdrdev/herdr/releases/latest/download/herdr-linux-aarch64";

    // ================= ~/.ssh/config: 예전 Pocketop 블록 지우기 =================
    /** 예전 판이 쓰던 머신 블록의 처음·끝 표시 줄 (머신 기록으로 Host 를 다시 쓰던 때, 지금은 쓰지 않는다) */
    @NotShown("게스트 파일에 쓰는 표시 줄과 주석")
    static final String OLD_SSH_START = "# >>> Pocketop 터미널 머신", OLD_SSH_END = "# <<< Pocketop 터미널 머신";

    /**
     * 예전 Pocketop 이 ~/.ssh/config 맨 위에 넣던 블록만 지운 글 (#332 단순화: ssh 는 사용자의 설정 그대로). 블록 앞뒤의 사용자 줄은 그대로 두고,
     * 블록을 넣을 때 뒤에 붙였던 빈 줄 하나만 같이 지운다. 끝 표시가 없으면(누가 지웠으면) 처음 표시 줄만 지운다
     */
    public static String withoutOldSshBlock(String old) {
        int s = lineStart(old, OLD_SSH_START);
        if (s < 0) return old;
        int e = lineStart(old.substring(s), OLD_SSH_END);
        int cut;
        if (e < 0) cut = lineEnd(old, s);
        else cut = lineEnd(old, s + e);
        String after = old.substring(cut);
        if (after.startsWith("\n")) after = after.substring(1);
        return old.substring(0, s) + after;
    }

    // ================= ~/.config/herdr/config.toml: 터미널 알림 =================
    private static final Pattern TOAST_HEADER = Pattern.compile("^\\s*\\[\\s*ui\\s*\\.\\s*toast\\s*]\\s*(#.*)?$");
    private static final Pattern ANY_HEADER = Pattern.compile("^\\s*\\[.*$");
    private static final Pattern DELIVERY = Pattern.compile("^\\s*delivery\\s*=.*$");
    /** 다른 꼴로 적은 같은 값 ([ui] 아래 toast.delivery, 맨 위 ui.toast.delivery, 인라인 표 toast = {...}) */
    private static final Pattern DELIVERY_ELSEWHERE = Pattern.compile("^\\s*(ui\\s*\\.\\s*)?toast\\s*(\\.\\s*delivery\\s*=|=\\s*\\{).*$");
    static final String TOAST_LINE = "delivery = \"terminal\"";

    /**
     * herdr 알림을 바깥 터미널(Pocketop)로 받게 하는 설정 (ADR-0029 결정 5): {@code [ui.toast]} 에 {@code delivery = "terminal"}.
     * 사용자가 delivery 를 이미 정했으면(어떤 값이든, 주석이 아닌 줄) 그대로 둔다: 사용자가 고른 것이다.
     * 없으면 그 줄만 넣는다: [ui.toast] 가 있으면 머리 줄 바로 아래, 없으면 파일 끝에 [ui.toast] 와 함께. 그 밖의 글은 건드리지 않는다
     */
    public static String withTerminalToast(String old) {
        List<String> lines = new ArrayList<>(Arrays.asList(old.split("\n", -1)));
        for (String l : lines) if (DELIVERY_ELSEWHERE.matcher(l).matches()) return old;
        int header = -1;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (header < 0) {
                if (TOAST_HEADER.matcher(l).matches()) header = i;
                continue;
            }
            if (ANY_HEADER.matcher(l).matches()) break;   // [ui.toast] 의 끝
            if (DELIVERY.matcher(l).matches()) return old;
        }
        if (header >= 0) {
            lines.add(header + 1, TOAST_LINE);
            return String.join("\n", lines);
        }
        String body = old;
        if (!body.isEmpty() && !body.endsWith("\n")) body += "\n";
        return body + (body.isEmpty() ? "" : "\n") + "[ui.toast]\n" + TOAST_LINE + "\n";
    }

    // ================= ~/.bashrc: 머신 이름 alias =================
    /** 이 판의 블록 표시 줄과, 잠깐 쓴 대상 이름 블록(2f288c1f 빌드, 지우기만 한다). 첫 줄은 쓰던 홈인지 가르는 표시이기도 하다 ({@link HerdrHome}) */
    @NotShown("게스트 파일에 쓰는 표시 줄과 주석")
    static final String BASH_START = HerdrHome.BASH_START, BASH_END = "# <<< Pocketop: herdr alias <<<";
    @NotShown("게스트 파일에 쓰는 표시 줄과 주석")
    static final String OLD_BASH_START = HerdrHome.OLD_BASH_START, OLD_BASH_END = "# <<< Pocketop: herdr 대상";
    /** 셸이 뜰 때마다 읽는 alias 만들기 (원본 guest/assets/linux/pocketop-herdr-aliases, 앱이 켤 때마다 쓴다) */
    public static final String ALIASES = "/usr/local/lib/pocketop/herdr-aliases.sh";
    /** 켜 둔 셸이 폰의 시간대를 따르게 (원본 guest/assets/linux/pocketop-timezone, #61) */
    static final String TIMEZONE = "/usr/local/lib/pocketop/timezone.sh";
    @NotShown("게스트 파일에 쓰는 표시 줄과 주석")
    static final String BASH_BLOCK = BASH_START + "\n"
            + "# ~/.ssh/config 의 Host 이름마다 alias <이름>='pocketop-herdr <이름>' (같은 이름의 명령이 있으면 건너뜀)\n"
            + "[ -r " + ALIASES + " ] && . " + ALIASES + "\n"
            + "[ -r " + TIMEZONE + " ] && . " + TIMEZONE + "\n"
            + BASH_END + "\n";

    /**
     * 게스트 셸에서 머신 이름만 치면 herdr 가 그 머신에 붙게 (사용자 12-05: {@code dev} → {@code herdr --remote dev}).
     * 블록은 alias 를 만드는 스크립트를 읽기만 한다: ~/.ssh/config 를 고친 뒤 새 셸에서 바로 맞는다.
     * 표시 줄 사이만 Pocketop 것이고 파일 끝에 둔다. 잠깐 쓴 대상 이름 블록은 지운다
     */
    public static String withAliasBlock(String old) {
        String rest = withoutAliasBlock(old);
        if (!rest.isEmpty() && !rest.endsWith("\n")) rest += "\n";
        String now = rest + BASH_BLOCK;
        return now.equals(old) ? old : now;
    }

    /** 우리 블록을 뺀 글 */
    public static String withoutAliasBlock(String old) { return cutBlock(cutBlock(old, OLD_BASH_START, OLD_BASH_END), BASH_START, BASH_END); }

    /** 처음 표시로 시작하는 줄부터 끝 표시로 시작하는 줄까지 지운 글 (끝 표시가 없으면 처음 줄만) */
    private static String cutBlock(String text, String start, String end) {
        int s = lineStart(text, start);
        if (s < 0) return text;
        int e = lineStart(text.substring(s), end);
        int cut = e < 0 ? lineEnd(text, s) : lineEnd(text, s + e);
        return text.substring(0, s) + text.substring(cut);
    }

    // ================= 줄 찾기 =================
    /** text 안에서 줄 첫머리가 prefix 로 시작하는 첫 줄의 시작 자리 (없으면 -1) */
    private static int lineStart(String text, String prefix) {
        int from = 0;
        while (true) {
            int i = text.indexOf(prefix, from);
            if (i < 0) return -1;
            if (i == 0 || text.charAt(i - 1) == '\n') return i;
            from = i + 1;
        }
    }

    /** at 이 든 줄의 끝 다음 자리 (줄바꿈 포함, 마지막 줄이면 글 끝) */
    private static int lineEnd(String text, int at) {
        int nl = text.indexOf('\n', at);
        return nl < 0 ? text.length() : nl + 1;
    }
}
