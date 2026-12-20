package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 우분투 glibc 를 Android 앱 안에서 돌게 패치한다 (게스트의 /usr/local/sbin/pocketop-glibc-patch 와 같은 규칙).
 *  - seccomp: Android 앱 필터는 set_robust_list/rseq/clone3 에 SIGSYS 를 보낸다. ld.so 와 libc 는 훅이 뜨기 전에
 *    이것들을 부르므로, svc 를 nop (set_robust_list) 또는 mov x0,#-ENOSYS (rseq, clone3: glibc 가 대체 경로로 간다)로.
 *  - termios: SELinux 가 앱 pty 에서 TCGETS2/TCSETS2 ioctl 을 막는다 (EACCES → isatty 거짓, bash 비대화형).
 *    glibc 2.42+ 의 isatty/tcgetattr/tcsetattr 가 쓰는 상수를 TCGETS(0x5401)/TCSETS(0x5402) 로. 구조체 앞 36바이트는 같다.
 * 앱이 켜질 때마다 확인하는 안전장치: 평소에는 apt 의 DPkg::Post-Invoke 훅이 libc6 업데이트 뒤에 패치한다.
 * ld.so 와 libc 는 한 짝이다: 판이 다른 둘을 함께 두면 모든 프로그램이 죽어 게스트 안의 스크립트로는 고칠 수 없다.
 * 그래서 짝을 바꿔 넣다 끊긴 자리({@link #recover})와 판이 섞인 짝({@link #repairMixed})은 게스트 밖인 여기서 바로잡는다
 * (게스트 쪽 바꿔 넣기와 같은 표시·임시 이름, docs/adr/0004-glibc-patch-on-apt.md).
 */
final class GlibcPatch {
    private static final int SVC = 0xd4000001, NOP = 0xd503201f, MOV_X0_ENOSYS = 0x928004a0;
    private static final int MOV_X8_SET_ROBUST_LIST = 0xd2800c68, MOV_X8_CLONE3 = 0xd2803668, MOV_X8_RSEQ = 0xd28024a8;
    private static final int[][] TERMIOS = {
            {0xd28a8541, 0xf2b00581, 0xd28a8021},   // mov x1,#0x542a; movk x1,#0x802c,lsl#16 → mov x1,#0x5401
            {0xd28a8560, 0xf2a80580, 0xd28a8040},   // mov x0,#0x542b; movk x0,#0x402c,lsl#16 → mov x0,#0x5402
    };
    static final String[] FILES = {"usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1", "usr/lib/aarch64-linux-gnu/libc.so.6"};
    /** 짝을 바꿔 넣을 때 새 파일을 먼저 두는 이름 (진짜 경로 뒤에 붙인다). 게스트의 pocketop-glibc-patch 와 같다 */
    static final String PAIR = ".pocketop-pair";
    /** 짝의 새 파일을 다 써 둔 뒤 이름을 바꾸는 동안만 있는 표시. 남아 있으면 바꿔 넣기가 끊긴 것이다 */
    static final String SWAP_MARK = "var/lib/pocketop/glibc-swap";
    /** 앱과 게스트의 pocketop-glibc-patch 가 함께 잡는 잠금 (fcntl 의 쓰기 잠금. 프로세스가 끝나면 저절로 풀린다) */
    static final String SWAP_LOCK = "var/lib/pocketop/glibc-swap.lock";
    private static final int LOCK_TRIES = 10, LOCK_WAIT_MS = 100;
    private static final byte[] RELEASE = ") stable release version ".getBytes(StandardCharsets.US_ASCII);
    private static final int[] BLOCKED_NR = {99, 293, 435};   // set_robust_list, rseq, clone3

    private GlibcPatch() { }

    static int patch(byte[] data) {
        if (data.length < 64 || data[0] != 0x7f || data[1] != 'E' || data[4] != 2 || data[5] != 1) return 0;
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getShort(18) != 183) return 0;
        int phoff = (int) b.getLong(32), phent = b.getShort(54) & 0xffff, phnum = b.getShort(56) & 0xffff;
        int n = 0;
        for (int i = 0; i < phnum; i++) {
            int at = phoff + i * phent;
            if (at + 56 > data.length) break;
            if (b.getInt(at) != 1 || (b.getInt(at + 4) & 1) == 0) continue;
            long off = b.getLong(at + 8), fsz = b.getLong(at + 32);
            int end = (int) Math.min(data.length, off + fsz) & ~3;
            for (int p = (int) (off + 3) & ~3; p + 4 <= end; p += 4) {
                int w = b.getInt(p);
                Integer rep = w == MOV_X8_SET_ROBUST_LIST ? Integer.valueOf(NOP)
                        : (w == MOV_X8_CLONE3 || w == MOV_X8_RSEQ) ? Integer.valueOf(MOV_X0_ENOSYS) : null;
                if (rep != null) {
                    int lim = Math.min(end, p + 4 + 64);
                    for (int q = p + 4; q < lim; q += 4) {
                        int x = b.getInt(q);
                        if (x == SVC) { b.putInt(q, rep); n++; break; }
                        if (x == MOV_X0_ENOSYS || (x & 0x1f) == 8) break;
                    }
                }
                for (int[] t : TERMIOS) {
                    if (w != t[0]) continue;
                    for (int k = 1; k <= 4; k++) {
                        int q = p + 4 * k;
                        if (q + 4 > end) break;
                        if (b.getInt(q) == t[1]) { b.putInt(p, t[2]); b.putInt(q, NOP); n++; break; }
                    }
                }
            }
        }
        return n;
    }

    /** rootfs 의 ld.so 와 libc 를 확인하고 필요하면 패치한다. 바꾼 지점 수 */
    static int ensure(File root) {
        int total = 0;
        for (String rel : FILES) {
            File f = new File(root, rel);
            try {
                if (!f.isFile()) continue;
                byte[] data = Files.readAllBytes(f.toPath());
                int n = patch(data);
                if (n == 0) continue;
                File tmp = new File(f.getParentFile(), f.getName() + ".pocketop-new");
                Files.write(tmp.toPath(), data);
                tmp.setExecutable(true, false);
                tmp.setReadable(true, false);
                if (!tmp.renameTo(f)) throw new java.io.IOException("rename " + f);
                Log.w(LinuxRuntime.TAG, "glibc 패치 (" + n + "): " + rel);
                total += n;
            } catch (Exception e) {
                Log.e(LinuxRuntime.TAG, "glibc 패치 실패: " + rel, e);
            }
        }
        return total;
    }

    /**
     * 앱이 게스트를 띄우기 전에 하는 glibc 확인: 끊긴 짝 바꿔 넣기를 마무리하고, 판이 섞인 짝을 바로잡아 보고, 패치가 빠진 자리를 고친다.
     * 게스트의 pocketop-glibc-patch 와 같은 잠금({@link #SWAP_LOCK}, fcntl)을 잡고 한다. 게스트가 바꿔 넣는 중이면 잠깐 기다리고,
     * 그래도 쥐고 있으면 이번에는 건너뛴다 (게스트가 하는 중이고, 다음 앱 프로세스가 다시 본다). {@code :wayland} 프로세스도 이것을 부른다.
     * 메인 스레드에서 불렸고 잠금이 바로 잡히지 않으면 기다리지 않는다: 기다림과 확인을 뒷 스레드에 넘기고 0 을 돌려준다 (화면이 멈추지 않게).
     * @param root rootfs 폴더
     * @return {@link #ensure} 가 바꾼 지점 수 (건너뛰었거나 뒷 스레드에 넘겼으면 0)
     */
    static int check(File root) {
        android.os.Looper main = android.os.Looper.getMainLooper();
        return check(root, main != null && android.os.Looper.myLooper() == main, r -> new Thread(r, "pocketop-glibc-check").start());
    }

    /** 뒷 스레드의 확인과 다음 확인이 같은 프로세스 안에서 겹치지 않게 (FileChannel 잠금은 프로세스 안에서 겹치면 예외다) */
    private static final Object CHECKING = new Object();

    /**
     * {@link #check(File)} 의 몸 (시험이 스레드를 정한다).
     * @param root   rootfs 폴더
     * @param onMain 메인 스레드에서 불렸다: 잠금을 기다리지 않는다
     * @param later  메인 스레드 대신 기다리고 확인할 뒷 스레드
     * @return {@link #ensure} 가 바꾼 지점 수 (건너뛰었거나 뒷 스레드에 넘겼으면 0)
     */
    static int check(File root, boolean onMain, java.util.concurrent.Executor later) {
        synchronized (CHECKING) {
            return checkOnce(root, onMain, later);
        }
    }

    private static int checkOnce(File root, boolean onMain, java.util.concurrent.Executor later) {
        File lockFile = new File(root, SWAP_LOCK);
        // 잠금 폴더가 없으면 게스트 패처가 돈 적이 없는 rootfs 다: 겹칠 것이 없다
        if (!lockFile.getParentFile().isDirectory()) return checkLocked(root);
        try (FileChannel ch = FileChannel.open(lockFile.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock lock = ch.tryLock();
            if (lock == null && onMain) {
                Log.i(LinuxRuntime.TAG, "glibc: 게스트가 짝을 바꿔 넣는 중이라 확인을 뒷 스레드에서 기다린다");
                later.execute(() -> check(root, false, later));
                return 0;
            }
            for (int i = 1; i < LOCK_TRIES && lock == null; i++) {
                Thread.sleep(LOCK_WAIT_MS);
                lock = ch.tryLock();
            }
            if (lock == null) {
                Log.w(LinuxRuntime.TAG, "glibc: 게스트가 짝을 바꿔 넣는 중이라 이번에는 확인을 건너뛴다");
                return 0;
            }
            try {
                return checkLocked(root);
            } finally {
                lock.release();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        } catch (IOException | OverlappingFileLockException e) {
            // 잠금을 못 쓰는 파일 시스템: 잠금 없이 전처럼 한다 (겹치는 창은 µs 이고 아래 판 확인이 섞인 짝을 막는다)
            Log.w(LinuxRuntime.TAG, "glibc 잠금을 잡지 못해 잠금 없이 확인한다", e);
            return checkLocked(root);
        }
    }

    /** {@link #check} 의 본체: 잠금을 잡은 뒤(또는 잠금이 필요 없을 때) */
    private static int checkLocked(File root) {
        recover(root);
        repairMixed(root);
        return ensure(root);
    }

    /**
     * 짝 바꿔 넣기가 끊긴 자리를 정리한다. 표시가 있으면 새 파일을 둘 다 써 둔 뒤이므로 남은 임시 파일을 마저 진짜 경로로 옮기고,
     * 표시가 없으면 임시 파일은 쓰다 만 것이라 지운다. 옮긴 뒤의 짝의 판이 다르면(게스트와 겹쳐 하나만 남은 꼴) 옮기지 않고 버린다:
     * 뒤의 {@link #repairMixed} 와 게스트 패처가 원본 짝으로 다시 맞춘다.
     * @param root rootfs 폴더
     * @return 끊긴 바꿔 넣기를 마저 했으면 true
     */
    static boolean recover(File root) {
        File mark = new File(root, SWAP_MARK);
        boolean marked = mark.exists(), moved = false, ok = true;
        List<String> pending = new ArrayList<>();
        for (String rel : FILES) if (new File(root, rel + PAIR).exists()) pending.add(rel);
        if (marked && !pending.isEmpty()) {
            String after = null;
            boolean same = true;
            for (String rel : FILES) {
                String v;
                try {
                    v = versionOf(new File(root, pending.contains(rel) ? rel + PAIR : rel));
                } catch (IOException e) {
                    v = null;
                }
                if (v == null || (after != null && !after.equals(v))) same = false;
                after = v;
            }
            if (same) {
                for (String rel : new ArrayList<>(pending)) {
                    try {
                        Files.move(new File(root, rel + PAIR).toPath(), new File(root, rel).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                        Log.w(LinuxRuntime.TAG, "glibc 짝 바꿔 넣기가 끊겨 있어 마저 했다: " + rel);
                        moved = true;
                        pending.remove(rel);
                    } catch (IOException e) {
                        Log.e(LinuxRuntime.TAG, "glibc 짝 바꿔 넣기 마무리 실패: " + rel, e);
                        ok = false;
                    }
                }
            } else {
                Log.e(LinuxRuntime.TAG, "glibc 끊긴 바꿔 넣기의 짝이 맞지 않아 버린다: " + pending);
            }
        }
        // 하나라도 못 옮겼으면 표시와 임시 파일을 남겨 다음에 다시 한다
        if (!ok) return moved;
        for (String rel : pending) {
            try {
                Files.deleteIfExists(new File(root, rel + PAIR).toPath());
            } catch (IOException e) {
                Log.w(LinuxRuntime.TAG, "glibc 짝 임시 파일을 지우지 못함: " + rel, e);
            }
        }
        if (marked) {
            syncDir(new File(root, FILES[0]).getParentFile());
            if (!mark.delete()) Log.w(LinuxRuntime.TAG, "glibc 짝 표시를 지우지 못함: " + mark);
            syncDir(mark.getParentFile());
        }
        return moved;
    }

    /**
     * 진짜 경로의 ld.so 와 libc 판이 다르면(앞 판의 pocketop-glibc-patch 가 하나만 바꿨을 때) 원본(*.distrib) 짝으로 바로잡는다.
     * 원본이 없거나, 원본 둘의 판이 다르거나, 규칙이 못 고친 자리가 남으면 아무것도 바꾸지 않고 로그만 남긴다.
     * @param root rootfs 폴더
     * @return 바로잡았으면 true
     */
    static boolean repairMixed(File root) {
        try {
            String ld = versionOf(new File(root, FILES[0])), libc = versionOf(new File(root, FILES[1]));
            if (ld == null || libc == null || ld.equals(libc)) return false;
            Log.e(LinuxRuntime.TAG, "glibc 짝의 판이 섞였다: ld.so " + ld + " / libc " + libc);
            Map<String, byte[]> pair = new LinkedHashMap<>();
            String want = null;
            for (String rel : FILES) {
                File src = new File(root, rel + ".distrib");
                if (!src.isFile()) {
                    Log.e(LinuxRuntime.TAG, "glibc 짝을 바로잡을 원본이 없다: " + src);
                    return false;
                }
                byte[] data = Files.readAllBytes(src.toPath());
                patch(data);
                List<String> left = residual(data);
                String v = version(data);
                if (!left.isEmpty() || v == null || (want != null && !want.equals(v))) {
                    Log.e(LinuxRuntime.TAG, "glibc 짝을 원본으로 바로잡지 못함: " + rel + " 판 " + v + ", 못 고친 자리 " + left);
                    return false;
                }
                want = v;
                pair.put(rel, data);
            }
            swap(root, pair);
            Log.w(LinuxRuntime.TAG, "glibc 짝을 원본(" + want + ")으로 바로잡았다");
            return true;
        } catch (IOException e) {
            Log.e(LinuxRuntime.TAG, "glibc 짝 바로잡기 실패", e);
            return false;
        }
    }

    /**
     * 새 파일들을 한 짝으로 바꿔 넣는다: 둘 다 임시 이름에 써서 디스크에 내린 뒤 표시를 두고 차례로 이름을 바꾼다.
     * 그 사이에 끊기면 다음 {@link #recover} 가 마저 한다.
     * @param root rootfs 폴더
     * @param pair rootfs 안 경로 → 새 내용
     * @throws IOException 쓰기·이름 바꾸기 실패 (표시를 두기 전이면 진짜 경로는 그대로다)
     */
    static void swap(File root, Map<String, byte[]> pair) throws IOException {
        for (Map.Entry<String, byte[]> e : pair.entrySet()) {
            File tmp = new File(root, e.getKey() + PAIR);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(e.getValue());
                out.getFD().sync();
            }
            // 게스트의 pocketop-glibc-patch 처럼 0755 (앱이 ld.so 를 직접 실행한다)
            Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"));
        }
        File lib = new File(root, FILES[0]).getParentFile();
        syncDir(lib);
        File mark = new File(root, SWAP_MARK), markTmp = new File(root, SWAP_MARK + ".new");
        if (!mark.getParentFile().isDirectory() && !mark.getParentFile().mkdirs()) throw new IOException("mkdir " + mark.getParentFile());
        try (FileOutputStream out = new FileOutputStream(markTmp)) {
            out.write((String.join("\n", pair.keySet()) + "\n").getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        Files.move(markTmp.toPath(), mark.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        syncDir(mark.getParentFile());
        for (String rel : pair.keySet()) {
            Files.move(new File(root, rel + PAIR).toPath(), new File(root, rel).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        syncDir(lib);
        if (!mark.delete()) throw new IOException("delete " + mark);
        syncDir(mark.getParentFile());
    }

    /** 폴더의 이름 바꾸기를 디스크에 내린다. 폴더를 열 수 없는 파일 시스템이면 그냥 지나간다 (이름 바꾸기 자체는 이미 끝났다) */
    private static void syncDir(File dir) {
        try (FileChannel c = FileChannel.open(dir.toPath(), StandardOpenOption.READ)) {
            c.force(true);
        } catch (IOException | RuntimeException ignored) {
            // 디스크에 늦게 내려갈 뿐 바꿔 넣기의 차례는 같다
        }
    }

    /**
     * 파일의 glibc 판 글자 ({@link #version}).
     * @param f ld.so 나 libc
     * @return 판 글자, 파일이 없거나 못 찾으면 null
     * @throws IOException 읽기 실패
     */
    static String versionOf(File f) throws IOException {
        return f.isFile() ? version(Files.readAllBytes(f.toPath())) : null;
    }

    /**
     * glibc 의 판 글자: ld.so 의 "ld.so (Ubuntu GLIBC 2.43-2ubuntu2.8) stable release version 2.43" 와
     * libc 의 "GNU C Library (…) stable release version 2.43." 에서 괄호 안과 끝의 판. 같은 libc6 에서 나온 두 파일은 같다.
     * 게스트의 pocketop-glibc-patch 의 glibc_version 과 같은 규칙이다.
     * @param data 파일 내용
     * @return "Ubuntu GLIBC 2.43-2ubuntu2.8 2.43" 꼴, 못 찾으면 null
     */
    static String version(byte[] data) {
        outer:
        for (int i = 0; i + RELEASE.length <= data.length; i++) {
            for (int k = 0; k < RELEASE.length; k++) if (data[i + k] != RELEASE[k]) continue outer;
            int open = -1;
            for (int j = i - 1; j >= 0 && i - j <= 81; j--) {
                byte c = data[j];
                if (c == '(') { open = j; break; }
                if (c == ')' || c == '\n') break;
            }
            if (open < 0 || open == i - 1) continue;
            int s = i + RELEASE.length, e = s;
            while (e < data.length && ((data[e] >= '0' && data[e] <= '9') || data[e] == '.')) e++;
            while (e > s && data[e - 1] == '.') e--;
            if (e - s < 2 || data[s] < '0' || data[s] > '9') continue;
            return new String(data, open + 1, i - open - 1, StandardCharsets.ISO_8859_1) + " " + new String(data, s, e - s, StandardCharsets.ISO_8859_1);
        }
        return null;
    }

    /**
     * 패치 뒤에도 남은 위험 자리: 막히는 번호를 x8/w8 에 넣고 x8 을 바꾸기 전에 svc 하는 곳과 TCGETS2/TCSETS2 의 윗부분을 movk 하는 곳.
     * 게스트의 pocketop-glibc-patch 의 residual 과 같은 규칙이다.
     * @param data 패치한 내용
     * @return 남은 자리의 설명 (없으면 빈 목록)
     */
    static List<String> residual(byte[] data) {
        List<String> left = new ArrayList<>();
        if (data.length < 64 || data[0] != 0x7f || data[1] != 'E' || data[4] != 2 || data[5] != 1) return left;
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int phoff = (int) b.getLong(32), phent = b.getShort(54) & 0xffff, phnum = b.getShort(56) & 0xffff;
        for (int i = 0; i < phnum; i++) {
            int at = phoff + i * phent;
            if (at + 56 > data.length) break;
            if (b.getInt(at) != 1 || (b.getInt(at + 4) & 1) == 0) continue;
            long off = b.getLong(at + 8), fsz = b.getLong(at + 32);
            int end = (int) Math.min(data.length, off + fsz) & ~3;
            for (int p = (int) (off + 3) & ~3; p + 4 <= end; p += 4) {
                int w = b.getInt(p);
                if ((w & 0x7fe0001f) == 0x52800008) {   // movz x8/w8, #imm (hw=0)
                    int nr = (w >>> 5) & 0xffff;
                    for (int blocked : BLOCKED_NR) {
                        if (nr != blocked) continue;
                        int lim = Math.min(end, p + 4 + 64);
                        for (int q = p + 4; q < lim; q += 4) {
                            int x = b.getInt(q);
                            if (x == SVC) { left.add("nr " + nr + " @0x" + Integer.toHexString(q)); break; }
                            if ((x & 0x1f) == 8 || x == MOV_X0_ENOSYS) break;
                        }
                    }
                }
                if ((w & 0x7fe00000) == 0x72a00000) {   // movk, hw=1 (lsl #16)
                    int imm = (w >>> 5) & 0xffff;
                    if (imm == 0x802c || imm == 0x402c) left.add("TCxETS2 @0x" + Integer.toHexString(p));
                }
            }
        }
        return left;
    }
}
