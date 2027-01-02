package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.CursorBlur;
import io.github.gjaku1031.pocketop.guest.CursorBlur.Cost;
import io.github.gjaku1031.pocketop.guest.CursorBlur.Now;
import io.github.gjaku1031.pocketop.guest.CursorBlur.Side;
import io.github.gjaku1031.pocketop.guest.CursorBlur.State;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.Locale;

/** 커서 모션 블러의 명령 {@code pocketop cursor-blur …}. 켜고 끄기는 {@code settings set cursorBlur on|off} */
public final class BlurCommands {
    private static final int SECONDS = 20, LEAST = 4, MOST = 300;

    /** 명령이 닿는 곳. 진짜는 {@link CursorBlur} */
    interface Port {
        /** @return 게스트의 지금 */
        Now now();
        /** @param seconds 잴 시간 (초). @return 잰 값. 잴 수 없으면 null */
        Cost measure(int seconds) throws IOException;
    }

    static final Port GUEST = new Port() {
        @Override public Now now() { return CursorBlur.now(); }
        @Override public Cost measure(int seconds) throws IOException { return CursorBlur.measure(seconds); }
    };

    private BlurCommands() { }

    static void add(Commands cs, Port port) {
        cs.add(Command.of("cursor_blur_status", Texts.get(R.string.cmd_cursor_blur_status_title)).grade(Grade.ALWAYS).cli("cursor-blur status")
                .desc(Texts.get(R.string.cmd_cursor_blur_status_desc))
                .body(call -> Reply.ok(text(port.now()))));
        cs.add(Command.of("cursor_blur_measure", Texts.get(R.string.cmd_cursor_blur_measure_title)).grade(Grade.DEVELOPER).cli("cursor-blur measure")
                .desc(Texts.get(R.string.cmd_cursor_blur_measure_desc))
                .optInt("seconds", Texts.get(R.string.cmd_cursor_blur_seconds_arg))
                .task()
                .body(call -> {
                    int s = Math.max(LEAST, Math.min(MOST, call.integer("seconds", SECONDS)));
                    call.progress(Texts.get(R.string.cursor_blur_move, s));
                    Cost c = port.measure(s);
                    if (c == null) return Reply.fail(text(port.now()));
                    return c.on().frames() == 0 || c.off().frames() == 0 ? Reply.fail(Texts.get(R.string.cursor_blur_no_frames)) : Reply.ok(text(c));
                }));
    }

    static String text(Now n) {
        switch (n.state()) {
            case ON: return Texts.get(R.string.cursor_blur_on);
            case OFF: return Texts.get(R.string.cursor_blur_off);
            case OUTDATED: return Texts.get(R.string.cursor_blur_outdated) + "\n" + Texts.get(R.string.cursor_blur_version, n.detail());
            case REFUSED: return Texts.get(R.string.cursor_blur_refused);
            case STOPPED: return Texts.get(R.string.cursor_blur_stopped);
            case CLOSED: return Texts.get(R.string.cursor_blur_closed);
            default: return Texts.get(R.string.cursor_blur_unknown);
        }
    }

    private static String text(Cost c) {
        Side on = c.on(), off = c.off();
        return Texts.get(R.string.cursor_blur_cpu, ms(on.cpu50()), ms(off.cpu50()), ms(on.cpu95()), ms(off.cpu95())) + "\n"
                + (c.gpuKnown() ? Texts.get(R.string.cursor_blur_gpu, ms(on.gpu50()), ms(off.gpu50()), ms(on.gpu95()), ms(off.gpu95())) : Texts.get(R.string.cursor_blur_no_gpu)) + "\n"
                + Texts.get(R.string.cursor_blur_late, on.late(), on.shown(), off.late(), off.shown());
    }

    private static String ms(int us) { return String.format(Locale.ROOT, "%.2f", us / 1000.0); }
}
