package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** 문 서명과 공개 키 (ADR-0074): 앱의 키로 한 서명만 맞고, 공개 키는 Provider 의 답에서 꺼내며, 다시 받기는 1분에 한 번 */
class DoorKeysTest {
    @Test void 같은_키의_서명만_맞는다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make(), other = TestDoorKeys.make();
        String sig = k.signer().sign("worker|c|aa|bb|40000");
        assertTrue(k.verifier().verify("worker|c|aa|bb|40000", sig));
        assertFalse(k.verifier().verify("worker|c|aa|bb|40001", sig), "글이 한 자라도 다르면");
        assertFalse(other.verifier().verify("worker|c|aa|bb|40000", sig), "다른 키");
        assertFalse(k.verifier().verify("x", "base64 가 아님!"), "꼴이 틀린 서명은 예외 없이 거짓");
        assertFalse(k.verifier().verify("x", ""));
    }

    @Test void 공개_키를_글로_보냈다_되살린다() {
        TestDoorKeys k = TestDoorKeys.make();
        String text = DoorKeys.encode(k.pair.getPublic());
        assertArrayEquals(k.pair.getPublic().getEncoded(), DoorKeys.decode(text).getEncoded());
        assertNull(DoorKeys.decode("AAAA"));
        assertNull(DoorKeys.decode("null"));
    }

    @Test void content_call_의_출력에서_공개_키를_꺼낸다() {
        String key = DoorKeys.encode(TestDoorKeys.make().pair.getPublic());
        assertEquals(key, DoorKeys.parseCall("Result: Bundle[{pocketop_door_key=" + key + "}]\n"));
        assertNull(DoorKeys.parseCall("Result: null\n"), "Provider 가 답하지 않음");
        assertNull(DoorKeys.parseCall("Result: Bundle[mParcelledData.dataSize=320]\n"), "풀지 않은 꼴");
        assertNull(DoorKeys.parseCall("Error while accessing provider:io.example.door\n"));
        assertNull(DoorKeys.parseCall(null));
    }

    @Test void 패키지_이름의_꼴만_받는다() {
        assertTrue(DoorKeys.validPackage("io.github.example.app"));
        assertFalse(DoorKeys.validPackage("app"), "점이 없다");
        assertFalse(DoorKeys.validPackage("io.example; reboot"));
        assertFalse(DoorKeys.validPackage("io.example/../x"));
        assertFalse(DoorKeys.validPackage(null));
        assertArrayEquals(new String[]{"/system/bin/content", "call", "--uri", "content://io.example.app.door", "--method", "key"},
                DoorKeys.callArgs("io.example.app"));
    }

    @Test void 공개_키는_처음_쓸_때_받고_맞으면_다시_받지_않는다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        List<Long> fetched = new ArrayList<>();
        AtomicLong now = new AtomicLong(1_000);
        DoorAuth.Verifier v = DoorKeys.fetching(() -> { fetched.add(now.get()); return DoorKeys.encode(k.pair.getPublic()); }, now::get);
        String sig = k.signer().sign("m");
        assertTrue(v.verify("m", sig));
        now.addAndGet(120_000);
        assertTrue(v.verify("m", sig));
        assertEquals(1, fetched.size());
    }

    @Test void 맞지_않으면_1분에_한_번까지_다시_받아_키가_바뀐_것을_따라간다() throws Exception {
        // 앱 데이터를 지우면 Keystore 키가 새로 생긴다: 상주는 다시 받아 새 키로 확인한다
        TestDoorKeys old = TestDoorKeys.make(), fresh = TestDoorKeys.make();
        TestDoorKeys[] serving = {old};
        int[] fetches = {0};
        AtomicLong now = new AtomicLong(0);
        DoorAuth.Verifier v = DoorKeys.fetching(() -> { fetches[0]++; return DoorKeys.encode(serving[0].pair.getPublic()); }, now::get);
        assertTrue(v.verify("m", old.signer().sign("m")));
        serving[0] = fresh;
        now.addAndGet(DoorKeys.REFETCH_MS - 1);
        assertFalse(v.verify("m", fresh.signer().sign("m")), "1분이 안 됐다: 다시 받지 않는다");
        assertEquals(1, fetches[0]);
        now.addAndGet(1);
        assertTrue(v.verify("m", fresh.signer().sign("m")), "1분이 지났다: 다시 받아 새 키로");
        assertEquals(2, fetches[0]);
        assertFalse(v.verify("m", TestDoorKeys.make().signer().sign("m")), "낯선 키가 잇달아도 content 를 또 띄우지 않는다");
        assertEquals(2, fetches[0]);
    }

    @Test void 공개_키를_받지_못하면_모두_거절한다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        DoorAuth.Verifier v = DoorKeys.fetching(() -> null, () -> 0L);
        assertFalse(v.verify("m", k.signer().sign("m")));
    }

    @Test void 서명하는_글에는_문의_이름_두_nonce_포트가_든다() {
        assertEquals("worker|c|aa|bb|40000", DoorAuth.proofText("worker", "aa", "bb", 40000));
        assertFalse(DoorAuth.proofText("", "aa", "bb", 1).equals(DoorAuth.proofText("", "bb", "aa", 1)), "nonce 차례가 바뀌면 다른 글");
    }

    // ================= DoorKeyProvider: 공개 키 말고는 답하지 않는다 =================
    @Test void Provider_는_key_method_하나만_인자_없이_받는다() {
        assertTrue(DoorKeyProvider.answers("key", null));
        assertFalse(DoorKeyProvider.answers("key", "x"), "인자가 있으면 거절");
        assertFalse(DoorKeyProvider.answers("sign", null));
        assertFalse(DoorKeyProvider.answers("KEY", null));
        assertFalse(DoorKeyProvider.answers(null, null));
    }

    @Test void Provider_의_다른_입구는_모두_비어_있다() throws Exception {
        String src = Files.readString(Path.of("src/main/java/io/github/gjaku1031/pocketop/connectrace/DoorKeyProvider.java"));
        for (String m : new String[]{"query", "getType", "insert", "delete", "update"}) {
            java.util.regex.Matcher x = java.util.regex.Pattern.compile("@Override public \\w+ " + m + "\\([^)]*\\) (\\{[^}]*\\})").matcher(src);
            assertTrue(x.find(), m);
            assertTrue(x.group(1).equals("{ return null; }") || x.group(1).equals("{ return 0; }"), m + " → " + x.group(1));
        }
        assertFalse(src.contains("openFile"), "파일을 내주지 않는다");
        assertFalse(src.contains("bulkInsert") || src.contains("applyBatch"), "다른 입구를 열지 않는다");
    }

    @Test void 매니페스트의_Provider_는_exported_이고_권한을_넘겨주지_않는다() throws Exception {
        String m = Files.readString(Path.of("src/main/AndroidManifest.xml"));
        int at = m.indexOf("android:name=\".connectrace.DoorKeyProvider\"");
        assertTrue(at > 0, "매니페스트에 있다");
        String p = m.substring(m.lastIndexOf("<provider", at), m.indexOf("/>", at));
        assertTrue(p.contains("android:authorities=\"${applicationId}" + DoorKeys.AUTHORITY_TAIL + "\""), p);
        assertTrue(p.contains("android:exported=\"true\""), "셸 uid 의 상주가 부른다");
        assertTrue(p.contains("android:grantUriPermissions=\"false\""), p);
        assertFalse(p.contains("android:process"), "앱 프로세스 안: Keystore 키가 같은 프로세스의 것");
    }

    // ================= 상주의 제 키 (리뷰 R2) =================
    @Test void 공개_키_파일은_포트_파일_옆() {
        assertEquals("/data/local/tmp/pocketop-worker.pub", DoorKeys.pubFile("/data/local/tmp/pocketop-worker.port"));
    }

    @Test void 상주가_만든_키의_증명만_앱이_믿고_상주가_다시_뜨면_옛_증명은_맞지_않는다(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        String port = dir.resolve("pocketop-x.port").toString();
        DoorAuth.Signer first = DoorKeys.selfKey(port);
        DoorAuth.Verifier app = DoorKeys.residentKey(DoorKeys.pubFile(port));
        String proof = first.sign("worker|s|aa|40000");
        assertTrue(app.verify("worker|s|aa|40000", proof));
        assertEquals("rw-r--r--", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(Path.of(DoorKeys.pubFile(port)))));
        DoorAuth.Signer second = DoorKeys.selfKey(port);
        assertFalse(app.verify("worker|s|aa|40000", proof), "상주가 다시 떠 키가 바뀌었다: 죽은 상주의 증명(엿본 것)은 맞지 않는다");
        assertTrue(app.verify("worker|s|aa|40000", second.sign("worker|s|aa|40000")));
        assertFalse(app.verify("worker|s|aa|40000", TestDoorKeys.make().signer().sign("worker|s|aa|40000")), "앱의 키(같은 uid 가 쓸 수 있는 것)로도 문인 척하지 못한다");
        Files.delete(Path.of(DoorKeys.pubFile(port)));
        assertFalse(app.verify("worker|s|aa|40000", second.sign("worker|s|aa|40000")), "공개 키 파일이 없으면 믿지 않는다");
    }
}
