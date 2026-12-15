package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;

/**
 * 우분투 glibc 를 Android 앱 안에서 돌게 패치한다 (게스트의 /usr/local/sbin/pocketop-glibc-patch 와 같은 규칙).
 *  - seccomp: Android 앱 필터는 set_robust_list/rseq/clone3 에 SIGSYS 를 보낸다. ld.so 와 libc 는 훅이 뜨기 전에
 *    이것들을 부르므로, svc 를 nop (set_robust_list) 또는 mov x0,#-ENOSYS (rseq, clone3: glibc 가 대체 경로로 간다)로.
 *  - termios: SELinux 가 앱 pty 에서 TCGETS2/TCSETS2 ioctl 을 막는다 (EACCES → isatty 거짓, bash 비대화형).
 *    glibc 2.42+ 의 isatty/tcgetattr/tcsetattr 가 쓰는 상수를 TCGETS(0x5401)/TCSETS(0x5402) 로. 구조체 앞 36바이트는 같다.
 * 앱이 켜질 때마다 확인하는 안전장치: 평소에는 apt 의 DPkg::Post-Invoke 훅이 libc6 업데이트 뒤에 패치한다.
 */
final class GlibcPatch {
    private static final int SVC = 0xd4000001, NOP = 0xd503201f, MOV_X0_ENOSYS = 0x928004a0;
    private static final int MOV_X8_SET_ROBUST_LIST = 0xd2800c68, MOV_X8_CLONE3 = 0xd2803668, MOV_X8_RSEQ = 0xd28024a8;
    private static final int[][] TERMIOS = {
            {0xd28a8541, 0xf2b00581, 0xd28a8021},   // mov x1,#0x542a; movk x1,#0x802c,lsl#16 → mov x1,#0x5401
            {0xd28a8560, 0xf2a80580, 0xd28a8040},   // mov x0,#0x542b; movk x0,#0x402c,lsl#16 → mov x0,#0x5402
    };
    static final String[] FILES = {"usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1", "usr/lib/aarch64-linux-gnu/libc.so.6"};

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
}
