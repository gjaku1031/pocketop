package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 이름을 바꾸기 전(앱 0.5.4 전)의 우분투를 지금 이름으로 한 번 옮긴다 (#201). 옛 이름의 링크나 별칭은 남기지 않고, 내용은 잃지 않는다.
 * <ul>
 * <li>설치 상태 {@code /var/lib/deck} → {@code /var/lib/pocketop} ({@link #moveState}: 상태를 읽기 전에, 폴더째 이름만 바꾼다)</li>
 * <li>사람의 설정 {@code ~/.config/deck/*} → {@code ~/.config/pocketop/}. 같은 이름이 이미 있으면 옛것을 {@code 이름.before-0.5.4} 로 둔다</li>
 * <li>홈의 실행 항목·자동 시작 {@code deck-*.desktop} → {@code pocketop-*.desktop} (사람이 끈 것은 그대로 꺼진 채)</li>
 * <li>KDE 설정·셸 설정·Claude 설정에 적힌 우리 이름 ({@link #TOKENS}): 단축키 묶음, 패널 테마, Plasma 갱신 스크립트의 '돌았음' 기록,
 *     입력기, ~/.bashrc 의 우리 블록, MCP 다리의 경로. 기록을 옮기지 않으면 갱신 스크립트가 다시 돌아 사람이 고친 패널이 처음으로 돌아간다</li>
 * <li>앱과 게스트 스크립트가 만들어 쓰는 파일 ({@link #RENAMED}). 앱이 APK 에서 놓던 파일은 {@link RetiredFiles} 가 해시로 치운다</li>
 * <li>호스트 이름이 바뀌어 Chrome 이 '다른 컴퓨터가 쓰는 프로필' 로 보는 잠금</li>
 * </ul>
 * 다 하면 표시({@value #DONE})를 적는다. 하다 실패하면 적지 않고 다음에 다시 한다 (한 일은 다시 해도 같다).
 * 두 프로세스(메인·:wayland)가 함께 부를 수 있어 파일 잠금으로 하나씩 한다. 0.6 에서 걷는다. 안드로이드 API 를 쓰지 않는다 (GuestRenameTest).
 * 우분투 폴더는 java.nio 의 Path 로만 나열한다: File 의 나열은 UTF-8 이 아닌 이름에서 프로세스가 죽는다 (F-30).
 */
@NotShown("옮긴 기록은 LinuxRuntime 이 로그에만 남긴다")
public final class GuestRename {
    static final String OLD_STATE = "var/lib/deck", STATE = "var/lib/pocketop";
    /** 옮기기를 끝낸 우분투의 표시 (상태 폴더 안이라 우분투를 새로 깔거나 백업을 풀면 같이 바뀐다) */
    static final String DONE = STATE + "/renamed-0.5.4";
    /** 같은 이름이 새 자리에 이미 있을 때 옛것에 붙이는 꼬리 */
    static final String LEFT = ".before-0.5.4";

    /** 앱과 게스트 스크립트가 만들어 쓰는 파일: 옛 자리 → 새 자리. 새 자리가 이미 있으면 옛것만 지운다 */
    static final String[][] RENAMED = {
            {"etc/apt/preferences.d/deck-libc6-hold", "etc/apt/preferences.d/pocketop-libc6-hold"},       // pocketop-glibc-patch
            {"etc/opt/chrome/policies/managed/deck-memory.json", "etc/opt/chrome/policies/managed/pocketop-memory.json"},   // pocketop-chrome
            {"usr/local/share/applications/deck-ime.desktop", "usr/local/share/applications/pocketop-ime.desktop"},   // pocketop-desktop
            {"etc/deck/pulse.pa", "etc/pocketop/pulse.pa"},   // 앱 (GuestScripts.PULSE)
            {"usr/local/share/deck/guest-files.list", "usr/local/share/pocketop/guest-files.list"},   // 앱 (GuestFiles.OWNED)
            {"usr/local/lib/libdeckgpu.so", "usr/local/lib/libpocketopgpu.so"},   // CI 가 빌드해 APK 에 넣는다: 해시를 저장소가 모른다
            {"usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/deck-mac-layout.js", "usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/pocketop-mac-layout.js"},
            {"usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/deck-mac-layout-2.js", "usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/pocketop-mac-layout-2.js"},
            {"usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/deck-tray-notify.js", "usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/pocketop-tray-notify.js"},
            {"usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/deck-tray.js", "usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/pocketop-tray.js"},
            {"usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/deck-wallpaper.js", "usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/pocketop-wallpaper.js"},
    };
    /** 비면 지우는 옛 폴더 (run/deck: 게스트 /run/deck 이 묶이던 빈 자리) */
    static final String[] OLD_DIRS = {"etc/deck", "run/deck"};
    /** 통째로 지우는 옛 캐시 (받은 deb) */
    static final String OLD_CACHE = "var/cache/deck";

    /** 글을 고치는 설정 파일 (게스트 홈에서). 링크는 따라가지 않고 둔다 */
    static final String[] HOME_TEXT = {
            ".bashrc", ".ssh/config", ".claude.json",
            ".config/kglobalshortcutsrc", ".config/kwinrc", ".config/kwinrulesrc", ".config/plasmashellrc", ".config/plasmarc",
            ".config/plasma-org.kde.plasma.desktop-appletsrc", ".config/kdeglobals", ".config/ghostty/config", ".config/ghostty/config.ghostty",
            ".local/state/plasmasessionrestorestaterc"};
    /** 글을 고치는 시스템 파일 (우분투의 / 에서): 대화형 bash 가 읽는 시간대 줄 */
    static final String[] ROOT_TEXT = {"etc/bash.bashrc"};
    /** 이름과 글을 고치는 실행 항목 폴더 (게스트 홈에서) */
    static final String[] DESKTOP_DIRS = {".config/autostart", ".local/share/applications"};

    /** 설정 글 안의 우리 이름: 차례대로 바꾼다. 남의 이름(steam-deck 등)은 앞에 글자가 붙어 있어 걸리지 않는다 */
    static final List<Object[]> TOKENS = List.of(
            new Object[] {Pattern.compile("/usr/local/(share|lib)/deck/"), "/usr/local/$1/pocketop/"},
            new Object[] {Pattern.compile("/usr/local/lib/libdeckgpu\\.so"), "/usr/local/lib/libpocketopgpu.so"},
            new Object[] {Pattern.compile("/usr/share/plasma/desktoptheme/deck\\b"), "/usr/share/plasma/desktoptheme/pocketop"},
            new Object[] {Pattern.compile("(?<![\\w.-])deck-(toggle|desktop|herdr|mcp|open|ime|clip-bridge|kwin|plasmashell-keeper|keyboard-layout|timezone|chrome|browser"
                    + "|layout-dedupe|mac-layout|tray|wallpaper|launcher-key|glibc|runpath|firefox|guest-setup)"), "pocketop-$1"},
            new Object[] {Pattern.compile("\\bDeckDesktopTerm"), "PocketopDesktopTerm"},
            new Object[] {Pattern.compile("(?m)^name=deck$"), "name=pocketop"});
    /** 우리가 셸 설정에 둔 블록의 머리줄과 꼬리줄 ("# >>> Deck: herdr alias (Deck 이 고쳐 씀) >>>") */
    private static final Pattern BLOCK_LINE = Pattern.compile("(?m)^# (>>>|<<<) .*$");

    private GuestRename() { }

    /** 설치 상태 폴더의 이름만 바꾼다. 상태를 읽기 전에 부른다 (GuestState): 옛 이름이면 설치 안 된 우분투로 보인다. 몇 번 불러도 된다 */
    public static void moveState(File root) {
        Path old = new File(root, OLD_STATE).toPath(), now = new File(root, STATE).toPath();
        if (!Files.isDirectory(old, LinkOption.NOFOLLOW_LINKS) || Files.exists(now, LinkOption.NOFOLLOW_LINKS)) return;
        try {
            Files.move(old, now, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // 다른 프로세스가 먼저 옮겼다. 아니면 run 이 하나씩 옮긴다
        }
    }

    /**
     * 나머지를 옮긴다. 옮긴 것이 있었으면 true: 부르는 쪽은 새 자리의 게스트 파일을 바로 놓는다 (옛 자리의 것은 RetiredFiles 가 치웠다).
     * @param runDir 게스트 /run/pocketop 가 묶인 폰 쪽 폴더 (앱 files/.wayland-rt)
     */
    public static boolean run(File root, String user, File runDir, List<String> log) throws IOException {
        if (new File(root, DONE).exists()) return false;
        File lockFile = new File(root.getParentFile(), ".rename-0.5.4.lock");
        try (RandomAccessFile raf = new RandomAccessFile(lockFile, "rw"); FileLock lock = raf.getChannel().lock()) {
            if (new File(root, DONE).exists()) return false;
            boolean any = moveAll(root, user, runDir, log);
            File done = new File(root, DONE);
            done.getParentFile().mkdirs();
            Files.write(done.toPath(), new byte[0]);
            return any;
        }
    }

    static boolean moveAll(File root, String user, File runDir, List<String> log) throws IOException {
        boolean any = false;
        File stateWas = new File(root, OLD_STATE);
        moveState(root);
        if (Files.exists(stateWas.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            merge(stateWas.toPath(), new File(root, STATE).toPath(), false, log);   // 새 자리에 이미 있던 것이 이긴다: 새 앱이 적은 것이다
            any = true;
        }
        Path home = new File(root, "home/" + user).toPath();
        Path oldConfig = home.resolve(".config/deck");
        if (Files.isDirectory(oldConfig, LinkOption.NOFOLLOW_LINKS)) {
            merge(oldConfig, home.resolve(".config/pocketop"), true, log);
            any = true;
        }
        for (String d : DESKTOP_DIRS) any |= desktopFiles(home.resolve(d), log);
        for (String f : HOME_TEXT) any |= rewrite(root, "home/" + user + "/" + f, log);
        for (String f : ROOT_TEXT) any |= rewrite(root, f, log);
        for (String[] r : RENAMED) any |= rename(root, r[0], r[1], log);
        rewrite(root, "usr/local/share/applications/pocketop-ime.desktop", log);
        rewrite(root, "usr/local/share/pocketop/guest-files.list", log);
        for (String d : OLD_DIRS) {
            Path p = new File(root, d).toPath();
            if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    Files.delete(p);
                    log.add("빈 옛 폴더 " + d);
                } catch (IOException notEmpty) { log.add("옛 폴더가 비지 않아 둠: " + d); }
            }
        }
        File cache = new File(root, OLD_CACHE);
        if (Files.exists(cache.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            Trees.removeTree(cache);
            log.add("옛 캐시 " + OLD_CACHE);
            any = true;
        }
        any |= dropOld(new File(root, "run").toPath(), log);
        if (runDir != null) any |= dropOld(runDir.toPath(), log);
        any |= chromeLock(home.resolve(".config/google-chrome"), log) | chromeLock(home.resolve(".config/chromium"), log);
        return any;
    }

    /** from 안의 것을 to 로 옮기고 from 을 지운다. to 가 없으면 폴더째 이름만 바꾼다 */
    static void merge(Path from, Path to, boolean keepBoth, List<String> log) throws IOException {
        if (!Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(to.getParent());
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
            log.add(from.getFileName() + " → " + to);
            return;
        }
        int moved = 0, kept = 0;
        try (DirectoryStream<Path> all = Files.newDirectoryStream(from)) {
            for (Path p : all) {
                Path dst = to.resolve(p.getFileName());
                if (!Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) {
                    Files.move(p, dst, StandardCopyOption.ATOMIC_MOVE);
                    moved++;
                } else if (keepBoth) {
                    Path side = to.resolve(p.getFileName() + LEFT);
                    if (!Files.exists(side, LinkOption.NOFOLLOW_LINKS)) Files.move(p, side, StandardCopyOption.ATOMIC_MOVE);
                    kept++;
                }
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        log.add(from + " → " + to + " (" + moved + "개, 겹쳐 둔 것 " + kept + ")");
        Trees.removeTree(from.toFile());
    }

    /** 실행 항목 폴더의 deck-*.desktop 을 pocketop-*.desktop 으로. 글도 고친다 */
    static boolean desktopFiles(Path dir, List<String> log) throws IOException {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return false;
        boolean any = false;
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(dir, "*.desktop")) {
            for (Path p : all) found.add(p);
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        for (Path p : found) {
            if (Files.isSymbolicLink(p) || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) continue;
            String name = p.getFileName().toString();
            Path at = p;
            if (name.startsWith("deck-")) {
                Path to = dir.resolve("pocketop-" + name.substring("deck-".length()));
                if (Files.exists(to, LinkOption.NOFOLLOW_LINKS)) {
                    Files.delete(p);
                    log.add("새 이름이 있어 옛 " + name + " 을 지움");
                    any = true;
                    continue;
                }
                Files.move(p, to, StandardCopyOption.ATOMIC_MOVE);
                log.add(name + " → " + to.getFileName());
                at = to;
                any = true;
            }
            any |= rewriteFile(at, log);
        }
        return any;
    }

    /** rootfs 의 파일 하나의 글을 고친다. 링크를 지나거나 링크인 것은 둔다 */
    static boolean rewrite(File root, String path, List<String> log) throws IOException {
        File f;
        try {
            f = GuestFiles.unlinked(root, path);
        } catch (IOException link) {
            if (Files.exists(new File(root, path).toPath(), LinkOption.NOFOLLOW_LINKS)) log.add("링크라 고치지 않음: " + path);
            return false;
        }
        if (!Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return false;
        return rewriteFile(f.toPath(), log);
    }

    /** 글 안의 우리 이름을 바꾼다. 바뀐 것이 있으면 같은 폴더의 임시 파일에 써서 바꿔 넣는다 (권한은 그대로) */
    static boolean rewriteFile(Path p, List<String> log) throws IOException {
        byte[] was = Files.readAllBytes(p);
        // 바이트를 그대로 지키려고 ISO-8859-1 로 읽는다: 바꾸는 것은 모두 ASCII 다
        String text = new String(was, StandardCharsets.ISO_8859_1);
        if (!text.contains("deck") && !text.contains("Deck")) return false;
        String now = text(text);
        if (now.equals(text)) return false;
        Path tmp = p.resolveSibling("." + p.getFileName() + ".rename-tmp");
        Files.write(tmp, now.getBytes(StandardCharsets.ISO_8859_1));
        try {
            Set<PosixFilePermission> mode = Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS);
            Files.setPosixFilePermissions(tmp, mode);
        } catch (UnsupportedOperationException | IOException e) {
            // 권한을 읽지 못하는 파일 시스템: 기본 권한
        }
        Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        log.add("이름을 고침: " + p);
        return true;
    }

    /** 설정 글 하나 ({@link #TOKENS}, 우리 블록의 머리줄·꼬리줄) */
    static String text(String s) {
        String out = s;
        for (Object[] t : TOKENS) out = ((Pattern) t[0]).matcher(out).replaceAll((String) t[1]);
        Matcher m = BLOCK_LINE.matcher(out);
        StringBuilder b = new StringBuilder();
        int at = 0;
        while (m.find()) {   // appendReplacement(StringBuilder) 는 API 34 부터다
            b.append(out, at, m.start()).append(m.group().replace("Deck", "Pocketop"));
            at = m.end();
        }
        return b.append(out, at, out.length()).toString();
    }

    /** 옛 자리 → 새 자리. 새 자리가 있으면 옛것만 지운다 */
    static boolean rename(File root, String from, String to, List<String> log) throws IOException {
        File f;
        try {
            f = GuestFiles.unlinked(root, from);
        } catch (IOException link) {
            return false;
        }
        if (!Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return false;
        File t = GuestFiles.unlinked(root, to);
        if (Files.exists(t.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            Files.delete(f.toPath());
            log.add("새 자리가 있어 옛것을 지움: " + from);
        } else {
            Files.createDirectories(t.toPath().getParent());
            Files.move(f.toPath(), t.toPath(), StandardCopyOption.ATOMIC_MOVE);
            log.add(from + " → " + to);
        }
        return true;
    }

    /** 세션마다 새로 생기는 옛 이름의 파일 (deck-session-env, deck-ime.sock 등): 지운다 */
    static boolean dropOld(Path dir, List<String> log) throws IOException {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return false;
        List<Path> found = new ArrayList<>();
        try (DirectoryStream<Path> all = Files.newDirectoryStream(dir, "deck-*")) {
            for (Path p : all) found.add(p);
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
        for (Path p : found) {
            if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) Trees.removeTree(p.toFile());
            else Files.delete(p);
        }
        if (!found.isEmpty()) log.add(dir + " 의 옛 이름 " + found.size() + "개를 지움");
        return !found.isEmpty();
    }

    /**
     * 호스트 이름이 deck 에서 pocketop 으로 바뀌었다. Chrome 은 프로필 잠금(SingletonLock → "호스트-pid")의 호스트가 다르면
     * 다른 컴퓨터가 쓰는 것으로 보고 열지 않는다. 앱이 우분투를 내릴 때 Chrome 이 잠금을 풀지 못하고 끝나는 일이 잦다
     */
    static boolean chromeLock(Path profile, List<String> log) throws IOException {
        Path lock = profile.resolve("SingletonLock");
        if (!Files.isSymbolicLink(lock) || !Files.readSymbolicLink(lock).toString().startsWith("deck-")) return false;
        for (String n : new String[] {"SingletonLock", "SingletonCookie", "SingletonSocket"}) Files.deleteIfExists(profile.resolve(n));
        log.add("옛 호스트 이름의 Chrome 잠금을 지움: " + profile.getFileName());
        return true;
    }
}
