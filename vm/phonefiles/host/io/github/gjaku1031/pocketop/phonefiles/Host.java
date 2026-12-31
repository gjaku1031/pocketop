package io.github.gjaku1031.pocketop.phonefiles;

import android.os.ParcelFileDescriptor;

import io.github.gjaku1031.pocketop.ninep.NineServer;
import io.github.gjaku1031.pocketop.relay.FdLink;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** {@code FilesService} 노릇: 물려받은 소켓 하나에 폴더를 낸다. {@code Host <폴더> <fd 번호> <있으면 켜진 것인 파일>} */
public final class Host {
    public static void main(String[] a) throws Exception {
        PhoneFolder folder = new PhoneFolder(a[0], () -> Files.exists(Path.of(a[2])), () -> "off\n", () -> "broken\n", Throwable::printStackTrace);
        FdLink link = new FdLink(ParcelFileDescriptor.adoptFd(Integer.parseInt(a[1])));
        int[] kinds = new int[256];
        new NineServer(folder, counting(link.input(), kinds), link.output(), (line, e) -> {
            System.err.println(line);
            e.printStackTrace();
        }).run();
        StringBuilder all = new StringBuilder("served");
        for (int i = 0; i < kinds.length; i++) if (kinds[i] > 0) all.append(' ').append(i).append('x').append(kinds[i]);
        System.out.println(all);
    }

    /** 오간 요청을 종류마다 센다. 에뮬레이션의 시간은 뜻이 없지만 요청의 수는 폰에서도 같다 */
    private static InputStream counting(InputStream in, int[] kinds) {
        return new FilterInputStream(in) {
            private long at, size;

            @Override public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                for (int i = 0; i < n; i++) {
                    if (at < 4) size = at == 0 ? b[off + i] & 0xff : size | (long) (b[off + i] & 0xff) << 8 * at;
                    else if (at == 4) kinds[b[off + i] & 0xff]++;
                    else {   // 몸은 건너뛴다
                        long skip = Math.min(n - i, size - at);
                        i += (int) skip - 1;
                        at += skip - 1;
                    }
                    if (++at == size) at = 0;
                }
                return n;
            }
        };
    }
}
