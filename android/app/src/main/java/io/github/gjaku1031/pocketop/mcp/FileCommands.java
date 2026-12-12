package io.github.gjaku1031.pocketop.mcp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 파일을 주고받는 설정 명령 (#301 기능 표 "설정 내보내기·가져오기", "글꼴·테마 파일 가져오기 → MCP (게스트 경로 인자, SAF 없앰)").
 * 파일은 게스트 경로로 받는다 ({@link GuestPath}): 게스트의 Claude 가 만든·받은 파일을 그대로 쓴다. 폰 저장소는 /sdcard.
 */
public final class FileCommands {
    /** 글꼴·설정 파일의 상한 */
    static final int MAX_FONT = 32 << 20, MAX_TEXT = 4 << 20;

    /** 게스트 파일과 Deck 의 설정 저장소 */
    public interface Port {
        /** 게스트 경로의 파일을 읽는다 (max 를 넘으면 ShownFailure) */
        byte[] read(String guestPath, int max) throws IOException;
        void write(String guestPath, byte[] data) throws IOException;
        /** Deck·문라이트 설정을 파일 글로 */
        String exportSettings();
        /** 설정 파일 글을 살펴 저장소를 바꾼다. 돌려주는 값: 한 일 한 줄 (버린 키 포함). Deck 설정 파일이 아니면 IOException */
        String importSettings(String text) throws IOException;
        /** Deck 을 내렸다 다시 띄운다 (돌아오지 않는다) */
        void restartDeck();
        /** 글꼴 파일(ttf·otf)을 터미널 글꼴로 넣고 그 글꼴로 바꾼다. 읽을 수 없는 글꼴이면 IOException */
        void installFont(byte[] font) throws IOException;
        /** 색 테마 글(ghostty·kitty 테마 파일)을 가져와 그 테마로 바꾼다. 돌려주는 값: 테마 이름. 읽지 못하면 IOException */
        String addTheme(String name, String text) throws IOException;
    }

    private FileCommands() { }

    public static void add(Commands cs, Port port, Jobs jobs) {
        cs.add(Command.of("settings_export", "설정 내보내기")
                .desc("Pocketop 설정과 문라이트 설정(화질·페어링한 PC 기록)을 JSON 파일 하나로 쓴다 (토큰·ssh 키는 담지 않는다). path 는 게스트 경로 (폰 저장소는 /sdcard/…).")
                .str("path", "쓸 파일의 게스트 경로 (예: ~/deck-settings.json)")
                .body(call -> {
                    byte[] b = port.exportSettings().getBytes(StandardCharsets.UTF_8);
                    port.write(call.str("path"), b);
                    return Reply.ok("설정을 내보냈어요: " + call.str("path") + " (" + b.length + " 바이트)");
                }));
        cs.add(Command.of("settings_import", "설정 가져오기")
                .desc("settings_export 로 만든 파일에서 설정을 가져온다: 지금 설정을 파일의 것으로 바꾸고 Pocketop 을 다시 띄운다 (터미널·ssh 연결이 끊긴다). "
                        + "이 Pocketop 이 읽을 수 없는 값은 버리고 알린다.")
                .str("path", "읽을 파일의 게스트 경로")
                .scheduled()
                .body(call -> {
                    // 파일은 예약 전에 읽어 본다: 못 읽는 파일이면 바로 알린다
                    String text = new String(port.read(call.str("path"), MAX_TEXT), StandardCharsets.UTF_8);
                    return jobs.schedule("설정 가져오기", job -> {
                        String did = port.importSettings(text);
                        job.done(did + " Pocketop 을 다시 띄웠어요");
                        port.restartDeck();
                        return null;
                    });
                }));
        cs.add(Command.of("font_import", "터미널 글꼴 가져오기")
                .desc("글꼴 파일(ttf·otf)을 터미널 글꼴로 가져와 바로 그 글꼴로 바꾼다 (설정 termFont = file). 고정폭 글꼴이어야 글자가 맞는다.")
                .str("path", "글꼴 파일의 게스트 경로")
                .body(call -> {
                    port.installFont(port.read(call.str("path"), MAX_FONT));
                    return Reply.ok("터미널 글꼴을 " + call.str("path") + " 로 바꿨어요 (되돌리기: settings_reset termFont)");
                }));
        cs.add(Command.of("theme_import", "터미널 색 테마 가져오기")
                .desc("ghostty·kitty 색 테마 파일(background·foreground 가 있는 글)을 가져와 바로 그 테마로 바꾼다. 고르기는 settings_set termTheme <이름>.")
                .str("path", "테마 파일의 게스트 경로")
                .optStr("name", "테마 이름 (비우면 '가져온 테마 N')")
                .body(call -> {
                    String text = new String(port.read(call.str("path"), MAX_TEXT), StandardCharsets.UTF_8);
                    return Reply.ok("색 테마를 가져와 바꿨어요: " + port.addTheme(call.str("name"), text));
                }));
    }
}
