package io.github.gjaku1031.pocketop.guest;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pocketop 게스트 파일을 rootfs 에 맞춘다 (ADR-0024): APK 에 든 것(저장소 guest/rootfs/** 와 CI 가 빌드한 훅·libpocketopgpu)과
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
        /**
         * 파일 하나를 연다. 닫는 것은 부른 쪽이다.
         *
         * @param path assets 안의 경로 (예: "rootfs.index", "rootfs/usr/bin/x")
         * @return 읽을 흐름
         * @throws IOException 없거나 열지 못했다
         */
        InputStream open(String path) throws IOException;
    }

    /** 새 훅을 제자리에 넣기 전에 돌려 본다 */
    public interface HookTest {
        /**
         * 새 훅으로 게스트 프로그램이 도는지 돌려 본다.
         *
         * @param staged 아직 제 이름이 아닌 새 훅 파일
         * @return 이 훅으로 게스트 프로그램이 돌면 true
         */
        boolean works(File staged);
    }

    /** 게스트 파일 목록의 한 줄: 모드(8진)와 rootfs 안의 경로 */
    public static final class Entry {
        final int mode;
        public final String path;
        Entry(int mode, String path) { this.mode = mode; this.path = path; }
    }

    /**
     * 게스트 파일 목록({@value #INDEX})을 읽는다. 줄마다 "8진 모드 경로" 이고, 경로의 ".." 는 받지 않는다.
     *
     * @param src APK assets
     * @return 목록의 차례대로
     * @throws IOException 읽지 못했거나 목록이 비었다
     */
    public static List<Entry> index(Source src) throws IOException {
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
     * APK 의 게스트 파일을 rootfs 에 맞춘다: 내용이 다른 파일만 바꿔 넣고, 같으면 실행 권한만 맞춘다.
     *
     * @param src      APK assets
     * @param root     rootfs 최상단
     * @param hookTest null 이면 훅도 그냥 넣는다 (새로 설치할 때: 돌려 볼 옛 훅이 없다).
     *                 있으면 훅({@link LinuxRuntime#HOOK})이 달라졌을 때 새 것으로 돌려 보고, 안 돌면 옛것을 둔다
     * @return 바꿔 넣은 파일 경로들 (훅 시험에 떨어진 것은 빠진다)
     * @throws IOException 읽거나 바꿔 넣지 못했다
     */
    public static List<String> sync(Source src, File root, HookTest hookTest) throws IOException {
        List<String> changed = new ArrayList<>();
        for (Entry e : index(src)) {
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
            boolean hook = e.path.equals(LinuxRuntime.HOOK);
            // 훅이 비면 모든 게스트 프로그램이 경로를 못 찾는데, files-stamp 가 맞아 다시 맞추지도 않는다. 스크립트는 그 하나만 안 되므로 내리지 않는다
            if (hook) writeSynced(tmp, want);
            else Files.write(tmp.toPath(), want);
            tmp.setExecutable(exec, false);
            if (hook && hookTest != null && f.isFile() && !hookTest.works(tmp)) {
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

    /**
     * 파일을 이 내용으로 둔다. 같으면 건드리지 않고, 다르면 다른 이름으로 쓴 뒤 바꿔 넣는다: 같은 때 읽는 쪽이 비었거나 덜 쓰인 파일을 보지 않는다.
     * 두 프로세스(메인·:wayland)가 같이 불러도 된다.
     * 링크는 너머를 고치지 않고 파일로 바꾸고, 권한은 새 파일의 것이 된다: 사람이 고치거나 우분투가 놓은 파일에는 이것을 먼저 따진다
     *
     * @return 바꿨다
     */
    static boolean put(File f, byte[] want) throws IOException { return put(f, want, false); }

    /** {@link #put(File, byte[])} 와 같되, 바꿔 넣는 파일에 실행 권한도 준다 */
    static boolean put(File f, byte[] want, boolean exec) throws IOException {
        if (f.isFile() && Arrays.equals(Files.readAllBytes(f.toPath()), want)) return false;
        File tmp = new File(f.getParentFile(), "." + f.getName() + ".pocketop-new." + Long.toHexString(System.nanoTime()));
        Files.write(tmp.toPath(), want);
        if (exec) tmp.setExecutable(true, false);
        if (!tmp.renameTo(f)) {
            tmp.delete();
            throw new IOException("바꿔 넣지 못함: " + f.getName());
        }
        return true;
    }

    /**
     * 파일을 쓰고 디스크에 닿은 뒤에 돌아온다. 이어서 이 파일에 기대어 이름을 바꾸거나 지울 때 쓴다:
     * 내리지 않으면 바로 뒤에 전원이 나갔을 때 이름만 남고 속이 빌 수 있다.
     *
     * @param f    쓸 파일 (있으면 덮는다)
     * @param data 속
     * @throws IOException 쓰거나 내리지 못했다
     */
    static void writeSynced(File f, byte[] data) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
            out.getFD().sync();
        }
    }

    /** 폴더의 이름 바꾸기를 디스크에 내린다. 폴더를 열 수 없는 파일 시스템이면 그냥 지나간다 (이름 바꾸기 자체는 이미 끝났다) */
    static void syncDir(File dir) {
        try (FileChannel c = FileChannel.open(dir.toPath(), StandardOpenOption.READ)) {
            c.force(true);
        } catch (IOException | RuntimeException ignored) {
            // 디스크에 늦게 내려갈 뿐 바꿔 넣기의 차례는 같다
        }
    }

    /**
     * 게스트 경로의 폰 쪽 자리. 게스트 최상단 안에 링크가 있으면 거절한다: 최상단까지의 길에는 안드로이드의 링크가 있을 수 있다.
     *
     * @param root rootfs 최상단
     * @param path rootfs 안의 상대 경로
     * @return root 아래의 그 파일
     * @throws IOException 길에 링크가 있다
     */
    public static File unlinked(File root, String path) throws IOException {
        File f = new File(root, path);
        if (!f.getCanonicalPath().equals(new File(root.getCanonicalFile(), path).getPath())) throw new IOException("링크: " + path);
        return f;
    }

    /**
     * 게스트 경로의 폰 쪽 자리. 마지막 두 마디(파일과 그 폴더)의 링크는 우분투의 뿌리에서 따라간다: 설정을 다른 폴더에 두고 잇는 사람이 많다.
     *
     * @param root rootfs 최상단
     * @param path 게스트의 절대 경로
     * @return 그 파일의 폰 쪽 자리 (없을 수 있다)
     * @throws IOException 링크를 읽지 못했다
     */
    static File linked(File root, String path) throws IOException {
        File f = new File(root, path);
        return follow(root, follow(root, f.getParentFile().toPath()).resolve(f.getName())).toFile();
    }

    private static Path follow(File root, Path p) throws IOException {
        for (int n = 0; n < 8 && Files.isSymbolicLink(p); n++) {
            Path to = Files.readSymbolicLink(p);
            p = to.isAbsolute() ? new File(root, to.toString()).toPath() : p.resolveSibling(to);
        }
        return p;
    }

    /**
     * 앱의 uid 만 읽는 파일로 쓴다. 폴더가 없으면 만들고, 있던 파일은 한 번에 바꾼다.
     *
     * @param file 쓸 파일
     * @param data 내용
     * @throws IOException 쓰지 못했다
     */
    static void putSecret(File file, byte[] data) throws IOException {
        File dir = file.getParentFile();
        if (dir != null) dir.mkdirs();
        Path tmp = new File(file.getPath() + ".new").toPath();
        Files.deleteIfExists(tmp);
        Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.write(tmp, data);
        Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * 흐름을 끝까지 읽는다. {@code InputStream.readAllBytes} 는 안드로이드 13 부터다. 닫지 않는다.
     *
     * @param in 읽을 흐름
     * @return 읽은 바이트 모두
     * @throws IOException 읽지 못했다
     */
    public static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toByteArray();
    }
}
