package io.github.gjaku1031.pocketop.screen.phone;

import android.content.Context;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDark;
import io.github.gjaku1031.pocketop.phonescreen.PhoneDarkFeed;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;

/** 폰 화면 끄기의 상태와 까닭을 화면·명령의 글로, 그리고 타일의 뒤집기 */
public final class PhoneDarkWords {
    private PhoneDarkWords() { }

    /**
     * 지금 상태. 패널을 끈 것인지 어둡게만 한 것인지도 말한다.
     *
     * @param d 폰 화면 끄기
     * @return 부르는 쪽 언어의 한 줄
     */
    public static String state(PhoneDark d) {
        switch (d.mode()) {
            case OFF: return Texts.get(R.string.phone_dark_off);
            case DIM:
                if (d.dimWhy() == null) return Texts.get(R.string.phone_dark_dim);
                switch (d.dimWhy()) {
                    case UNREACHED: return Texts.get(R.string.phone_dark_dim_no_shell);
                    case USB_OFF: return Texts.get(R.string.phone_dark_dim_usb_off);
                    case USB_UNKNOWN: return Texts.get(R.string.phone_dark_dim_usb_unknown);
                    case CALLS_UNKNOWN: return Texts.get(R.string.phone_dark_dim_calls);
                    default: return Texts.get(R.string.phone_dark_dim_failed);
                }
            default: return Texts.get(d.unconfirmed() ? R.string.phone_dark_unconfirmed : d.turningOn() ? R.string.phone_dark_turning_on : R.string.phone_dark_on);
        }
    }

    /**
     * 끄지 않는 까닭.
     *
     * @param no 까닭, 껐으면 null
     * @return 부르는 쪽 언어의 한 줄, 껐으면 null
     */
    public static String no(PhoneDark.No no) {
        if (no == null) return null;
        switch (no) {
            case NO_MONITOR: return Texts.get(R.string.phone_dark_no_monitor);
            case SETTLING: return Texts.get(R.string.phone_dark_settling);
            case PHONE_IS_MONITOR: return Texts.get(R.string.phone_dark_phone_is_monitor);
            case CALL: return Texts.get(R.string.phone_dark_call);
            case ASKING: return Texts.get(R.string.phone_dark_asking);
            default: return Texts.get(R.string.phone_dark_not_in_front);
        }
    }

    /**
     * 타일의 작은 글.
     *
     * @param c 아무 Context
     * @return 폰 화면이 켜져 있으면 null
     */
    static String tile(Context c) {
        PhoneDark d = PhoneDarkFeed.of(c).dark();
        return d.mode() == PhoneDark.Mode.LIT ? null : state(d);
    }

    /**
     * 명령의 상태 글: 지금 상태와 저절로 끄기의 설정.
     *
     * @param c 아무 Context
     * @return 부르는 쪽 언어의 두 줄
     */
    public static String status(Context c) {
        int minutes = new PocketopSettings(c).phoneScreenOffMinutes();
        return Texts.get(R.string.cmd_phone_screen_now, state(PhoneDarkFeed.of(c).dark()),
                Texts.get(minutes == 0 ? R.string.setting_off : minutes == 1 ? R.string.setting_minute_1 : R.string.setting_minute_5));
    }

    /**
     * 타일: 켜져 있으면 끄고, 아니면 켠다 (메인 스레드).
     *
     * @param c 아무 Context
     * @return 끄지 않은 까닭의 글, 했으면 null
     */
    static String flip(Context c) {
        PhoneDark d = PhoneDarkFeed.of(c).dark();
        if (d.mode() == PhoneDark.Mode.LIT) return no(d.off());
        d.light(PhoneDark.Why.COMMAND);
        return null;
    }
}
