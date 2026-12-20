package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.door.DoorKeys;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

/** 상주에게 공개 키를 내주는 Provider (ADR-0074): 매니페스트의 진입점이라 connectrace 에 남는다. 키와 서명은 {@code door.DoorKeysTest} */
class DoorKeyProviderTest {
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
}
