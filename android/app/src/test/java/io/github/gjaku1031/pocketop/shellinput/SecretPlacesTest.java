package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 비밀값을 받는 창을 띄우는 자리가 모두 키보드를 놓는지 (pocketop #155). 새 자리가 생기면 여기서 떨어진다: 뜨기 전에
 * {@code ShellInput.secret(this, true)}, 닫힐 때 {@code false} 를 부르고 목록에 더한다.
 */
class SecretPlacesTest {
    /** 가린 글 칸과, 화면 잠금을 묻는 안드로이드의 창 */
    private static final Pattern ASKS = Pattern.compile("VARIATION_(WEB_|VISIBLE_)?PASSWORD|PasswordTransformationMethod|BiometricPrompt\\.Builder|createConfirmDeviceCredentialIntent");

    @Test void 비밀값을_받는_자리는_모두_키보드를_놓는다() throws IOException {
        Map<String, String> found = new TreeMap<>();
        try (Stream<Path> all = Files.walk(Paths.get("src/main/java"))) {
            for (Path p : (Iterable<Path>) all.filter(f -> f.toString().endsWith(".java"))::iterator) {
                String text = Files.readString(p);
                if (ASKS.matcher(text).find()) found.put(p.getFileName().toString(), text);
            }
        }
        assertEquals(List.of("AndroidUnlock.java", "PhoneModal.java"), List.copyOf(found.keySet()));
        found.forEach((name, text) -> {
            assertTrue(text.contains("ShellInput.of(act).secret(this, true)"), name + " 이 뜰 때 놓지 않는다");
            assertTrue(text.contains("ShellInput.of(act).secret(this, false)"), name + " 이 닫힐 때 돌려주지 않는다");
        });
    }
}
