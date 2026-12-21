package io.github.gjaku1031.pocketop.panel;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.Locale;

/**
 * 폰 패널 지킴이의 규칙: 끄고, 지켜보다, 까닭이 하나라도 생기면 켜질 때까지 켠다. 패널이 꺼진 채 남는 것이 가장 나쁘므로 모르는 것은 모두 켜는 쪽이다.
 * <ul>
 * <li>끄기 전에 켤 길이 모두 있는지 본다: 읽을 입력 장치, 진동(전화·알람)의 상태, 앱, 모니터, 전원 상태를 확인할 글. 하나라도 없으면 끄지 않는다.</li>
 * <li>'꺼짐' 을 파일에 먼저 적고 끈다. 끄는 도중 이 프로세스가 죽어도 상주와 앱이 그 글을 보고 켠다.</li>
 * <li>켜졌다고 보는 것은 SurfaceFlinger 의 글이 켜짐일 때와, 안드로이드가 잠들어 있을 때(깨어나며 스스로 켠다)뿐이다.</li>
 * </ul>
 * 폰에 닿는 일은 {@link Phone} 뒤에 있다 (폰에서는 {@code PanelGuardMain}, 시험은 가짜).
 */
@NotShown("셸 프로세스의 상태 줄")
final class PanelGuard {
    /** 앱·모니터·안드로이드를 보는 사이 */
    static final long TICK_MS = 1_000;
    /** 살아 있다고 새로 적는 사이 */
    static final long BEAT_MS = 5_000;
    /** 안드로이드가 패널을 다시 켰는지 보는 때: 끈 직후와 그 뒤 */
    static final long LOOK_SOON_MS = 2_000, LOOK_MS = 30_000;
    /** 이보다 자주 다시 켜지면 다투지 않고 그만둔다 */
    static final int RELIT_MAX = 3;
    /** 전원 버튼을 누른 뒤 안드로이드가 잠들 때까지 */
    static final long SLEEP_SETTLE_MS = 1_500;
    /** 안드로이드를 깨운 뒤 깨어날 때까지 */
    static final long WAKE_SETTLE_MS = 1_000;
    /** 켜기가 안 됐을 때 다시 하기까지. 마지막 값을 되풀이한다 */
    private static final long[] AGAIN_MS = {300, 700, 1_500, 3_000, 10_000, 30_000};
    /** 전원이 바뀐 것이 글에 보일 때까지 다시 읽는 횟수와 사이 */
    private static final int LOOKS = 3;
    private static final long LOOK_AGAIN_MS = 200;

    /** 켜는 까닭 */
    enum Why {
        /** 앱이 켜 달라고 함 (명령, 타일, 전화, 확인 창) */
        ASKED,
        /** 상주가 죽음 */
        RESIDENT_GONE,
        /** 앱이 죽음 */
        APP_GONE,
        /** 모니터가 뽑힘 */
        MONITOR_GONE,
        /** 폰 화면을 두 번 두드림 */
        DOUBLE_TAP,
        /** 터치 칩이 깨우기 키를 냄 */
        WAKE_KEY,
        /** 볼륨 위아래를 같이 누름 */
        VOLUME_BOTH,
        /** 전원 버튼 */
        POWER_KEY,
        /** 읽던 입력 장치가 사라짐 */
        INPUT_LOST,
        /** 되풀이해 떤다: 전화나 알람 */
        RINGING,
        /** 안드로이드가 잠듦 */
        ASLEEP,
        /** 다른 것이 패널을 자꾸 다시 켬 */
        RELIT,
        /** 끄지 못함 */
        OFF_FAILED,
        /** 지키는 중의 오류 */
        BROKEN;

        String word() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }
    }

    /** 지킴이가 폰에 닿는 길. 던지는 예외는 모두 "모름" 이다 */
    interface Phone {
        /**
         * 켤 길을 준비한다.
         *
         * @return 준비하지 못한 까닭 (낱말 하나), 됐으면 null
         */
        String prepare();

        /**
         * 패널의 전원을 바꾼다 (짧은 프로세스).
         *
         * @param on 켠다
         */
        void power(boolean on);

        /** @return SurfaceFlinger 가 말하는 패널의 전원, 모르면 null */
        PanelDump.Mode mode();

        /** @return 안드로이드가 깨어 있다 */
        boolean awake();

        /** @return 앱 프로세스가 살아 있다 */
        boolean app();

        /** @return 외부 모니터가 붙어 있다 */
        boolean monitor();

        /**
         * 입력과 상주의 말을 기다린다.
         *
         * @param ms 기다릴 시간
         * @return 켤 까닭, 시간이 다 되면 null
         */
        Why await(long ms);

        /** 지금부터 두드림을 센다 */
        void arm();

        /** 안드로이드를 깨운다 */
        void wakeAndroid();

        /**
         * 상태 파일에 적는다.
         *
         * @param s 상태
         * @return 적었다
         */
        boolean note(PanelState s);

        /**
         * 상주에게 알린다.
         *
         * @param s 상태
         */
        void say(PanelState s);

        /** @return 지금 (부팅 뒤 ms) */
        long now();

        /**
         * 쉰다.
         *
         * @param ms 쉴 시간
         */
        void sleep(long ms);
    }

    private final Phone phone;

    PanelGuard(Phone phone) { this.phone = phone; }

    /**
     * 끄고 지키다 켠다. 켜졌을 때(또는 끄지 않았을 때) 돌아온다.
     *
     * @return 마지막 상태
     */
    PanelState run() {
        String no = refusal();
        if (no == null && !phone.note(state(PanelState.What.OFF, PanelState.NONE))) no = "no-state-file";
        if (no != null) {
            PanelState s = state(PanelState.What.REFUSED, no);
            phone.say(s);
            return s;
        }
        Why why;
        try {
            why = off() ? watch() : Why.OFF_FAILED;
        } catch (RuntimeException | LinkageError e) {
            why = Why.BROKEN;
        }
        // 알림보다 켜기가 먼저다: 받을 쪽이 죽었어도 켠다
        on(why);
        PanelState s = state(PanelState.What.ON, why.word());
        quietly(() -> phone.note(s));
        quietly(() -> phone.say(s));
        return s;
    }

    private String refusal() {
        try {
            String no = phone.prepare();
            if (no != null) return no;
            if (!phone.app()) return "no-app";
            if (!phone.monitor()) return "no-monitor";
            if (!phone.awake()) return "asleep";
            // 전원을 읽지 못하는 폰에서는 켜졌는지도 알 수 없다
            return phone.mode() == null ? "power-unknown" : null;
        } catch (RuntimeException | LinkageError e) {
            return "broken";
        }
    }

    private boolean off() {
        phone.power(false);
        return shows(PanelDump.Mode.OFF);
    }

    private boolean shows(PanelDump.Mode want) {
        for (int i = 0; ; i++) {
            if (phone.mode() == want) return true;
            if (i + 1 >= LOOKS) return false;
            phone.sleep(LOOK_AGAIN_MS);
        }
    }

    private Why watch() {
        phone.arm();
        phone.say(state(PanelState.What.OFF, PanelState.NONE));
        long beat = phone.now(), look = beat + LOOK_SOON_MS;
        int relit = 0;
        for (;;) {
            Why w = phone.await(TICK_MS);
            if (w != null) return w;
            if (!phone.app()) return Why.APP_GONE;
            if (!phone.monitor()) return Why.MONITOR_GONE;
            if (!phone.awake()) return Why.ASLEEP;
            long now = phone.now();
            if (now - beat >= BEAT_MS) {
                phone.note(state(PanelState.What.OFF, PanelState.NONE));
                beat = now;
            }
            if (now < look) continue;
            look = now + LOOK_MS;
            if (phone.mode() != PanelDump.Mode.ON) continue;
            if (++relit > RELIT_MAX || !off()) return Why.RELIT;
            look = now + LOOK_SOON_MS;
        }
    }

    /** 켜질 때까지. 한 걸음이 실패해도 다음 걸음으로 간다 */
    private void on(Why why) {
        quietly(() -> phone.say(state(PanelState.What.TURNING, why.word())));
        boolean wake = why == Why.POWER_KEY, asleep = false;
        if (wake) {
            // 안드로이드에게 이 버튼은 '끄기' 다: 먼저 켜 두고, 잠들면 다시 깨운다
            quietly(() -> phone.power(true));
            quietly(() -> phone.sleep(SLEEP_SETTLE_MS));
        }
        for (int i = 0; ; i++) {
            boolean awake = true;   // 모르면 깨어 있다고 보고 켠다
            try { awake = phone.awake(); } catch (RuntimeException | LinkageError ignored) { /* 모름 */ }
            if (!awake && wake) {
                wake = false;
                quietly(phone::wakeAndroid);
                quietly(() -> phone.sleep(WAKE_SETTLE_MS));
                continue;
            }
            if (!awake) {
                // 잠들다 바로 깨면 안드로이드는 화면을 끈 적이 없어 다시 켜지도 않는다: 정말 잠들었는지 한 번 더 본다
                if (asleep) return;
                asleep = true;
                quietly(() -> phone.sleep(SLEEP_SETTLE_MS));
                continue;
            }
            asleep = false;
            quietly(() -> phone.power(true));
            try { if (shows(PanelDump.Mode.ON)) return; } catch (RuntimeException | LinkageError ignored) { /* 모름: 다시 */ }
            quietly(() -> phone.note(state(PanelState.What.TURNING, why.word())));
            long again = AGAIN_MS[Math.min(i, AGAIN_MS.length - 1)];
            quietly(() -> phone.sleep(again));
        }
    }

    private PanelState state(PanelState.What what, String why) { return new PanelState(what, why, phone.now()); }

    private static void quietly(Runnable r) {
        try { r.run(); } catch (RuntimeException | LinkageError ignored) { /* 켜는 길을 막지 않는다 */ }
    }
}
