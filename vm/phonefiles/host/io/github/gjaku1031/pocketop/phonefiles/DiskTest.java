package io.github.gjaku1031.pocketop.phonefiles;

import io.github.gjaku1031.pocketop.ninep.NineClient;
import io.github.gjaku1031.pocketop.ninep.NineClient.Reply;
import io.github.gjaku1031.pocketop.ninep.Tree;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

/**
 * 진짜 파일로 보는 것: 폴더 밖으로 나가는 길, 다른 앱의 자료, 스위치, 자리 없음, 그리고 서버만의 빠르기. 커널은 끼지 않는다.
 * {@code DiskTest <빈 폴더> <작은 tmpfs>}. 빈 폴더의 {@code phone/mounted} 에는 다른 파일 시스템이 얹혀 있어야 한다.
 */
public final class DiskTest {
    private static final int EACCES = 13, ENOTDIR = 20, ENOSPC = 28, ELOOP = 40;
    private static int failed;
    private static boolean on = true;

    private static void check(String what, boolean ok, Object detail) {
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (detail == null ? "" : "  " + detail));
    }

    /** 앱처럼 폴더 하나를 여러 연결이 나눠 쓴다. 맨 위 폴더는 끝까지 쥔다 */
    private static final Map<Path, PhoneFolder> FOLDERS = new HashMap<>();

    private static NineClient open(Path dir) throws IOException {
        return new NineClient(FOLDERS.computeIfAbsent(dir, d -> new PhoneFolder(d.toString(), () -> on, () -> "off", () -> "broken"))).hello();
    }

    private static byte[] read(NineClient c, int fid) throws IOException {
        Reply r = c.ask(116, fid, 0L, 1000);
        if (r.errno() != 0) return null;
        byte[] b = new byte[r.body().getInt()];
        r.body().get(b);
        return b;
    }

    private static List<String> list(NineClient c, String... path) throws IOException {
        c.walk(50, path);
        c.ask(12, 50, 0);
        List<String> names = new ArrayList<>();
        for (long at = 0; ; ) {
            Reply r = c.ask(40, 50, at, 100_000);
            if (r.errno() != 0) throw new IOException("errno " + r.errno());
            if (r.body().getInt() == 0) break;
            while (r.body().hasRemaining()) {
                r.body().position(r.body().position() + 13);
                at = r.body().getLong();
                r.body().get();
                byte[] n = new byte[r.body().getShort()];
                r.body().get(n);
                names.add(new String(n, StandardCharsets.UTF_8));
            }
        }
        c.ask(120, 50);
        return names;
    }

    private static long fds() throws IOException {
        try (Stream<Path> s = Files.list(Path.of("/proc/self/fd"))) {
            return s.count();
        }
    }

    public static void main(String[] a) throws Exception {
        Path work = Path.of(a[0]), phone = work.resolve("phone"), outside = Files.createDirectories(work.resolve("outside")), small = Path.of(a[1]);
        Files.writeString(outside.resolve("f"), "SECRET");
        for (String d : new String[] {"Android/data/com.example.app", "Android/obb", "Android/media", "사진", "real"}) Files.createDirectories(phone.resolve(d));
        Files.writeString(phone.resolve("Android/data/com.example.app/f"), "SECRET");
        Files.writeString(phone.resolve("Android/media/m"), "media");
        Files.writeString(phone.resolve("mounted/f"), "SECRET");
        Files.writeString(phone.resolve("real/f"), "plain");
        Files.createSymbolicLink(phone.resolve("link"), outside);
        Files.createSymbolicLink(phone.resolve("filelink"), outside.resolve("f"));
        for (Path p : List.of(phone, small)) {
            try (NineClient warm = open(p)) {
                list(warm);
            }
        }
        long before = fds();
        try (NineClient c = open(phone)) {
            links(c, outside);
            android(c, phone);
            check("a mounted folder is not entered", c.walk(2, "mounted", "f").errno() == EACCES || c.walk(2, "mounted").errno() == EACCES, null);
            race(c, phone, outside);
            deleted(c, phone);
            theSwitch(c);
        }
        full(small);
        broken(phone);
        check("no file is left open", fds() == before, before + " → " + fds());
        try (Stream<Path> s = Files.list(outside)) {
            check("nothing was made outside", s.count() == 1 && Files.readString(outside.resolve("f")).equals("SECRET"), null);
        }
        speed(phone);
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void links(NineClient c, Path outside) throws IOException {
        check("a link is not followed", c.walk(1, "link", "f").body().getShort(0) == 1, null);   // 첫 칸까지만 갔다고 답한다
        c.walk(1, "filelink");
        check("a link to a file does not open", c.ask(12, 1, 0).errno() == EACCES, null);
        check("nor does its size change", c.ask(26, 1, 8, 0, 0, 0, 0L, 0L, 0L, 0L, 0L).errno() != 0, null);
        check("nor its time", c.ask(26, 1, 0x30, 0, 0, 0, 0L, 0L, 0L, 0L, 0L).errno() != 0, null);
        c.ask(120, 1);
        c.walk(1);
        check("making a file does not follow a link", c.ask(14, 1, "filelink", 0101 | 01000, 0644, 0).errno() == ELOOP, null);
        c.ask(120, 1);
        c.walk(1, "link");
        check("a link is not a folder", c.ask(72, 1, "new", 0755, 0).errno() == ENOTDIR && c.ask(74, 0, "real", 1, "x").errno() == ENOTDIR, null);
        c.ask(120, 1);
    }

    private static void android(NineClient c, Path phone) throws IOException {
        check("only media shows in Android", list(c, "Android").equals(List.of(".", "..", "media")), list(c, "Android"));
        for (String d : new String[] {"data", "obb", "DATA", "sandbox", "da\u200bta"}) {
            c.walk(1, "Android");
            check("Android/" + d + " is refused", c.ask(110, 1, 2, (short) 1, d).errno() == EACCES, null);
            check("nor made or removed", c.ask(72, 1, d, 0755, 0).errno() == EACCES && c.ask(76, 1, d, 0x200).errno() == EACCES
                    && c.ask(74, 1, d, 0, "x").errno() == EACCES && c.ask(74, 0, "real", 1, d).errno() == EACCES, null);
            c.ask(120, 1);
        }
        check("Android stays where it is", c.ask(74, 0, "Android", 0, "x").errno() == EACCES && c.ask(74, 0, "real", 0, "android").errno() == EACCES
                && c.ask(76, 0, "Android", 0x200).errno() == EACCES && c.ask(72, 0, "ANDROID", 0755, 0).errno() == EACCES, null);
        c.walk(1, "Android", "media", "m");
        c.ask(12, 1, 0);
        check("Android/media is read", "media".equals(new String(read(c, 1))), null);
        c.ask(120, 1);
        check("and the rest is untouched", Files.exists(phone.resolve("Android/data/com.example.app/f")), null);
    }

    /** 폰의 다른 앱이 폴더를 바깥을 가리키는 링크로 끊임없이 바꿔치는 동안 읽고 만든다 */
    private static void race(NineClient c, Path phone, Path outside) throws Exception {
        Path swap = phone.resolve("swap"), spare = phone.resolve("spare"), toOut = phone.resolve("toOut");
        boolean[] stop = {false};
        long[] swaps = {0};
        Thread t = new Thread(() -> {
            try {
                Files.createSymbolicLink(toOut, outside);
                Files.createDirectory(swap);
                Files.writeString(swap.resolve("f"), "plain");
                while (!stop[0]) {
                    Files.move(swap, spare, StandardCopyOption.ATOMIC_MOVE);
                    Files.move(toOut, swap, StandardCopyOption.ATOMIC_MOVE);
                    Files.move(swap, toOut, StandardCopyOption.ATOMIC_MOVE);
                    Files.move(spare, swap, StandardCopyOption.ATOMIC_MOVE);
                    swaps[0]++;
                }
            } catch (IOException e) { throw new IllegalStateException(e); }
        });
        t.start();
        int plain = 0, leaked = 0, refused = 0;
        long end = System.nanoTime() + 5_000_000_000L;
        for (int i = 0; System.nanoTime() < end; i++) {
            int walked = c.walk(1, "swap", "f").type();
            if (walked == 111 && c.ask(12, 1, 2).errno() == 0) {
                byte[] got = read(c, 1);
                if (got != null && new String(got).equals("SECRET")) leaked++;
                else plain++;
            } else refused++;
            c.ask(120, 1);
            if (c.walk(2, "swap").type() == 111) {
                c.ask(72, 2, "made" + i, 0755, 0);
                c.ask(76, 2, "made" + i, 0x200);
                c.ask(76, 2, "f.none", 0);
                c.ask(120, 2);
            }
        }
        stop[0] = true;
        t.join();
        check("swapping a folder for a link leads nowhere", leaked == 0 && plain > 100 && refused > 100, plain + " read, " + refused + " refused, " + swaps[0] + " swaps");
    }

    private static void deleted(NineClient c, Path phone) throws IOException {
        Files.writeString(phone.resolve("gone"), "still here");
        c.walk(1, "gone");
        c.ask(12, 1, 2);
        c.ask(76, 0, "gone", 0);
        check("a deleted file stays readable while open", "still here".equals(new String(read(c, 1))) && c.ask(26, 1, 8, 0, 0, 0, 5L, 0L, 0L, 0L, 0L).errno() == 0
                && "still".equals(new String(read(c, 1))) && !Files.exists(phone.resolve("gone")), null);
        c.ask(120, 1);
    }

    private static void theSwitch(NineClient c) throws Exception {
        c.walk(1, "real", "f");
        c.ask(12, 1, 2);
        on = false;
        Thread.sleep(400);
        check("off: an open file is cut", c.ask(116, 1, 0L, 10).errno() == EACCES && c.ask(118, 1, 0L, 1, new byte[1]).errno() == EACCES, null);
        check("off: the folder says why", list(c).equals(List.of(".", "..", PhoneFolder.NOTE)), list(c));
        check("off: nothing can be saved", c.ask(72, 0, "x", 0755, 0).errno() == 30, null);
        on = true;
        Thread.sleep(400);
        check("on again: the same open file goes on", "plain".equals(new String(read(c, 1))) && list(c).contains("real"), null);
        c.ask(120, 1);
    }

    private static void full(Path small) throws IOException {
        try (NineClient c = open(small)) {
            c.walk(1);
            c.ask(14, 1, "big", 0101, 0644, 0);
            byte[] piece = new byte[100_000];
            int errno = 0;
            for (long at = 0; at < 100_000_000 && errno == 0; at += piece.length) errno = c.ask(118, 1, at, piece.length, piece).errno();
            check("a full phone is an error of the write itself", errno == ENOSPC, errno);
        }
        Files.delete(small.resolve("big"));
    }

    private static void broken(Path phone) throws IOException {
        try (NineClient c = open(phone.resolve("none"))) {
            check("storage that cannot be opened says why", list(c).equals(List.of(".", "..", PhoneFolder.NOTE)), null);
            c.walk(1, PhoneFolder.NOTE);
            c.ask(12, 1, 0);
            check("with its own reason", "broken".equals(new String(read(c, 1))), null);
        }
    }

    /** 커널이 {@code ls -l} 할 때 보내는 것과 같은 요청들, 그리고 큰 파일 하나. 이 기계의 수이고 폰의 수가 아니다 */
    private static void speed(Path phone) throws IOException {
        Path many = Files.createDirectories(phone.resolve("many"));
        byte[] one = new byte[1000];
        new Random(1).nextBytes(one);
        for (int i = 0; i < 5000; i++) Files.write(many.resolve(String.format("IMG_%05d.jpg", i)), one);
        try (NineClient c = open(phone)) {
            for (int round = 0; round < 3; round++) {
                long t = System.nanoTime();
                List<String> names = list(c, "many");
                long listed = System.nanoTime();
                c.walk(1, "many");
                for (String n : names.subList(2, names.size())) {
                    c.ask(110, 1, 2, (short) 1, n);
                    c.ask(24, 2, 0x7ffL);
                    c.ask(120, 2);
                }
                c.ask(120, 1);
                long end = System.nanoTime();
                System.out.printf("speed  5000 files: names %d ms, then walk+getattr+clunk each %d ms (%.0f requests/s)%n",
                        (listed - t) / 1_000_000, (end - listed) / 1_000_000, 15000 / ((end - listed) / 1e9));
            }
            byte[] piece = new byte[131072];
            int count = 4096;
            c.walk(1);
            c.ask(14, 1, "big", 0102, 0644, 0);
            for (int round = 0; round < 2; round++) {
                long t = System.nanoTime();
                for (int i = 0; i < count; i++) c.ask(118, 1, (long) i * piece.length, piece.length, piece);
                long wrote = System.nanoTime();
                for (int i = 0; i < count; i++) c.ask(116, 1, (long) i * piece.length, piece.length);
                long end = System.nanoTime();
                double mb = (double) count * piece.length / 1e6;
                System.out.printf("speed  %.0f MB one request at a time: write %.0f MB/s, read %.0f MB/s%n", mb, mb / ((wrote - t) / 1e9), mb / ((end - wrote) / 1e9));
            }
        }
        Files.delete(phone.resolve("big"));
    }
}
