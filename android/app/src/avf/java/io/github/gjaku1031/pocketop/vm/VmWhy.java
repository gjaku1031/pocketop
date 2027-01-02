package io.github.gjaku1031.pocketop.vm;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;

/**
 * 가상 머신을 켜지 못했거나 꺼진 까닭. 프로세스를 넘어 폰의 화면(폰의 언어)과 터미널(영어)이 같이 보므로 글이 아니라 종류와 값으로 나른다.
 *
 * @param kind 종류
 * @param args 글에 끼울 값
 */
record VmWhy(Kind kind, String... args) {
    /** 종류와 그 글 */
    enum Kind {
        /** 이 폰의 안드로이드가 앱에게 우리 커널의 가상 머신을 허락하지 않는다 */
        UNSUPPORTED(R.string.vm_why_unsupported),
        /** 이 안드로이드 판에 쓸 것이 없거나 막혀 있다 (이름) */
        NO_API(R.string.vm_why_no_api),
        /** adb 로 주는 권한이 없다 */
        PERMISSION(R.string.vm_why_permission),
        /** 있어야 할 파일이 없다 (이름들) */
        MISSING(R.string.vm_why_missing),
        /** 우분투가 없거나 덜 깔렸다: 설치만 켤 수 있다 */
        UNFINISHED(R.string.vm_why_unfinished),
        /** 파일이 있으나 쓸 수 없는 꼴 (이름) */
        BROKEN(R.string.vm_why_broken),
        /** 바란 메모리가 범위 밖 (바란 것, 최소, 한도) */
        SIZE(R.string.vm_why_size),
        /** 폰의 저장 공간이 모자란다 (남은 것, 있어야 할 것) */
        STORAGE(R.string.vm_why_storage),
        /** 켜기에는 폰의 메모리가 모자란다 (남은 것, 모자란 것) */
        MEMORY(R.string.vm_why_memory),
        /** 앞 가상 머신이 디스크를 아직 쥐고 있다 */
        DISK_BUSY(R.string.vm_why_disk_busy),
        /** 앞 가상 머신이 디스크를 쥐고 있는지 알 길이 없다. 폰을 다시 켜면 풀린다 */
        DISK_UNSURE(R.string.vm_why_disk_unsure),
        /** 새 디스크를 만들지 못했다 */
        DISK_NEW(R.string.vm_why_disk_new),
        /** 더 새 앱이 쓰던 디스크다: 앱을 옛것으로 되돌렸다 */
        DISK_NEWER(R.string.vm_why_disk_newer),
        /** 이 앱이 더는 읽지 못하는 옛 디스크다 */
        DISK_OLDER(R.string.vm_why_disk_older),
        /** 지금 판의 Pocketop 이 이 폰에서 켜져 있다: 둘이 모니터와 키보드를 다툰다 */
        OTHER_APP(R.string.vm_why_other_app),
        /** 짧은 동안 되풀이해 갑자기 꺼졌다. 이번 한 번만 켜지 않는다 */
        CRASHING(R.string.vm_why_crashing),
        /** 우분투가 짧은 동안 되풀이해 다시 시작했다. 스스로는 다시 켜지 않고, 누가 켜면 켜진다 (분) */
        RESTARTING(R.string.vm_why_restarting),
        /** 앱을 업데이트하는 중이다: 설치하는 순간 앱의 프로세스가 모두 내려간다 */
        UPDATING(R.string.vm_why_updating),
        /** 안드로이드가 켜지 못했다 */
        START(R.string.vm_why_start),
        /** 부팅 한도 안에 우분투가 답하지 않았다 (분) */
        NO_ANSWER(R.string.vm_why_no_answer, true),
        /** 게스트의 커널이 죽었다 */
        PANIC(R.string.vm_why_panic, true),
        /** 도는 동안 폰의 메모리가 선 아래로 갔다 (남은 것) */
        LOW_MEMORY(R.string.vm_why_low_memory, true),
        /** 앱에 담아 둔 우분투의 메모리를 돌려줄 수 없게 됐다 ({@link SwapHost}) */
        SWAP_LOST(R.string.vm_why_swap_lost, true),
        /** 가상 머신이 붙잡은 메모리가 폰이 견디는 데까지 갔다 (MB) */
        PINNED(R.string.vm_why_pinned, true),
        /** 폰의 메모리를 지키는 검사가 잇달아 안 됐다: 보지 못한 채 돌면 폰이 멎을 수 있다 */
        BLIND(R.string.vm_why_blind, true),
        /** 까는 동안 허락받지 않은 모바일 데이터로 바뀌었다 */
        METERED(R.string.setup_metered),
        /** 끄라고 했으나 답이 없어 바로 껐다 (초) */
        FORCED(R.string.vm_why_forced, true),
        /** 끊었는데 멈춘 것을 보지 못했다. 아직 돌고 있을 수 있다 */
        STUCK(R.string.vm_why_stuck),
        /** 우분투가 스스로 껐다 */
        GUEST_OFF(R.string.vm_why_guest_off),
        /** 스스로 죽었다 (AOSP 의 멈춘 까닭 번호) */
        DIED(R.string.vm_why_died, true),
        /** 가상 머신을 쥔 프로세스가 죽었다 */
        ABRUPT(R.string.vm_why_abrupt, true),
        /** 우분투가 켜진 채 폰이 꺼졌다 */
        PHONE_OFF(R.string.vm_why_phone_off, true);

        final int text;
        /** 우분투가 제대로 꺼지지 못했다. 앱이 다시 떠도 남긴다 */
        final boolean cut;

        Kind(int text) { this(text, false); }

        Kind(int text, boolean cut) {
            this.text = text;
            this.cut = cut;
        }
    }

    /** 이 까닭으로 켜지 못했다 */
    static final class Refused extends IOException {
        final transient VmWhy why;

        Refused(VmWhy why, Throwable cause) {
            super(why.toString(), cause);
            this.why = why;
        }
    }

    /**
     * 값을 끼워 만든다.
     *
     * @param kind 종류
     * @param args 글에 끼울 값
     * @return 까닭
     */
    static VmWhy of(Kind kind, Object... args) {
        String[] s = new String[args.length];
        for (int i = 0; i < s.length; i++) s[i] = String.valueOf(args[i]);
        return new VmWhy(kind, s);
    }

    /** @return 이 까닭으로 켜지 못했다는 예외 */
    Refused refused() { return new Refused(this, null); }

    /** @return 모니터 안내와 폰이 할 말. 까닭을 더하면 여기서 정한다. 우분투 안에서 끈 것은 끈 사람이 아는 일이라 null */
    VmStage.Why notice() {
        return switch (kind) {
            case GUEST_OFF -> null;
            case OTHER_APP -> titled(R.string.notice_other_app, Texts.get(R.string.notice_other_app_hint), Texts.get(R.string.notice_other_app), R.string.home_desktop_failed);
            case MEMORY -> {
                int missing = Integer.parseInt(args[1]);
                yield titled(R.string.notice_no_room, Texts.get(R.string.notice_no_room_hint, missing), Texts.get(R.string.notice_no_room_phone, missing), R.string.home_desktop_no_room);
            }
            case LOW_MEMORY -> titled(R.string.notice_ran_out, Texts.get(R.string.notice_lost_hint) + "\n" + Texts.get(R.string.notice_quit_hint), Texts.get(R.string.notice_ran_out),
                    R.string.home_desktop_no_room);
            case STORAGE -> plain(R.string.vm_todo_storage, R.string.home_desktop_no_storage);
            case DISK_BUSY, STUCK -> plain(R.string.vm_todo_disk_busy, R.string.home_desktop_failed);
            case CRASHING, RESTARTING, FORCED, PHONE_OFF -> plain(R.string.notice_quit_hint, R.string.home_desktop_failed);
            case MISSING, BROKEN, SIZE, START, NO_ANSWER, PANIC, SWAP_LOST, PINNED, BLIND, DIED, ABRUPT -> plain(R.string.vm_todo_again, R.string.home_desktop_failed);
            // 할 일이 까닭의 글에 있거나 할 수 있는 일이 없다
            case UNSUPPORTED, NO_API, PERMISSION, UNFINISHED, DISK_UNSURE, DISK_NEW, DISK_NEWER, DISK_OLDER, UPDATING, METERED -> new VmStage.Why(null, text(), text(), R.string.home_desktop_failed);
        };
    }

    private static VmStage.Why titled(int title, String message, String phone, int tile) { return new VmStage.Why(Texts.get(title), message, phone, tile); }

    /** 까닭의 글 아래에 할 일 */
    private VmStage.Why plain(int todo, int tile) { return new VmStage.Why(null, text() + "\n" + Texts.get(todo), text(), tile); }

    /** @return 사람이 읽을 글. 부른 스레드의 언어 ({@link Texts#inTerminal}) */
    String text() { return Texts.get(kind.text, (Object[]) args); }

    @Override public String toString() { return kind + java.util.Arrays.toString(args); }
}
