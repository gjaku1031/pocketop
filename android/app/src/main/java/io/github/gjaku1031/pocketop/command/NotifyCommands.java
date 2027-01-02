package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.favourite.Favourite;
import io.github.gjaku1031.pocketop.notify.Notifier;
import io.github.gjaku1031.pocketop.notify.Picture;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 명령 {@code notify}: 폰 알림 하나 (결정 111). 등급은 늘이다: 어떤 스크립트든 개발자 옵션 없이 폰으로 알린다.
 * 선언과 인자 읽기만 여기 있고, 다듬기·쏟아짐 막기·띄우기는 기능 패키지 {@code notify} 가 한다.
 */
public final class NotifyCommands {
    private NotifyCommands() { }

    /**
     * 알림 보내기 명령({@code notify})을 넣는다.
     *
     * @param cs       명령 코어
     * @param notifier 알림 기능 (앱에 하나)
     */
    public static void add(Commands cs, Notifier notifier) {
        cs.add(Command.of("notify", Texts.get(R.string.notify_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.notify_desc, Notifier.TITLE, Notifier.TEXT))
                .str("title", Texts.get(R.string.notify_arg_title))
                .optStr("text", Texts.get(R.string.notify_arg_text))
                .optNamed("group", Texts.get(R.string.notify_arg_group, Notifier.GROUP))
                .optNamed("icon", Texts.get(R.string.notify_arg_icon, Picture.MAX_BYTES >> 10, Picture.MAX_SIDE))
                .optNamed("tap", Texts.get(R.string.notify_arg_tap, Favourite.MAX_COMMAND))
                .body(call -> {
                    // 서버는 폰의 우분투에서 명령을 돌릴 수 없다: 사람이 누르게 해서도 안 된다 (docs/REMOTE.md "셸과 파일은 주지 않는다")
                    if (call.has("tap") && call.entrance() == Entrance.REMOTE) return Reply.fail(Texts.get(R.string.notify_tap_not_from_server), Exit.NOT_FROM_SERVER);
                    Notifier.Result r;
                    // 서버에서 온 알림은 Pocketop 의 알림처럼 보이지 않게 앞에 서버 이름을 붙인다 (리뷰 R4). 빈 제목은 그대로 거절되게 둔다
                    String title = call.server() == null || call.str("title").isEmpty() ? call.str("title") : Texts.onPhone(() -> Texts.get(R.string.remote_notify_from, call.server(), call.str("title")));
                    try {
                        r = notifier.post(title, call.has("text") ? call.str("text") : null, call.has("group") ? call.str("group") : null, call.has("icon") ? call.str("icon") : null,
                                call.has("tap") ? call.str("tap") : null);
                    } catch (Notifier.BadInput e) {
                        if (e.field.equals("icon")) throw new Call.BadArgs(Texts.get(R.string.notify_bad_icon, Picture.MAX_BYTES >> 10, Picture.MAX_SIDE));
                        if (e.field.equals("tap")) throw new Call.BadArgs(Texts.get(R.string.notify_bad_tap, Favourite.MAX_COMMAND));
                        throw new Call.BadArgs(Texts.get(e.field.equals("group") ? R.string.notify_bad_group : R.string.notify_title_empty, Notifier.GROUP));
                    }
                    switch (r.outcome()) {
                        case SHOWN: return Reply.ok(Texts.get(R.string.notify_shown));
                        case FOLDED: return Reply.ok(Texts.get(R.string.notify_folded_reply, r.count()));
                        case OFF: return Reply.ok(Texts.get(R.string.notify_off));
                        default: return Reply.fail(Texts.get(R.string.notify_too_often, r.count()), Exit.TOO_OFTEN);
                    }
                }));
    }
}
