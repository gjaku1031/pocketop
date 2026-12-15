package io.github.gjaku1031.pocketop.guest;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

/**
 * Pocketop 게스트 파일을 rootfs 에 맞춘다 (#230, ADR-0024): APK 에 든 것(저장소 guest/rootfs/** 와 CI 가 빌드한 훅·libpocketopgpu)과
 * 내용이 다른 파일만 바꿔 넣는다. 이미 깐 사람에게 스크립트·훅 수정이 닿는 길이다 — APK 를 올리면 다음에 켤 때 맞춰진다.
 * 목록은 빌드가 만든 assets/rootfs.index ("8진수 권한 경로" 한 줄씩), 파일은 assets/rootfs/<경로>.
 * 여기 있는 경로는 Pocketop 것이다: 사용자가 게스트에서 고쳐도 다음 APK 에서 되돌아간다.
 * 목록에서 뺀 파일은 여기서 지우지 않는다: {@link RetiredFiles} 의 목록에 적는다.
 */
public final class GuestFiles {
    private GuestFiles() { }

    static final String INDEX = "rootfs.index", PREFIX = "rootfs/";

    /** APK assets (시험에서는 폴더) */
    public interface Source {
        InputStream open(String path) throws IOException;
    }

    /** 새 훅을 제자리에 넣기 전에 돌려 본다 */
    public interface HookTest {
        /** @param staged 아직 제 이름이 아닌 새 훅 파일. @return 이 훅으로 게스트 프로그램이 도는가 */
        boolean works(File staged);
    }

    static final class Entry {
        final int mode;
        final String path;
        Entry(int mode, String path) { this.mode = mode; this.path = path; }
    }

    static List<Entry> index(Source src) throws IOException {
        List<Entry> out = new ArrayList<>();
        String text;
        try (InputStream in = src.open(INDEX)) {
            text = new String(readAll(in), StandardCharsets.UTF_8);
        }
        for (String line : text.split("\n")) {
            int sp = line.indexOf(' ');
            if (sp <= 0) continue;
            String path = TarExtract.clean(line.substring(sp + 1));   // ".." 를 받지 않는다
            out.add(new Entry(Integer.parseInt(line.substring(0, sp), 8), path));
        }
        if (out.isEmpty()) throw new IOException("게스트 파일 목록(" + INDEX + ")이 비어 있음");
        return out;
    }

    /**
     * @param hookTest null 이면 훅도 그냥 넣는다 (새로 설치할 때: 돌려 볼 옛 훅이 없다).
     *                 있으면 훅({@link LinuxRuntime#HOOK})이 달라졌을 때 새 것으로 돌려 보고, 안 돌면 옛것을 둔다
     * @return 바꿔 넣은 파일 경로들 (훅 시험에 떨어진 것은 빠진다)
     */
    public static List<String> sync(Source src, File root, HookTest hookTest) throws IOException {
        List<String> changed = new ArrayList<>();
        boolean tweaked = TweakedHome.of(root);
        for (Entry e : index(src)) {
            if (!tweaked && TweakedHome.only(e.path)) continue;
            byte[] want;
            try (InputStream in = src.open(PREFIX + e.path)) {
                want = readAll(in);
            }
            File f = new File(root, e.path);
            boolean exec = (e.mode & 0111) != 0;
            if (f.isFile() && Arrays.equals(Files.readAllBytes(f.toPath()), want)) {
                if (f.canExecute() != exec) f.setExecutable(exec, false);
                continue;
            }
            File dir = f.getParentFile();
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함: " + dir);
            // 두 프로세스(메인·:wayland)가 같이 맞출 수 있어 겹치지 않는 임시 이름으로 쓰고 바꿔 넣는다
            File tmp = new File(dir, "." + f.getName() + ".pocketop-new." + Long.toHexString(System.nanoTime()));
            Files.write(tmp.toPath(), want);
            tmp.setExecutable(exec, false);
            if (e.path.equals(LinuxRuntime.HOOK) && hookTest != null && f.isFile() && !hookTest.works(tmp)) {
                tmp.delete();
                continue;
            }
            if (!tmp.renameTo(f)) {
                tmp.delete();
                throw new IOException("바꿔 넣지 못함: " + e.path);
            }
            changed.add(e.path);
        }
        return changed;
    }

    /** 앱의 파일의 목록. 확장 엔진(guest/rootfs/usr/local/lib/pocketop/ext_engine.py 의 GUEST_FILES)이 읽는다 */
    static final String OWNED = "usr/local/share/pocketop/guest-files.list";

    /**
     * 앱의 파일 전부를 게스트 경로로, 한 줄에 하나. 확장이 이 경로를 선언하면 엔진이 거절한다 (규격 6장)
     * @param herdr 앱이 머신 붙기를 준비해 주는 홈인가: 아니면 그 자리는 앱의 것이 아니다 ({@link GuestScripts#HERDR})
     */
    static void writeOwned(Source src, File root, boolean herdr) throws IOException {
        TreeSet<String> all = new TreeSet<>(GuestScripts.WRITTEN);
        all.add(OWNED);
        for (Entry e : index(src)) all.add(e.path);
        for (GuestScripts.Script g : GuestScripts.BASE) all.add(g.at());
        for (GuestScripts.Script g : GuestScripts.DESKTOP) all.add(g.at());
        if (herdr) for (GuestScripts.Script g : GuestScripts.HERDR) all.add(g.at());
        for (String name : GuestScripts.FONT_FILES) all.add(GuestScripts.FONTS + "/" + name);
        StringBuilder text = new StringBuilder();
        for (String path : all) text.append('/').append(path).append('\n');
        File f = new File(root, OWNED), tmp = new File(root, OWNED + ".new");
        Files.createDirectories(f.getParentFile().toPath());
        Files.write(tmp.toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        if (!tmp.renameTo(f)) throw new IOException("바꿔 넣지 못함: " + OWNED);
    }

    /**
     * 파일을 이 내용으로 둔다. 같으면 건드리지 않고, 다르면 다른 이름으로 쓴 뒤 바꿔 넣는다: 같은 때 읽는 쪽이 비었거나 덜 쓰인 파일을 보지 않는다.
     * 두 프로세스(메인·:wayland)가 같이 불러도 된다
     */
    static void put(File f, byte[] want) throws IOException {
        if (f.isFile() && Arrays.equals(Files.readAllBytes(f.toPath()), want)) return;
        File tmp = new File(f.getParentFile(), "." + f.getName() + ".pocketop-new." + Long.toHexString(System.nanoTime()));
        Files.write(tmp.toPath(), want);
        if (!tmp.renameTo(f)) {
            tmp.delete();
            throw new IOException("바꿔 넣지 못함: " + f.getName());
        }
    }

    /** 게스트 경로의 폰 쪽 자리. 게스트 최상단 안에 링크가 있으면 거절한다: 최상단까지의 길에는 안드로이드의 링크가 있을 수 있다 */
    public static File unlinked(File root, String path) throws IOException {
        File f = new File(root, path);
        if (!f.getCanonicalPath().equals(new File(root.getCanonicalFile(), path).getPath())) throw new IOException("링크: " + path);
        return f;
    }

    /** {@code InputStream.readAllBytes} 는 안드로이드 13 부터다 */
    public static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
