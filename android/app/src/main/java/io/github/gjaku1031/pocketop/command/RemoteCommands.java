package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.remote.RemoteTunnel;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 명령 {@code remote open|close|status} (docs/REMOTE.md). 선언과 인자 읽기만 여기 있고 통로는 기능 패키지 {@code remote} 의 {@link RemoteTunnel} 이 연다.
 * <ul>
 * <li>{@code remote open <Host> [분]}: 밖에서 폰에 닿는 문을 여는 일이라 개발자 옵션 + 폰 허용. 통로로 들어온 부름은 열지 못한다
 *     (서버가 통로를 다른 서버로 옮기거나 늘리지 못하게).</li>
 * <li>{@code remote close}·{@code remote status}: 늘. 닫기는 문을 좁히는 일이라 누구나 한다 (통로로 온 서버도).</li>
 * </ul>
 */
public final class RemoteCommands {
    private RemoteCommands() { }

    /**
     * @param cs     명령 코어
     * @param tunnel 원격 통로 (앱에 하나). 문서를 만들 때는 null
     */
    public static void add(Commands cs, RemoteTunnel tunnel) {
        cs.add(Command.of("remote_open", Texts.get(R.string.remote_open_title)).dangerous()
                .desc(Texts.get(R.string.remote_open_desc, RemoteTunnel.DEFAULT_MINUTES, RemoteTunnel.MAX_MINUTES))
                .str("host", Texts.get(R.string.remote_arg_host))
                .optInt("minutes", Texts.get(R.string.remote_arg_minutes, RemoteTunnel.DEFAULT_MINUTES, RemoteTunnel.MIN_MINUTES, RemoteTunnel.MAX_MINUTES))
                .check(call -> {
                    if (call.entrance() == Entrance.REMOTE) return Texts.get(R.string.remote_not_from_remote);
                    if (!RemoteTunnel.validHost(call.str("host"))) return Texts.get(R.string.remote_bad_host, call.str("host"));
                    int m = call.integer("minutes", RemoteTunnel.DEFAULT_MINUTES);
                    if (m < RemoteTunnel.MIN_MINUTES || m > RemoteTunnel.MAX_MINUTES) return Texts.get(R.string.remote_bad_minutes, RemoteTunnel.MIN_MINUTES, RemoteTunnel.MAX_MINUTES);
                    return null;
                })
                .warn(call -> Texts.get(R.string.remote_open_warn, call.str("host"), call.integer("minutes", RemoteTunnel.DEFAULT_MINUTES)))
                .body(call -> {
                    call.progress(Texts.get(R.string.remote_opening, call.str("host")));
                    // 열지 못하면 ShownFailure: 그 글(호스트 키를 모름, 로그인 거절 등)이 답에 간다
                    return Reply.ok(tunnel.open(call.str("host"), call.integer("minutes", RemoteTunnel.DEFAULT_MINUTES)));
                }));
        cs.add(Command.of("remote_close", Texts.get(R.string.remote_close_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.remote_close_desc))
                .body(call -> Reply.ok(tunnel.close())));
        cs.add(Command.of("remote_status", Texts.get(R.string.remote_status_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.remote_status_desc))
                .body(call -> Reply.ok(tunnel.status())));
    }
}
