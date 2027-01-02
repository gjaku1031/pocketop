package io.github.gjaku1031.pocketop.backup;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.gjaku1031.pocketop.guest.Guest;

/**
 * 백업 안의 우분투를 지금 앱의 자리로 옮기는 규칙. 백업을 만든 앱의 패키지 이름은 머리표에서 받는다: 코드에 적어 둔 이름은 없다.
 * <ul>
 * <li><b>링크</b>: 훅은 절대 링크를 폰의 진짜 경로({@code …/files/linuxfs/usr/…})로 만들고 읽을 때 앞부분을 뗀다. 그래서 게스트 tar 가 담은
 * 백업에는 {@code /usr/…} 로 들어 있다. 그대로 풀면 훅을 거치지 않는 접근(ld.so, 폴더 안에서 상대 이름으로 열기)이 폰의 /usr 를 찾아 실패하므로
 * 지금 앱의 우분투 경로를 다시 붙인다. 떼지 못하고 남은 이전 앱의 경로도 지금 앱의 것으로 바꾼다.</li>
 * <li><b>일반 파일</b>: 고치지 않고, 이전 앱의 경로가 든 파일을 세어 알린다. 고치는 것은 우리가 만든 상단바 위젯의 이름 하나다 ({@link #renameWidget}).</li>
 * </ul>
 * 이름은 UTF-8 이 아닐 수 있어 바이트로 다룬다 (글은 ISO-8859-1 로 오간다, F-30).
 */
final class Relocation {
    /** 게스트 경로 {@code /run/pocketop} 이 묶인 폰 쪽 폴더 ({@code guest.LinuxRuntime.binds}) */
    private static final String RUN = "/run/pocketop", RUN_DIR = "/.wayland-rt";
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");
    /** 앱 데이터 폴더를 부르는 이름들: /data/data, 사용자마다의 /data/user/N, 옮긴 저장소 */
    private static final Pattern APP_DIR = Pattern.compile("/(?:data/data|data/user/\\d+|mnt/expand/[^/]+/user/\\d+)/([^/]+)(/.*)?", Pattern.DOTALL);
    /** 데스크탑의 배치 파일 (홈 기준). 위젯을 패키지 이름으로 가리킨다 */
    static final String LAYOUT = ".config/plasma-org.kde.plasma.desktop-appletsrc";
    /** 이름을 남길 파일 수: 알림 파일이 끝없이 커지지 않게. 수는 모두 센다 */
    private static final int MAX_LISTED = 2000;

    private final String to, files;
    /** 심링크가 이 아래를 가리키면 호스트(폰)의 것을 보라는 뜻이라 절대 경로로 둔다 */
    @android.annotation.SuppressLint("SdCardPath")   // 폰의 저장소를 여는 경로가 아니라, 게스트 심링크의 대상 문자열과 견주는 목록이다
    private static final String[] HOST = {"/proc", "/dev", "/sys", "/sdcard", "/storage", "/data", "/system", "/vendor", "/apex",
            "/system_ext", "/product", "/odm", "/linkerconfig", "/mnt"};

    private String from;
    private Finder finder;
    /** 이전 앱의 경로가 든 파일의 이름 (tar 이름 그대로) */
    private final List<byte[]> stale = new ArrayList<>();
    private int staleCount;

    /**
     * @param to    지금 앱의 패키지 이름
     * @param files 지금 앱의 filesDir. 훅은 커널이 답하는 진짜 경로와 견주므로 링크를 푼 경로여야 한다
     */
    Relocation(String to, String files) { this.to = to; this.files = files; }

    /** 머리표의 패키지 이름. null 이면 모른다 (머리표가 없던 예전 백업) */
    void from(String pkg) throws IOException {
        from = name(pkg);
        finder = moved() ? new Finder(("/" + pkg + "/files").getBytes(StandardCharsets.US_ASCII)) : null;
    }

    /** 머리표의 패키지 이름이 앱의 이름인지 본다 (남이 쓴 값이고, 경로에 붙인다) */
    static String name(String pkg) throws IOException {
        if (pkg != null && !PACKAGE.matcher(pkg).matches()) throw new IOException("백업의 패키지 이름이 이상함");
        return pkg;
    }

    /** 다른 앱이 만든 백업인가 */
    boolean moved() { return from != null && !from.equals(to); }

    /** 우분투 안 링크의 대상 → 이 앱에서의 대상 */
    byte[] link(byte[] target) {
        String t = new String(target, StandardCharsets.ISO_8859_1);
        if (!t.startsWith("/")) return target;
        Matcher m = APP_DIR.matcher(t);
        if (m.matches()) {
            if (!m.group(1).equals(from) && !m.group(1).equals(to)) return target;
            String rest = m.group(2);
            return bytes(files.substring(0, files.lastIndexOf('/')) + (rest == null ? "" : rest));
        }
        if (under(t, RUN)) return bytes(files + RUN_DIR + t.substring(RUN.length()));
        for (String h : HOST) if (under(t, h)) return target;
        return bytes(files + "/" + BackupEntries.GUEST_DIR + (t.equals("/") ? "" : t));
    }

    private static boolean under(String path, String dir) { return path.equals(dir) || path.startsWith(dir + "/"); }
    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.ISO_8859_1); }

    /** 일반 파일 하나의 내용이 시작된다 */
    void fileBegins() { if (finder != null) finder.reset(); }

    /** 그 내용의 다음 조각 */
    void fileData(byte[] b, int n) { if (finder != null) finder.feed(b, n); }

    void fileEnds(byte[] name) {
        if (finder == null || !finder.found) return;
        staleCount++;
        if (stale.size() < MAX_LISTED) stale.add(name);
    }

    /** 이전 앱의 경로가 든 파일 수 */
    int staleCount() { return staleCount; }

    /**
     * 우리 상단바 위젯의 이름은 {@code <패키지>.bar} 다 (guest/rootfs 의 plasmoids): 그대로 두면 새 앱의 위젯·배치 스크립트가 이 위젯을 못 알아보고
     * 이전 앱이 남긴 옛 위젯이 계속 뜬다. 배치 파일 하나에서 그 이름만 바꾸고, 바꾸기 전 파일을 {@code .before-import} 로 남긴다.
     * @param root 풀어 놓은 우분투
     * @return 바꿨으면 true
     */
    boolean renameWidget(File root) throws IOException {
        if (!moved()) return false;
        File home = new File(root, "home/" + Guest.USER), f = new File(home, LAYOUT);
        if (!Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS) || !new Backup.SafeDirs(root).safe(f.getParentFile())) return false;
        String old = new String(Files.readAllBytes(f.toPath()), StandardCharsets.ISO_8859_1);
        String now = old.replaceAll("(?<![A-Za-z0-9_.-])" + Pattern.quote(from + ".bar") + "(?![A-Za-z0-9_.-])", Matcher.quoteReplacement(to + ".bar"));
        if (now.equals(old)) return false;
        Files.copy(f.toPath(), new File(f.getPath() + ".before-import").toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
        Files.write(f.toPath(), bytes(now));
        return true;
    }

    /** 조각으로 흘러오는 내용에서 글 하나를 찾는다 (조각 경계에 걸쳐도). 수 GB 를 지나가므로 Horspool 로 건너뛴다 */
    static final class Finder {
        private final byte[] want;
        private final int[] shift = new int[256];
        private byte[] win = new byte[0];
        private int kept;
        boolean found;

        Finder(byte[] want) {
            this.want = want;
            Arrays.fill(shift, want.length);
            for (int i = 0; i < want.length - 1; i++) shift[want[i] & 0xff] = want.length - 1 - i;
        }

        void reset() { kept = 0; found = false; }

        void feed(byte[] b, int n) {
            if (found) return;
            if (win.length < kept + n) win = Arrays.copyOf(win, kept + n);
            System.arraycopy(b, 0, win, kept, n);
            int end = kept + n, last = want.length - 1;
            for (int i = last; i < end; i += shift[win[i] & 0xff]) {
                int k = 0;
                while (k <= last && win[i - k] == want[last - k]) k++;
                if (k > last) { found = true; return; }
            }
            kept = Math.min(last, end);
            System.arraycopy(win, end - kept, win, 0, kept);
        }
    }

    /** 글과 파일 이름(바이트 그대로)을 이은 알림 파일의 내용 */
    byte[] report(String head, String filesTitle) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] h = head.getBytes(StandardCharsets.UTF_8);
        out.write(h, 0, h.length);
        if (staleCount == 0) return out.toByteArray();
        byte[] t = ("\n" + filesTitle + "\n").getBytes(StandardCharsets.UTF_8);
        out.write(t, 0, t.length);
        for (byte[] name : stale) {
            int off = BackupEntries.GUEST_DIR.length();   // "linuxfs/home/…" → "/home/…"
            out.write(name, off, name.length - off);
            out.write('\n');
        }
        return out.toByteArray();
    }
}
