package io.github.gjaku1031.pocketop.backup;

import java.io.IOException;
import java.util.Arrays;
import java.util.regex.Pattern;

/** 백업을 만든 앱: 머리표에 적힌 패키지 이름과, 파일 안에서 그 앱의 폴더를 가리키는 글. 코드에 적어 둔 이름은 없다 */
final class OldApp {
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");

    private OldApp() { }

    /** 머리표의 패키지 이름이 앱의 이름인지 본다 (남이 쓴 값이고, 경로에 붙인다) */
    static String name(String pkg) throws IOException {
        if (pkg != null && !PACKAGE.matcher(pkg).matches()) throw new IOException("백업의 패키지 이름이 이상함");
        return pkg;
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
}
