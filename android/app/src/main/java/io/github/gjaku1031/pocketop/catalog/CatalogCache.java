package io.github.gjaku1031.pocketop.catalog;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * 마지막으로 받은 목록 (기술 1차: 망이 없으면 마지막 것을 보인다). 받은 바이트와 서명을 그대로 두고, 읽을 때마다 서명을 다시 확인한다.
 * 파일 하나에 담는다: 목록과 서명을 따로 두면 그 사이에 죽었을 때 짝이 맞지 않는다.
 */
final class CatalogCache {
    private static final int MAGIC = 0x50584931;   // "PXI1"

    /** 빈 바이트는 "없음" 이다 */
    static final class Stored {
        static final byte[] NONE = new byte[0];
        /** 이 안의 것이 모두 온 커밋. 일부만 받아들였으면 "" */
        String head = "";
        /** 마지막으로 확인에 성공한 때 (ms) */
        long checkedAt;
        byte[] index = NONE, signature = NONE, community = NONE;
    }

    private final File file;

    CatalogCache(File file) { this.file = file; }

    /** 없거나 읽지 못하면 빈 것 */
    Stored load() throws IOException {
        Stored s = new Stored();
        if (!file.isFile()) return s;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != MAGIC) throw new IOException("캐시의 꼴이 아님");
            s.head = in.readUTF();
            s.checkedAt = in.readLong();
            s.index = blob(in);
            s.signature = blob(in);
            s.community = blob(in);
        }
        return s;
    }

    void save(Stored s) throws IOException {
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함: " + dir);
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream raw = new FileOutputStream(tmp); DataOutputStream out = new DataOutputStream(new BufferedOutputStream(raw))) {
            out.writeInt(MAGIC);
            out.writeUTF(s.head);
            out.writeLong(s.checkedAt);
            for (byte[] b : new byte[][]{s.index, s.signature, s.community}) {
                out.writeInt(b.length);
                out.write(b);
            }
            out.flush();
            raw.getFD().sync();
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private byte[] blob(DataInputStream in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > file.length()) throw new IOException("캐시의 길이가 이상함: " + n);
        byte[] b = new byte[n];
        in.readFully(b);
        return b;
    }
}
