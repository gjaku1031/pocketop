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
 * 폰에 글이나 비밀번호를 받는 창을 띄우는 자리가 모두 키보드를 폰에 돌려주는지. 새 자리가 생기면 여기서 떨어진다:
 * 글 칸이면 창을 띄우기 전에 {@code ShellInput.typing(칸)} 을 부르고, 목록에 더한다. 폰 화면 창 안의 칸(설정 검색)은 칸·창 포커스를 함께 보며 {@code typing(this, true/false)} 를 부르고, 앱 안의 키 갈래({@code InputCapture.phoneField})에도 알린다.
 */
class TypingPlacesTest {
    /** 글 칸과, 화면 잠금을 묻는 안드로이드의 창 */
    private static final Pattern FIELD = Pattern.compile("new (EditText|SearchView|AutoCompleteTextView|MultiAutoCompleteTextView)\\(|extends (EditText|SearchView|AutoCompleteTextView)\\b"
            + "|BiometricPrompt\\.Builder\\(|createConfirmDeviceCredentialIntent\\(");
    /** 놓으라는 말: 칸을 맡기거나, 뜰 때 부르거나 */
    private static final Pattern LETS_GO = Pattern.compile("ShellInput\\.of\\(\\w+\\)\\.typing\\((this, true|PhoneModal\\.this, phone|\\w+)\\)");
    /** 칸이 따로 뜨는 창(Dialog)에 있다: 그 창이 키를 바로 받아 앱 안의 키 갈래({@code KeyRoute})를 지나지 않는다 */
    private static final Pattern OWN_WINDOW = Pattern.compile("\\bDialog\\b|AlertDialog|BiometricPrompt|createConfirmDeviceCredentialIntent");
    /** 폰 화면 창 안의 칸이 앱 안의 키 갈래에도 알리는 말 ({@code InputCapture.phoneField}, {@code SettingsView.Listener#typing}) */
    private static final Pattern IN_WINDOW = Pattern.compile("listener\\.typing\\(\\w+\\)|\\.phoneField\\(");
    /** 스스로 글을 받는 뷰 (글 칸이 아닌 것) */
    private static final Pattern EDITOR = Pattern.compile("boolean onCheckIsTextEditor\\(");

    /** 그 꼴이 있는 파일 → 속 */
    private static Map<String, String> having(Pattern what, String end, String... roots) throws IOException {
        Map<String, String> found = new TreeMap<>();
        for (String root : roots)
            try (Stream<Path> all = Files.walk(Paths.get(root))) {
                for (Path p : (Iterable<Path>) all.filter(f -> f.toString().endsWith(end))::iterator) {
                    String text = Files.readString(p);
                    if (what.matcher(text).find()) found.put(p.getFileName().toString(), text);
                }
            }
        return found;
    }

    private static long count(Pattern p, String text) { return p.matcher(text).results().count(); }

    @Test void 글을_받는_자리는_모두_키보드를_놓는다() throws IOException {
        Map<String, String> found = having(FIELD, ".java", "src/main/java", "../moonlight/src/main/java");
        assertEquals(List.of("AndroidUnlock.java", "ColorPicker.java", "MoonlightPage.java", "PhoneModal.java", "SettingsView.java"), List.copyOf(found.keySet()));
        found.forEach((name, text) -> {
            assertEquals(count(FIELD, text), count(LETS_GO, text), name + ": 글을 받는 자리마다 한 번씩 놓아야 한다");
            // 비밀값 창은 notice.SecretStay 가 여닫힘을 맡는다 (SecretStayTest)
            if (text.contains("new SecretStay(")) assertTrue(text.contains("stay.opening()") && text.contains("stay.closed()"), name);
            if (text.contains(".typing(this, true)")) assertTrue(text.contains(".typing(this, false)"), name + " 이 닫힐 때 돌려주지 않는다");
            // 폰 화면 창 안의 칸은 셸 길만 놓아서는 안 된다: 바깥 키보드의 키가 KeyRoute 에서 데스크톱으로 간다
            if (!OWN_WINDOW.matcher(text).find()) assertTrue(IN_WINDOW.matcher(text).find(), name + ": 폰 화면 창 안의 글 칸이 InputCapture.phoneField 에 알리지 않는다");
        });
    }

    @Test void 레이아웃_파일에는_글_칸이_없다() throws IOException {
        assertEquals(Map.of(), having(Pattern.compile("<(EditText|SearchView|AutoCompleteTextView)\\b"), ".xml", "src/main/res"));
    }

    @Test void 스스로_글을_받는_뷰는_폰_터미널뿐이다() throws IOException {
        // 폰 터미널은 열려 있는 동안 입력 잡기가 놓는다 (InputCapture.phoneTerminal)
        assertEquals(List.of("PhoneTerminal.java"), List.copyOf(having(EDITOR, ".java", "src/main/java", "../moonlight/src/main/java").keySet()));
    }
}
