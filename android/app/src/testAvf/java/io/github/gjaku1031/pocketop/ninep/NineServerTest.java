package io.github.gjaku1031.pocketop.ninep;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.ninep.NineClient.Reply;
import io.github.gjaku1031.pocketop.ninep.Tree.Kind;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.EOFException;
import java.io.IOException;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;

/** 9P 서버의 규약과, 우분투가 틀린 것을 보낼 때. 진짜 커널과 맞는지는 vm/phonefiles/test.sh 가 본다 */
@Timeout(120)
class NineServerTest {
    private final MemoryTree tree = new MemoryTree();
    private NineClient c;

    @BeforeEach void setUp() throws IOException {
        tree.top.put("글.txt", Kind.FILE).data = "안녕".getBytes(StandardCharsets.UTF_8);
        tree.top.put("사진", Kind.DIR).put("a.jpg", Kind.FILE).data = new byte[300_000];
        c = new NineClient(tree).hello();
    }

    @AfterEach void tearDown() throws IOException {
        c.close();
        assertEquals(0, tree.held.get(), "연 것이 남음");
    }

    private void dropped() throws Exception {
        assertTrue(c.ended(10_000), "연결을 끊어야 한다");
        assertEquals(0, tree.held.get());
    }

    @Test void readsAndWrites() throws IOException {
        assertEquals(111, c.walk(1, "글.txt").type());
        assertEquals(13, c.ask(12, 1, 2).type());
        Reply r = c.ask(116, 1, 0L, 100);
        assertEquals(6, r.body().getInt());
        byte[] got = new byte[6];
        r.body().get(got);
        assertEquals("안녕", new String(got, StandardCharsets.UTF_8));
        assertEquals(3, c.ask(118, 1, 6L, 3, new byte[] {'!', '!', '!'}).body().getInt());
        assertEquals("안녕!!!", new String(tree.top.in.get("글.txt").data, StandardCharsets.UTF_8));
        assertEquals(0, c.ask(116, 1, 9L, 100).body().getInt(), "끝");
        assertEquals(121, c.ask(120, 1).type());
        assertEquals(NineError.EBADF, c.ask(116, 1, 0L, 1).errno());
    }

    @Test void aReadIsNeverLargerThanTheAgreedMessage() throws IOException {
        c.walk(1, "사진", "a.jpg");
        c.ask(12, 1, 0);
        assertEquals(131072, c.ask(116, 1, 0L, Integer.MAX_VALUE).body().getInt());
        assertEquals(131072, c.ask(116, 1, 0L, -1).body().getInt());
    }

    @Test void createsRenamesAndRemoves() throws IOException {
        c.walk(1);
        assertEquals(15, c.ask(14, 1, "새 글", 0101 | 0200, 0644, 0).type());
        assertEquals(2, c.ask(118, 1, 0L, 2, new byte[2]).body().getInt());
        c.walk(2);
        assertEquals(17, c.ask(14, 2, "새 글", 0101 | 0200, 0644, 0).errno(), "이미 있다");
        assertEquals(75, c.ask(74, 0, "새 글", 0, "글.txt").type());
        assertEquals(2, tree.top.in.get("글.txt").data.length);
        assertEquals(77, c.ask(76, 0, "글.txt", 0).type());
        assertEquals(73, c.ask(72, 0, "폴더", 0755, 0).type());
        assertTrue(tree.top.in.containsKey("폴더"));
    }

    @Test void namesThatLeaveTheFolderAreRefused() throws IOException {
        for (String bad : new String[] {"..", ".", "", "a/b", "/", "a\0b", "사진/a.jpg", "x".repeat(256)}) {
            int walk = c.walk(9, bad).errno();
            assertTrue(walk == NineError.EINVAL || walk == NineError.ENAMETOOLONG || walk == NineError.ENOENT, bad + " → " + walk);
            for (Reply r : new Reply[] {c.ask(72, 0, bad, 0755, 0), c.ask(76, 0, bad, 0x200), c.ask(74, 0, bad, 0, "ok"), c.ask(74, 0, "글.txt", 0, bad)}) {
                assertTrue(r.errno() != 0, bad);
            }
            c.walk(3);
            assertTrue(c.ask(14, 3, bad, 0101, 0644, 0).errno() != 0, bad);
            c.ask(120, 3);
        }
        byte[] broken = {(byte) 0xc0, (byte) 0xaf};
        assertTrue(c.ask(110, 0, 9, (short) 1, (short) 2, broken).errno() != 0, "UTF-8 이 아닌 이름");
        assertEquals(2, tree.top.in.size());
    }

    @Test void linksAndDevicesCannotBeMade() throws IOException {
        assertEquals(NineError.EOPNOTSUPP, c.ask(16, 0, "링크", "/data", 0).errno());
        assertEquals(NineError.EOPNOTSUPP, c.ask(18, 0, "장치", 0, 0, 0, 0).errno());
        assertEquals(NineError.EOPNOTSUPP, c.ask(70, 0, 0, "링크").errno());
    }

    /** 볼 수 없는 것을 빼고 끝이라고 하면 rsync --delete 가 백업에서 지운다 */
    @Test void aFolderThatCannotBeReadToTheEndIsAnError() throws IOException {
        for (int i = 0; i < 300; i++) tree.top.put(String.format("IMG_%03d", i), Kind.FILE);
        tree.sick = "IMG_150";
        c.walk(1);
        c.ask(12, 1, 0);
        int seen = 0;
        long at = 0;
        Reply r;
        while ((r = c.ask(40, 1, at, 4096)).errno() == 0) {
            assertTrue(r.body().getInt() > 0, "끝이라고 답했다");
            for (; r.body().hasRemaining(); seen++) {
                r.body().position(r.body().position() + 13);
                at = r.body().getLong();
                r.body().get();
                r.body().position(r.body().position() + 2 + r.body().getShort(r.body().position()));
            }
        }
        assertEquals(NineError.EIO, r.errno());
        assertEquals(152, seen, "볼 수 있는 데까지는 준다");
        tree.sick = null;
        assertTrue(c.ask(40, 1, at, 4096).body().getInt() > 0, "나으면 그 자리부터 이어진다");
    }

    /** 우분투의 커널은 이 표시를 전하기만 하고 fsync 를 보내지 않는다 */
    @Test void aFileOpenedToSyncIsSyncedByEveryWrite() throws IOException {
        for (int flag : new int[] {010000, 04010000}) {
            tree.synced.set(0);
            c.walk(1, "글.txt");
            c.ask(12, 1, 1 | flag);
            c.ask(118, 1, 0L, 1, new byte[1]);
            c.ask(118, 1, 1L, 1, new byte[1]);
            c.ask(120, 1);
            c.walk(1);
            c.ask(14, 1, "새것", 0101 | flag, 0644, 0);
            c.ask(118, 1, 0L, 1, new byte[1]);
            c.ask(120, 1);
            assertEquals(3, tree.synced.get());
        }
        c.walk(1, "글.txt");
        c.ask(12, 1, 1);
        c.ask(118, 1, 0L, 1, new byte[1]);
        assertEquals(3, tree.synced.get());
    }

    /** 폴더를 나눠 읽어도 빠지거나 겹치는 것이 없다 */
    @Test void listsABigFolderInPieces() throws IOException {
        for (int i = 0; i < 3000; i++) tree.top.put("사진 " + i, Kind.FILE);
        c.walk(1);
        c.ask(12, 1, 0);
        List<String> names = new ArrayList<>();
        long at = 0;
        while (true) {
            Reply r = c.ask(40, 1, at, 4096);
            int n = r.body().getInt();
            if (n == 0) break;
            assertTrue(n <= 4096);
            while (r.body().hasRemaining()) {
                r.body().position(r.body().position() + 13);
                at = r.body().getLong();
                r.body().get();
                byte[] name = new byte[r.body().getShort()];
                r.body().get(name);
                names.add(new String(name, StandardCharsets.UTF_8));
            }
        }
        assertEquals(3004, names.size());
        assertEquals(3004, names.stream().distinct().count());
        assertEquals(List.of(".", ".."), names.subList(0, 2));
        assertEquals(NineError.EINVAL, c.ask(40, 1, 0L, 10).errno(), "하나도 못 담으면 끝이라고 하지 않는다");
    }

    @Test void anAttributeSaysWhoOwnsItAndHowMuchToAskFor() throws IOException {
        c.walk(1, "글.txt");
        Reply r = c.ask(24, 1, 0x7ffL);
        assertEquals(153, r.body().remaining());
        assertEquals(0100600, r.body().getInt(8 + 13));
        assertEquals(1000, r.body().getInt(8 + 13 + 4));
        assertEquals(6, r.body().getLong(8 + 13 + 12 + 16));
        assertEquals(131072, r.body().getLong(8 + 13 + 12 + 24));
        assertEquals(1, r.body().getInt(8 + 1), "0 이면 커널이 미리 읽지 않는다");
        assertEquals(27, c.ask(26, 1, 0x1a8, 0644, 0, 0, 2L, 0L, 0L, 5L, 6L).type());
        assertEquals(2, tree.top.in.get("글.txt").data.length);
        assertEquals(new Tree.Time(5, 6), tree.top.in.get("글.txt").mtime);
    }

    /** 쓰는 중인 파일을 닫으라고 하면, 도는 읽기가 끝난 뒤에 닫힌다 */
    @Test void closingWaitsForTheRequestInFlight() throws IOException {
        c.walk(1, "글.txt");
        c.ask(12, 1, 0);
        tree.slow = new CountDownLatch(1);
        c.send(NineClient.message(116, 5, 1, 0L, 100));
        while (tree.waiting.get() == 0) Thread.onSpinWait();   // 읽기가 파일을 쥔 뒤에 닫는다
        c.send(NineClient.message(120, 6, 1));
        assertEquals(6, c.reply().tag());
        c.send(NineClient.message(108, 7, (short) 5));
        tree.slow.countDown();
        Reply read = c.reply();
        assertEquals(5, read.tag(), "그만두라는 말의 답은 읽기의 답 뒤다");
        assertEquals(117, read.type());
        assertEquals(7, c.reply().tag());
        assertEquals(List.of(), c.logged);
    }

    @Test void twoFlushesOfEachOtherDoNotHang() throws IOException {
        for (int i = 0; i < 300; i++) {
            c.send(NineClient.message(108, 11, (short) 12));
            c.send(NineClient.message(108, 12, (short) 11));
            c.send(NineClient.message(108, 13, (short) 13));
            for (int k = 0; k < 3; k++) assertEquals(109, c.reply().type());
        }
    }

    @Test void placesRunOutWithoutBreakingAnything() throws IOException {
        int held = 0;
        while (c.walk(100 + held).type() == 111) held++;
        assertEquals(NineServer.MAX_FIDS - 1, held);
        assertEquals(NineError.EMFILE, c.walk(99_999).errno());
        c.ask(120, 100);
        assertEquals(111, c.walk(99_999).type());
        assertEquals(101, c.ask(100, 8192, "9P2000.L").type());
        assertEquals(0, tree.held.get(), "처음부터 다시 하면 모두 놓는다");
    }

    @Test void helloAgreesOnASize() throws IOException {
        Reply r = c.ask(100, Integer.MAX_VALUE, "9P2000.L");
        assertEquals(NineServer.MAX_MESSAGE, r.body().getInt());
        assertEquals("unknown", versionOf(c.ask(100, 8192, "9P2000.u")));
        assertEquals("unknown", versionOf(c.ask(100, 100, "9P2000.L")));
        assertEquals("9P2000.L", versionOf(c.ask(100, 8192, "9P2000.L")));
    }

    private static String versionOf(Reply r) {
        byte[] all = r.body().array();
        return new String(all, 6, all.length - 6, StandardCharsets.UTF_8);
    }

    @Test void aMessageTooLargeEndsTheConnection() throws Exception {
        c.send(new byte[] {-1, -1, -1, 127, 116, 1, 0});
        dropped();
    }

    @Test void aMessageTooSmallEndsTheConnection() throws Exception {
        c.send(new byte[] {3, 0, 0, 0, 116, 1, 0});
        dropped();
    }

    @Test void theSameTagTwiceEndsTheConnection() throws Exception {
        c.walk(1, "글.txt");
        c.ask(12, 1, 0);
        tree.slow = new CountDownLatch(1);
        c.send(NineClient.message(116, 5, 1, 0L, 100));
        c.send(NineClient.message(116, 5, 1, 0L, 100));
        Thread.sleep(200);
        tree.slow.countDown();
        dropped();
    }

    @Test void nothingBeforeHello() throws Exception {
        try (NineClient early = new NineClient(tree)) {
            early.send(NineClient.message(104, 1, 0, -1, "root", "", 0));
            assertTrue(early.ended(10_000));
        }
    }

    @Test void halfAMessageIsJustTheEnd() throws Exception {
        c.send(new byte[] {50, 0, 0, 0, 116});
        c.hangUp();
        dropped();
    }

    /** 옳은 요청을 조금씩 망가뜨린 것과 아무 바이트. 서버는 답하거나 끊을 뿐, 뜻밖의 예외도 남는 fd 도 없다 */
    @Test void nonsenseIsAnsweredOrDropped() throws Exception {
        long seed = System.nanoTime();
        Random random = new Random(seed);
        String[] names = {"글.txt", "사진", "a.jpg", "새것", "..", "a/b", ""};
        int[] types = {8, 12, 14, 16, 22, 24, 26, 30, 40, 50, 52, 54, 70, 72, 74, 76, 100, 104, 108, 110, 116, 118, 120, 122};
        int answered = 0, dropped = 0;
        c.close();
        for (int round = 0; round < 60; round++) {
            c = new NineClient(tree).hello();
            try {
                for (int i = 0; i < 300; i++) {
                    int type = random.nextInt(20) == 0 ? random.nextInt(256) : types[random.nextInt(types.length)];
                    List<Object> parts = new ArrayList<>();
                    if (type == 100 && random.nextInt(4) != 0) type = 110;
                    for (int k = random.nextInt(9); k >= 0; k--) {
                        switch (random.nextInt(6)) {
                            case 0 -> parts.add(names[random.nextInt(names.length)]);
                            case 1 -> parts.add((long) random.nextInt(200));
                            case 2 -> parts.add(random.nextLong());
                            case 3 -> parts.add((short) random.nextInt(20));
                            default -> parts.add(random.nextInt(6));
                        }
                    }
                    byte[] raw = NineClient.message(type, i & 7, parts.toArray());
                    if (random.nextInt(4) == 0) raw[7 + random.nextInt(raw.length - 7)] ^= (byte) (1 << random.nextInt(8));
                    boolean last = random.nextInt(200) == 0;
                    if (last) raw[random.nextInt(4)] ^= (byte) (1 << random.nextInt(8));   // 크기를 망가뜨린다
                    c.send(raw);
                    if (last) c.hangUp();   // 서버가 없는 나머지를 마냥 기다리지 않게
                    Reply r = c.reply();
                    answered++;
                    assertTrue(r.type() == 7 || r.type() == raw[4] + 1 || r.type() == (raw[4] & 0xff) + 1, "씨앗 " + seed);
                }
            } catch (EOFException | SocketException e) {
                dropped++;
            }
            c.close();
            assertEquals(0, tree.held.get(), "씨앗 " + seed);
            for (Exception e : c.logged) assertTrue(e instanceof IOException, "씨앗 " + seed + ": " + e);
        }
        assertTrue(answered > 1000, answered + " " + dropped);
        c = new NineClient(tree).hello();
    }

    /** 여럿이 한꺼번에 와도 답이 섞이지 않는다 */
    @Test void manyAtOnce() throws IOException {
        byte[] data = new byte[300_000];
        new Random(1).nextBytes(data);
        tree.top.in.get("사진").in.get("a.jpg").data = data;
        c.walk(1, "사진", "a.jpg");
        c.ask(12, 1, 0);
        for (int i = 0; i < 64; i++) c.send(NineClient.message(116, 100 + i, 1, i * 1000L, 5000));
        for (int i = 0; i < 64; i++) {
            Reply r = c.reply();
            byte[] got = new byte[r.body().getInt()];
            r.body().get(got);
            int from = (r.tag() - 100) * 1000;
            assertArrayEquals(java.util.Arrays.copyOfRange(data, from, from + 5000), got);
        }
    }
}
