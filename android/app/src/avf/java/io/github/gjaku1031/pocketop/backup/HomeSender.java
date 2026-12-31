package io.github.gjaku1031.pocketop.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * 가져오기의 두 번째 읽기: 백업에서 옮길 것만 골라 새 홈의 모양으로 게스트에 보낸다. 이름은 새 홈 기준이고, 주인은 푸는 쪽({@code ubuntu})이 정한다.
 * <p>
 * 도막으로 나눠 보내고, 도막이 디스크에 닿을 때마다 몇 번째까지인지 게스트에 적는다. 끊기면 다음에는 그 앞의 것을 읽고 지나간다.
 * 고르는 규칙이 같으면 차례도 같으므로 번호만으로 이을 수 있다 (규칙이 바뀌었을 수 있는 앱의 갱신 뒤에는 처음부터: 이름표에 앱의 판이 들어 있다).
 */
final class HomeSender {
    /** 새 홈을 만드는 게스트 쪽. 운영은 {@link ImportGuest}, 시험은 이 기계의 tar */
    interface Target {
        /** 도막 하나를 받을 tar 를 띄운다 */
        OutputStream open() throws IOException;
        /**
         * 도막이 끝났다. 받던 tar 가 잘 끝났고 디스크에 닿은 것을 본 뒤에 적고 돌아온다.
         *
         * @param items 처음부터 이만큼은 다시 보내지 않아도 된다
         */
        void saved(long items) throws IOException;
        /** 가운데서 그만둔다: 받던 tar 를 끝낸다. 열지 않았으면 아무 일도 하지 않는다 */
        void stop();
    }

    /** 폴더 하나의 진짜 권한과 때. 다 보낸 뒤에 맞춘다 */
    private static final class Folder {
        final String name;
        final int mode;
        final long mtime;
        Folder(String name, int mode, long mtime) { this.name = name; this.mode = mode; this.mtime = mtime; }
    }

    /** 이만큼 지날 때마다 도막을 끊는다: 끊겼을 때 다시 하는 일이 이만큼을 크게 넘지 않는다 (큰 파일 하나는 나누지 않는다) */
    static final long PIECE_MS = 30_000;

    private final ImportPlan plan;
    private final Target to;
    private final LongSupplier clock;
    private final byte[] buf = new byte[1 << 16];
    private final List<Folder> folders = new ArrayList<>();
    private OutputStream raw;
    private TarOut out;
    private long opened;

    /** @param clock 흐른 시간 (ms) */
    HomeSender(ImportPlan plan, Target to, LongSupplier clock) {
        this.plan = plan;
        this.to = to;
        this.clock = clock;
    }

    /**
     * 백업을 처음부터 읽으며 보낸다.
     *
     * @param tar  압축을 푼 백업. {@link ImportReader} 가 끝까지 읽어 본 그 파일이다
     * @param from 이미 게스트에 있는 항목 수
     * @param seen 진행: 보낸 항목 수 (from 을 넣어서), 보낸 바이트
     */
    void send(InputStream tar, long from, BiConsumer<Long, Long> seen) throws IOException {
        boolean done = false;
        try {
            TarItems t = new TarItems(tar);
            long n = 0, bytes = 0;
            for (TarItems.Item i; (i = t.next()) != null; ) {
                if (!i.name.startsWith(BackupEntries.GUEST_DIR + "/")) continue;
                String path = ImportReader.path(i.name), name = name(i, path);
                if (name == null) continue;
                // 폴더는 이어서 할 때도 모아야 한다: 권한은 끝에 한 번에 맞춘다
                if (i.isDir()) folders.add(new Folder(name, i.mode & 01777, i.mtime));
                if (++n > from) {
                    if (raw == null) open();
                    one(t, i, name);
                    bytes += i.size;
                    if (clock.getAsLong() - opened >= PIECE_MS) close(n);
                }
                seen.accept(n, bytes);
            }
            if (raw != null) close(n);
            // 쓸 수 없는 폴더(0555)를 처음부터 그대로 만들면 다음 도막이 그 안에 쓰지 못하고, 때는 안에 쓸 때마다 바뀐다
            open();
            for (int f = folders.size() - 1; f >= 0; f--) {
                Folder d = folders.get(f);
                out.head(d.name, '5', 0, d.mode, d.mtime, null);
            }
            close(n);
            done = true;
        } finally {
            if (!done) to.stop();
        }
    }

    /** 새 홈에서의 이름. 옮기지 않으면 null */
    private String name(TarItems.Item i, String path) throws IOException {
        if (i.type == '3' || i.type == '4' || i.type == '6') return null;
        String rel = OldUbuntu.inHome(path);
        if (rel == null) return plan.keep.contains(path) ? kept(path) : null;
        if (!OldUbuntu.homeMoves(rel) || plan.homeDrop.contains(rel)) return null;
        return rel.isEmpty() ? "./" : "./" + rel + (i.isDir() ? "/" : "");
    }

    private String kept(String path) { return "./" + plan.keptDir + path; }

    private void one(TarItems t, TarItems.Item i, String name) throws IOException {
        if (i.isDir()) out.head(name, '5', 0, i.mode & 01777 | 0700, i.mtime, null);
        else if (i.isLink()) out.head(name, '2', 0, 0777, i.mtime, OldUbuntu.link(i.link, plan.pkg));
        else if (i.isHardLink()) {
            String target = target(i, name);
            // 대상이 오지 않으면 걸 수 없다. 살피며 세어 두었다 (ImportPlan.lostLinks)
            if (target != null) out.head(name, '1', 0, i.mode & 0777, i.mtime, target);
        } else {
            // setuid, setgid 는 뗀다: root 의 것이던 파일이 ubuntu 의 것이 된다
            out.head(name, '0', i.size, i.mode & 0777, i.mtime, null);
            for (int n; (n = t.read(buf, buf.length)) >= 0; ) raw.write(buf, 0, n);
            out.pad(i.size);
        }
    }

    private String target(TarItems.Item i, String name) throws IOException {
        if (!i.link.startsWith(BackupEntries.GUEST_DIR + "/")) return null;
        String path = ImportReader.path(i.link), rel = OldUbuntu.inHome(path);
        boolean inHome = !name.startsWith("./" + plan.keptDir + "/");
        if (rel == null) return !inHome && plan.keep.contains(path) ? kept(path) : null;
        return inHome && OldUbuntu.homeMoves(rel) && !plan.homeDrop.contains(rel) ? "./" + rel : null;
    }

    private void open() throws IOException {
        raw = to.open();
        out = new TarOut(raw);
        opened = clock.getAsLong();
    }

    private void close(long items) throws IOException {
        out.end();
        raw = null;
        to.saved(items);
    }
}
