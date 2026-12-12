package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.guest.TarExtract;

import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;

/**
 * 묶음 하나가 든 tar.gz 를 푼다. 푼 것이 묶음의 규칙에 맞는지(링크, 이름, 크기)는 {@link Bundle#open} 이 본다.
 * TODO(#38): 목록의 묶음을 받는 쪽(#37 의 BundleFetch)도 풀기와 해시를 따로 한다. 둘을 하나로 합친다
 */
final class BundleArchive {
    /** 푼 tar 의 상한: 묶음의 상한에 파일마다 붙는 머리(머리·pax·채움, 넉넉히 4 KiB)를 더한 것. 작게 압축한 큰 파일이 폰을 채우지 못하게 */
    static final long MAX_TAR = Bundle.MAX_BYTES + Bundle.MAX_FILES * 4096L;

    private BundleArchive() { }

    /**
     * @param into 비어 있는 앱 폴더
     * @return 묶음 폴더: into, 또는 그 안의 하나뿐인 폴더 (GitHub 이 만드는 압축 파일과 {@code tar czf x.tgz <폴더>} 의 꼴)
     */
    static File unpack(InputStream gz, File into) throws IOException {
        TarExtract.extract(new Limited(new GZIPInputStream(gz)), into, false, null, null);
        if (new File(into, Bundle.MANIFEST).exists()) return into;
        File[] all = into.listFiles();
        return all != null && all.length == 1 && all[0].isDirectory() ? all[0] : into;
    }

    private static final class Limited extends FilterInputStream {
        private long left = MAX_TAR;

        Limited(InputStream in) { super(in); }

        private int count(int n) throws IOException {
            if (n > 0 && (left -= n) < 0) throw new BadManifestException("bundle", "풀면 " + MAX_TAR + " 바이트가 넘음");
            return n;
        }

        @Override public int read() throws IOException {
            int b = super.read();
            if (b >= 0) count(1);
            return b;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException { return count(super.read(b, off, len)); }
    }
}
