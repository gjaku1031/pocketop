package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.extension.Extensions;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.function.Supplier;

/**
 * 확장을 보고, 깔고, 만든 것을 올리고, 지우는 명령 (#39·#185, 결정 36·68, ADR-0055·0064). 폰의 허용을 받아야 하는지는 {@link Extensions} 가 정하고 거기서 묻는다.
 * 사람이 고를 것(바뀐 파일을 되돌릴지)과 허용은 인자로 받지 않는다.
 */
public final class ExtensionCommands {
    /** 운영은 extension.AgentExtensions */
    public interface Port {
        /** 깔린 것과 목록. query 가 비어 있으면 모두 */
        String list(String query);

        /**
         * 목록의 확장을 깔거나 올린다. 끝날 때까지 돌아오지 않는다
         *
         * @param recommended 제작자가 권하는 것도 함께
         * @param asking      확인창을 띄울 때 불린다. 돌려준 것은 답이 온 뒤에 불린다
         */
        Extensions.Result install(String id, boolean recommended, Supplier<Runnable> asking);

        /**
         * 우분투의 폴더에 만들어 둔 확장을 깔거나, 고친 판으로 올린다. 늘 묻는다. 끝날 때까지 돌아오지 않는다
         *
         * @param folder 게스트의 절대 경로 ({@link GuestPath#guest})
         */
        Extensions.Result make(String folder, Supplier<Runnable> asking);

        /**
         * 지운다. 끝날 때까지 돌아오지 않는다
         *
         * @param dependents 이것이 꼭 있어야 하는 확장도 함께. false 인데 그런 것이 있으면 거절한다
         * @param purge      설정과 데이터도 지운다
         */
        Extensions.Result remove(String id, boolean dependents, boolean purge, Supplier<Runnable> asking);
    }

    private ExtensionCommands() { }

    public static void add(Commands cs, Port port) {
        cs.add(Command.of("extension_list", Texts.get(R.string.extension_list_title))
                .desc(Texts.get(R.string.extension_list_desc))
                .optStr("query", Texts.get(R.string.extension_query))
                .readOnly()
                .body(call -> Reply.ok(port.list(call.str("query")))));
        cs.add(Command.of("extension_install", Texts.get(R.string.extension_install_title))
                .desc(Texts.get(R.string.extension_install_desc))
                .str("id", Texts.get(R.string.extension_id))
                .optBool("recommended", Texts.get(R.string.extension_recommended))
                .asksItself().task()
                .body(call -> reply(port.install(call.str("id"), call.bool("recommended", true), () -> asking(call, call.str("id"))))));
        cs.add(Command.of("extension_make", Texts.get(R.string.extension_make_title))
                .desc(Texts.get(R.string.extension_make_desc))
                .str("path", Texts.get(R.string.extension_make_path))
                .asksItself().task()
                .body(call -> reply(port.make(GuestPath.guest("/home/" + LinuxRuntime.USER, call.str("path")), () -> asking(call, call.str("path"))))));
        cs.add(Command.of("extension_remove", Texts.get(R.string.extension_remove_title))
                .desc(Texts.get(R.string.extension_remove_desc))
                .str("id", Texts.get(R.string.extension_id))
                .optBool("dependents", Texts.get(R.string.extension_dependents))
                .optBool("purge", Texts.get(R.string.extension_purge))
                .asksItself().task()
                .body(call -> reply(port.remove(call.str("id"), call.bool("dependents", false), call.bool("purge", false), () -> asking(call, call.str("id"))))));
    }

    /** 폰의 답을 기다린다고 부른 쪽과 폰 머리줄에 알린다 */
    private static Runnable asking(Call call, String which) {
        String what = call.command.title + " " + which;
        call.progress(Texts.get(R.string.ask_waiting, what));
        Object waiting = McpStatus.beginWait(Texts.get(R.string.ask_wait_allow, what));
        return () -> McpStatus.endWait(waiting);
    }

    private static Reply reply(Extensions.Result r) {
        String text = r.lines().isEmpty() ? r.title() : r.title() + "\n" + String.join("\n", r.lines());
        return r.done() ? Reply.ok(text) : Reply.fail(text);
    }
}
