package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.remote.RemoteTunnel;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 명령 {@code remote open|close|status} (docs/REMOTE.md). 선언과 인자 읽기만 여기 있고 통로는 기능 패키지 {@code remote} 의 {@link RemoteTunnel} 이 연다.
 * <ul>
 * <li>{@code remote open <Host> [분]}: 밖에서 폰에 닿는 문을 여는 일이라 개발자 옵션 + 폰 허용. 분을 주지 않으면 닫을 때까지 (폰 알림이 늘 보인다). 통로로 들어온 부름은 열지 못한다
 *     (서버가 통로를 다른 서버로 옮기거나 늘리지 못하게).</li>
 * <li>{@code remote close}·{@code remote status}: 늘. 닫기는 문을 좁히는 일이라 누구나 한다 (통로로 온 서버도).</li>
 * </ul>
 */
public final class RemoteCommands {
    /** check 가 읽은 닿을 곳을 담는 안쪽 인자 (선언한 인자가 아니다: 명령줄로 받지 않는다) */
    static final String TO = "destination";

    private RemoteCommands() { }

    /**
     * 원격 통로 명령(열기·닫기·상태)을 넣는다.
     *
     * @param cs     명령 코어
     * @param tunnel 원격 통로 (앱에 하나). 문서를 만들 때는 null
     */
    public static void add(Commands cs, RemoteTunnel tunnel) {
        // 통로로 온 부름은 통로를 열지 못한다 (서버 허용 표시 없음: 서버가 통로를 다른 서버로 옮기거나 늘리지 못하게)
        cs.add(Command.of("remote_open", Texts.get(R.string.remote_open_title)).dangerous()
                .desc(Texts.get(R.string.remote_open_desc, RemoteTunnel.MAX_MINUTES))
                .str("host", Texts.get(R.string.remote_arg_host))
                .optInt("minutes", Texts.get(R.string.remote_arg_minutes, RemoteTunnel.MIN_MINUTES, RemoteTunnel.MAX_MINUTES))
                .check(call -> {
                    if (!RemoteTunnel.validHost(call.str("host"))) return Texts.get(R.string.remote_bad_host, call.str("host"));
                    // 분은 줄 때만 한도다. 0 은 받지 않는다: 한도 없음은 분을 빼는 것 하나로
                    int m = call.integer("minutes", RemoteTunnel.NO_LIMIT);
                    if (call.has("minutes") && (m < RemoteTunnel.MIN_MINUTES || m > RemoteTunnel.MAX_MINUTES)) return Texts.get(R.string.remote_bad_minutes, RemoteTunnel.MIN_MINUTES, RemoteTunnel.MAX_MINUTES);
                    // 묻기 전에 실제로 닿을 곳을 읽는다: 통로 밖의 것이 설정된 Host 는 여기서 거절하고, 읽은 곳은 허용 창에 보인다
                    // 읽은 곳은 이 부름의 안쪽 인자로 둔다: 창(warn)과 몸통이 같은 값을 쓴다 (사람이 준 같은 이름의 값은 덮인다)
                    try { call.args.put(TO, tunnel.destination(call.str("host"))); }
                    catch (io.github.gjaku1031.pocketop.failure.ShownFailure e) { return io.github.gjaku1031.pocketop.failure.FailureText.text(e); }
                    return null;
                })
                // 허용 창: Host 이름만이 아니라 실제로 닿을 곳 (config 를 바꿔 다른 서버로 보내지 못하게, 리뷰 R1). 허용 뒤 열 때 같은 곳인지 다시 본다
                .warn(call -> {
                    int m = call.integer("minutes", RemoteTunnel.NO_LIMIT);
                    String how = m == RemoteTunnel.NO_LIMIT ? Texts.get(R.string.remote_open_until_closed) : Texts.get(R.string.remote_open_for_minutes, m);
                    return Texts.get(R.string.remote_open_warn, call.str("host"), how, Commands.shown(call.str(TO)));
                })
                .body(call -> {
                    call.progress(Texts.get(R.string.remote_opening, call.str("host")));
                    // 열지 못하면 ShownFailure: 그 글(호스트 키를 모름, 로그인 거절 등)이 답에 간다
                    return Reply.ok(tunnel.open(call.str("host"), call.integer("minutes", RemoteTunnel.NO_LIMIT), call.str(TO)));
                }));
        cs.add(Command.of("remote_close", Texts.get(R.string.remote_close_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.remote_close_desc))
                .body(call -> Reply.ok(tunnel.close())));
        cs.add(Command.of("remote_status", Texts.get(R.string.remote_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.remote_status_desc))
                .body(call -> Reply.ok(tunnel.status())));
    }
}
