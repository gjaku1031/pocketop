package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 파일을 주고받는 설정 명령: 설정 내보내기·가져오기.
 * 파일은 게스트 경로로 받는다 ({@link GuestPath}): 게스트의 프로그램이 만든·받은 파일을 그대로 쓴다. 폰 저장소는 /sdcard.
 * 글꼴·색 테마 파일 가져오기는 0.6.0 에서 없앴다 (결정 114: 들어 있는 것 가운데 고른다).
 */
public final class FileCommands {
    /** 설정 파일의 상한 */
    static final int MAX_TEXT = 4 << 20;

    /** 게스트 파일과 Pocketop 의 설정 저장소 */
    public interface Port {
        /**
         * 게스트 경로의 파일을 읽는다.
         *
         * @param guestPath 우분투 안의 경로 ({@link GuestPath})
         * @param max       읽을 상한 (바이트). 넘으면 ShownFailure
         * @return 파일 내용
         * @throws IOException 읽지 못했다
         */
        byte[] read(String guestPath, int max) throws IOException;
        /**
         * 게스트 경로에 파일을 쓴다 (있으면 덮는다).
         *
         * @param guestPath 우분투 안의 경로 ({@link GuestPath})
         * @param data      쓸 내용
         * @throws IOException 쓰지 못했다
         */
        void write(String guestPath, byte[] data) throws IOException;
        /**
         * Pocketop·문라이트 설정을 파일 글로.
         *
         * @return 설정 파일 글 (JSON)
         */
        String exportSettings();
        /**
         * 설정 파일 글을 살펴 저장소를 바꾼다.
         * @param text 파일 글
         * @param keepLocked 명령으로 바뀌지 않는 열쇠(settings.CommandLocked: 개발자 옵션·무선 디버깅 쓰기)는 파일과 상관없이 지금 값을 둔다 (화면 밖에서 부름)
         * @return 한 일 한 줄 (버린 키 포함)을 읽는 쪽의 언어로 꺼내는 것
         * @throws IOException Pocketop 설정 파일이 아니다
         */
        java.util.function.Supplier<String> importSettings(String text, boolean keepLocked) throws IOException;
        /** Pocketop 을 내렸다 다시 띄운다 (돌아오지 않는다) */
        void restartPocketop();
    }

    private FileCommands() { }

    /**
     * 설정 내보내기·가져오기 명령을 넣는다.
     *
     * @param cs   넣을 명령 코어
     * @param port 게스트 파일과 설정 저장소
     * @param jobs 예약한 일 (가져오기는 Pocketop 을 다시 띄우므로 예약한다)
     */
    public static void add(Commands cs, Port port, Jobs jobs) {
        cs.add(Command.of("settings_export", Texts.get(R.string.file_settings_export_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.file_settings_export_desc))
                .path("path", Texts.get(R.string.file_settings_export_arg))
                .body(call -> {
                    byte[] b = port.exportSettings().getBytes(StandardCharsets.UTF_8);
                    port.write(call.str("path"), b);
                    return Reply.ok(Texts.get(R.string.file_settings_exported, call.str("path"), b.length));
                }));
        cs.add(Command.of("settings_import", Texts.get(R.string.file_settings_import_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.file_settings_import_desc))
                .path("path", Texts.get(R.string.file_settings_import_arg))
                .scheduled()
                .body(call -> {
                    // 파일은 예약 전에 읽어 본다: 못 읽는 파일이면 바로 알린다
                    String text = new String(port.read(call.str("path"), MAX_TEXT), StandardCharsets.UTF_8);
                    boolean keepLocked = !call.byHand();
                    return jobs.schedule(() -> Texts.get(R.string.file_settings_import_title), job -> {
                        java.util.function.Supplier<String> did = port.importSettings(text, keepLocked);
                        job.done(() -> Texts.get(R.string.file_restarted, did.get()));
                        port.restartPocketop();
                        return null;
                    });
                }));
    }
}
