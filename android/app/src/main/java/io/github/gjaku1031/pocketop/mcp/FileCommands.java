package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.command.Grade;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 파일을 주고받는 설정 명령 (#301 기능 표 "설정 내보내기·가져오기", "글꼴·테마 파일 가져오기 → MCP (게스트 경로 인자, SAF 없앰)").
 * 파일은 게스트 경로로 받는다 ({@link GuestPath}): 게스트의 Claude 가 만든·받은 파일을 그대로 쓴다. 폰 저장소는 /sdcard.
 * 글꼴과 색 테마는 설정 화면에서 사람이 고른 파일({@link Call#picked})로도 받는다 (#31, ADR-0035 결정 9).
 */
public final class FileCommands {
    /** 글꼴·설정 파일의 상한 */
    static final int MAX_FONT = 32 << 20, MAX_TEXT = 4 << 20;

    /** 게스트 파일과 Pocketop 의 설정 저장소 */
    public interface Port {
        /** 게스트 경로의 파일을 읽는다 (max 를 넘으면 ShownFailure) */
        byte[] read(String guestPath, int max) throws IOException;
        /** 사람이 시스템 파일 창에서 고른 파일을 읽는다 (max 를 넘으면 ShownFailure) */
        byte[] readPicked(String picked, int max) throws IOException;
        /** 고른 파일의 보일 이름 */
        String pickedName(String picked);
        void write(String guestPath, byte[] data) throws IOException;
        /** Pocketop·문라이트 설정을 파일 글로 */
        String exportSettings();
        /**
         * 설정 파일 글을 살펴 저장소를 바꾼다. Pocketop 설정 파일이 아니면 IOException
         * @param text 파일 글
         * @param keepLocked 명령으로 바뀌지 않는 열쇠(settings.CommandLocked: 개발자 옵션·무선 디버깅 쓰기)는 파일과 상관없이 지금 값을 둔다 (화면 밖에서 부름)
         * @return 한 일 한 줄 (버린 키 포함)
         */
        String importSettings(String text, boolean keepLocked) throws IOException;
        /** Pocketop 을 내렸다 다시 띄운다 (돌아오지 않는다) */
        void restartPocketop();
        /** 글꼴 파일(ttf·otf)을 터미널 글꼴로 넣고 그 글꼴로 바꾼다. 읽을 수 없는 글꼴이면 IOException */
        void installFont(byte[] font) throws IOException;
        /** 색 테마 글(ghostty·kitty 테마 파일)을 가져와 그 테마로 바꾼다. 돌려주는 값: 테마 이름. 읽지 못하면 IOException */
        String addTheme(String name, String text) throws IOException;
    }

    private FileCommands() { }

    public static void add(Commands cs, Port port, Jobs jobs) {
        cs.add(Command.of("settings_export", Texts.get(R.string.file_settings_export_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.file_settings_export_desc))
                .str("path", Texts.get(R.string.file_settings_export_arg))
                .body(call -> {
                    byte[] b = port.exportSettings().getBytes(StandardCharsets.UTF_8);
                    port.write(call.str("path"), b);
                    return Reply.ok(Texts.get(R.string.file_settings_exported, call.str("path"), b.length));
                }));
        cs.add(Command.of("settings_import", Texts.get(R.string.file_settings_import_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.file_settings_import_desc))
                .str("path", Texts.get(R.string.file_settings_import_arg))
                .scheduled()
                .body(call -> {
                    // 파일은 예약 전에 읽어 본다: 못 읽는 파일이면 바로 알린다
                    String text = new String(port.read(call.str("path"), MAX_TEXT), StandardCharsets.UTF_8);
                    boolean keepLocked = !call.byHand();
                    return jobs.schedule(Texts.get(R.string.file_settings_import_title), job -> {
                        String did = port.importSettings(text, keepLocked);
                        job.done(Texts.get(R.string.file_restarted, did));
                        port.restartPocketop();
                        return null;
                    });
                }));
        cs.add(Command.of("font_import", Texts.get(R.string.file_font_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.file_font_desc))
                .optStr("path", Texts.get(R.string.file_font_arg))
                .body(call -> {
                    port.installFont(read(call, port, MAX_FONT));
                    return Reply.ok(Texts.get(R.string.file_font_done, name(call, port)));
                }));
        cs.add(Command.of("theme_import", Texts.get(R.string.file_theme_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.file_theme_desc))
                .optStr("path", Texts.get(R.string.file_theme_arg))
                .optStr("name", Texts.get(R.string.file_theme_arg_name))
                .body(call -> {
                    String text = new String(read(call, port, MAX_TEXT), StandardCharsets.UTF_8);
                    return Reply.ok(Texts.get(R.string.file_theme_done, port.addTheme(call.str("name"), text)));
                }));
    }

    /** 고른 파일이나 path 의 파일. 둘 다 없으면 {@link Call.BadArgs} */
    private static byte[] read(Call call, Port port, int max) throws IOException {
        if (call.picked() != null) return port.readPicked(call.picked(), max);
        if (call.str("path").isEmpty()) throw new Call.BadArgs(Texts.get(R.string.cmd_missing, call.command.usage(), "path"));
        return port.read(call.str("path"), max);
    }

    private static String name(Call call, Port port) { return call.picked() != null ? port.pickedName(call.picked()) : call.str("path"); }
}
