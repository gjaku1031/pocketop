package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 명령 {@code appimage open|list|remove} (ADR-0077): 우분투에서 AppImage 를 열고, 풀어 둔 것을 보고, 지운다.
 * 선언과 인자 읽기만 여기 있고 일은 게스트의 {@code pocketop-appimage} 가 한다 ({@code guest.GuestAppImages}).
 * <ul>
 * <li>{@code open} 은 프로그램을 바로 돌리지 않는다: 파일 관리자에서 연 것과 같은 창이 데스크탑에서 사람에게 묻는다. 그래서 폰 허용은 받지 않는다.</li>
 * <li>{@code remove} 는 메뉴 항목과 푼 것만 지운다. AppImage 를 다시 열면 되살아난다. 원래 파일이 없거나 바뀌었으면 유일한 사본을 지우는 것이라
 *     되돌릴 수 없는 일로 치고 폰 허용을 받는다 (ADR-0070).</li>
 * </ul>
 */
public final class AppImageCommands {
    /** 게스트의 스크립트를 돌리는 것. 운영은 {@code guest.GuestAppImages} */
    public interface Port {
        /**
         * 스크립트를 한 번 돌린다.
         *
         * @param args 스크립트의 낱말 ({@code ask <경로>}, {@code list}, {@code only-copy <id>}, {@code remove <id>})
         * @return 터미널에 보일 답
         * @throws Exception 하지 못함. 보일 이유는 {@code failure.ShownFailure}
         */
        String run(String... args) throws Exception;
    }

    private AppImageCommands() { }

    /**
     * AppImage 명령을 넣는다.
     *
     * @param cs   채울 명령 코어
     * @param port 게스트의 스크립트 (문서를 만들 때는 null)
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("appimage_open", Texts.get(R.string.cmd_appimage_open_title)).grade(Grade.DEVELOPER).takesScreen()
                .desc(Texts.get(R.string.cmd_appimage_open_desc))
                .path("path", Texts.get(R.string.cmd_appimage_open_path))
                .body(call -> Reply.ok(port.run("ask", GuestPath.guest("/home/" + LinuxRuntime.USER, call.str("path"))))));
        cs.add(Command.of("appimage_list", Texts.get(R.string.cmd_appimage_list_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_appimage_list_desc))
                .body(call -> Reply.ok(port.run("list"))));
        cs.add(Command.of("appimage_remove", Texts.get(R.string.cmd_appimage_remove_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_appimage_remove_desc))
                .str("id", Texts.get(R.string.cmd_appimage_remove_id))
                .asksWhen(call -> !port.run("only-copy", call.str("id")).isEmpty())
                .warn(call -> Texts.get(R.string.cmd_appimage_remove_ask, call.str("id")))
                .body(call -> Reply.ok(port.run("remove", call.str("id")))));
    }
}
