package io.github.gjaku1031.pocketop.backup;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 가상 머신의 우분투를 백업에 담는다: 홈, 직접 깐 꾸러미의 이름, 더한 저장소, 홈 밖에서 사람이 두거나 고친 것. 나머지 우분투는 다시 깔면 같다.
 * 홈 밖에서 무엇을 담을지는 여기서 가른다({@link OldUbuntu#backsUp}): 받는 쪽에는 가를 장부가 없다.
 */
final class HomeExport {
    private final HomeTool ubuntu;

    HomeExport(HomeTool ubuntu) { this.ubuntu = ubuntu; }

    /**
     * 담는다. 우분투의 프로그램이 모두 닫히고, 담는 동안 홈에는 아무도 쓰지 못한다.
     *
     * @param w 받을 백업. 끝 표시는 백업이 쓴다
     */
    void write(Backup.Writer w, long now) throws IOException {
        JSONObject about = ubuntu.ask("about");
        w.bytes(BackupEntries.GUEST_ABOUT, about.toString().getBytes(StandardCharsets.UTF_8), now);
        // 이 둘은 빠지면 안 된다: 새로 까는 우분투에서 사람이 깐 것을 되찾을 길이 없다
        w.bytes(BackupEntries.GUEST_PACKAGES, ubuntu.read("packages"), now);
        ByteArrayOutputStream chosen = new ByteArrayOutputStream();
        for (String p : TarItems.text(ubuntu.read("candidates")).split("\0")) {
            if (p.isEmpty() || !OldUbuntu.backsUp(p)) continue;
            if (OldUbuntu.hasLines(p) && OldUbuntu.asMade(p, new String(ubuntu.read("show", p), StandardCharsets.UTF_8))) continue;
            chosen.write(TarItems.raw(p));
            chosen.write(0);
        }
        ubuntu.write(chosen.toByteArray(), tar -> copy(tar, w));
    }

    /** 가져올 때와 같은 코드로 읽어 옮겨 적는다: 읽을 수 없는 백업이 만들어지지 않는다 */
    private static void copy(InputStream tar, Backup.Writer w) throws IOException {
        TarItems from = new TarItems(tar);
        TarOut to = new TarOut(w.out);
        byte[] buf = new byte[1 << 16];
        for (TarItems.Item i; (i = from.next()) != null; ) {
            if (i.type == '3' || i.type == '4' || i.type == '6') { w.skipped++; continue; }
            w.current = TarItems.shown(i.name);
            w.currentSinceMs = System.currentTimeMillis();
            to.head(i.name, i.isDir() ? '5' : i.type, i.isFile() ? i.size : 0, i.mode & 07777, i.mtime, i.isLink() || i.isHardLink() ? i.link : null);
            if (i.isFile()) {
                for (int n; (n = from.read(buf, buf.length)) >= 0; ) {
                    w.out.write(buf, 0, n);
                    w.bytes += n;
                }
                to.pad(i.size);
            }
            w.count++;
        }
    }
}
