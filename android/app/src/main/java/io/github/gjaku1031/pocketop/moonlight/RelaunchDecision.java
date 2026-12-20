package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 다시 띄우기 판정 (#406, GLOSSARY "다시 띄우기"): 스트림 PC 의 PC 세션을 끝내고(quit) 새로 띄울지(launch) 정하는 순수 module.
 * PC 세션에 이어 붙으면(resume) Apollo 는 가상 디스플레이를 다시 만들지 않아 예전 주사율 그대로다 (#270, F-41). 그 기억과 문턱이
 * 모두 여기 있다: 한 번만 하기, 그 PC 가 못 낸 주사율({@link #rateCantKey}), Pocketop 이 띄울 때 요청한 주사율({@link #launchFpsKey}),
 * 붙은 채 바뀐 모니터 주사율, 문턱 표.
 * <p>
 * 소식을 받아 답({@link Answer}: 그대로 / 알리기만 / 다시 띄움, 까닭)을 준다. 실행(끊기·끝내기·다시 붙기)과 로그는 부르는 쪽
 * ({@link MoonlightStream})이 답대로 한다.
 * <ul>
 * <li>사용자가 새로 청함 {@link #userAsked}, 요청 시작 {@link #connecting} → 그 연결의 새로 띄움 {@link Attempt#launched}·붙음
 * {@link Attempt#started}·다른 박자를 봄 {@link Attempt#rateSeen}
 * <li>모니터 주사율 바뀜 {@link #monitorRate}, 사용자 quit {@link #userQuit}, Pocketop 이 PC 세션을 끝냄 {@link #pcSessionEnded}
 * </ul>
 * <p>
 * 스레드: 이 객체는 메인 스레드만 쓴다. 통계 스레드는 연결마다 {@link Watch} 하나로 PC 간격에서 다른 박자를 보고, 본 것을 메인
 * 스레드로 넘긴다 ({@link MoonlightStream.Events#rateMismatch} → {@link Attempt#rateSeen}). 둘이 함께 쓰는 것은 문턱 표(상수)와
 * 순수 함수뿐이다. 안드로이드 클래스를 쓰지 않는다 (단위 테스트).
 */
final class RelaunchDecision {
    // ================= 문턱 표 =================
    /**
     * 요청과 이만큼(%) 넘게 다르면 다른 주사율 갈래다 (#270: 60↔120, 120↔144). 그 안은 같은 갈래의 mHz 차이(F-33 의 맞춤,
     * 119.995 ↔ 119.936)인데, 모니터에서 잰 값이 연결마다 수십 mHz 씩 달라(119.974·119.998) 이어 붙을 때마다 생긴다 (12-06 08:14 실기:
     * 멈춘 화면에 이어 붙을 때마다 다시 띄웠다). 그런 차이로는 다시 띄우지 않고 #270 전처럼 알리기만 한다
     */
    static final int RELAUNCH_PERCENT = 2;
    /**
     * 붙은 뒤의 빠른 확인({@link Watch#early}, {@link FrameTrace.Cadence#farFrom}): 최근 PC 간격의 박자가 요청한 한 프레임과 이만큼(%)
     * 넘게 다르면 다른 주사율 갈래로 본다. 같은 갈래의 mHz 차이({@link #RELAUNCH_PERCENT} 2% 안)는 20초 검사 몫이라 그보다 넉넉히 둔다:
     * 최근 240장의 박자는 PC 시각의 ms 눈금으로 0.5% 안팎 흔들린다
     */
    static final int FAR_PERCENT = 5;
    /** 요청 박자로 이어진 간격({@link FrameTrace#beatRun})이 박자 길이에 주는 폭 (%). 같은 주사율 갈래의 mHz 차이(59.951 ↔ 60.000)는 안에 든다 */
    static final int BEAT_PERCENT = 2;
    /**
     * 20초 검사({@link Watch#steady}): 모인 박자가 요청과 이만큼(ppm) 넘게 다르면 다른 주사율로 보낸다고 본다 (60Hz 에 0.024Hz).
     * 60.000 과 59.951 은 820ppm 다르다. PC 시각이 ms 단위이고 붙은 직후의 프레임 간격이 조금 벌어져 있어, 20초로는 250ppm 까지
     * 틀리게 나온다 (12-01 실기: 59.963 으로 오는 것을 59.948 로 읽었다)
     */
    static final int STEADY_PPM = 400;

    /** a·b 가 같은 주사율 갈래다: 상대 차이 {@value #RELAUNCH_PERCENT}% 안 */
    static boolean sameRate(long aMilliHz, long bMilliHz) {
        return Math.abs(aMilliHz - bMilliHz) * 100 <= bMilliHz * RELAUNCH_PERCENT;
    }

    // ================= 저장 키 =================
    /**
     * 새로 띄운 PC 세션도 요청과 다른 주사율로 보낸 요청 주사율을 두는 저장 키 (#270 리뷰): PC(UUID)마다 하나, 값은 요청한 Hz ("119.995").
     * 그 PC 는 그 주사율을 못 내는 것이라, 요청이 다른 주사율 갈래({@value #RELAUNCH_PERCENT}% 넘게 차이)로 바뀔 때까지 이어 붙은
     * 세션이 달라도 다시 띄우지 않는다 (붙을 때마다 PC 세션을 끝내고 띄우는 되풀이 막기). 사용자가 PC 세션을 끝내면({@link #userQuit}) 잊는다
     */
    static String rateCantKey(String pcUuid) { return "rate-cant:" + pcUuid; }

    /**
     * Pocketop 이 그 PC(UUID)의 PC 세션을 띄울 때(launch) 요청한 주사율을 두는 저장 키 (#389): 값은 Hz ("143.971"). 이어 붙을 때(resume)
     * 이번 요청과 견준다 ({@link Attempt#started}). Pocketop 이 그 PC 세션을 끝내면 지운다. 다른 기기나 PC 쪽에서 띄운 세션은 모른다
     */
    static String launchFpsKey(String pcUuid) { return "launch-fps:" + pcUuid; }

    // ================= 답 =================
    /** 소식 하나의 답 */
    static final class Answer {
        enum Act {
            /** 그대로: 다른 것이 없다 (본 것을 적는 로그 한 줄이 있을 수 있다) */
            KEEP,
            /** 알리기만: 다른 것을 봤지만 다시 띄우지 않는다 (까닭은 로그) */
            NOTE,
            /** 다시 띄움: PC 세션을 끝내고 새로 띄운다 (보일 글 {@link #why}, 로그 한 줄) */
            RELAUNCH
        }

        final Act act;
        /** 남길 로그 한 줄 (운영: logcat 태그 PocketopMoonlight, DEBUGGING "다시 띄우기" 가 기대는 글). 없으면 null */
        final String log;
        /** 다시 띄울 때 모니터·폰에 보일 글. 다시 띄우지 않으면 null */
        final String why;

        private Answer(Act act, String log, String why) {
            this.act = act;
            this.log = log;
            this.why = why;
        }

        static final Answer KEEP_SILENT = new Answer(Act.KEEP, null, null);
        static Answer keep(@NotShown("로그") String log) { return new Answer(Act.KEEP, log, null); }
        static Answer note(@NotShown("로그") String log) { return new Answer(Act.NOTE, log, null); }
        static Answer relaunch(@NotShown("로그") String log, String why) { return new Answer(Act.RELAUNCH, log, why); }
    }

    // ================= 기억 =================
    private final MoonlightStream.Store store;
    /**
     * 주사율이 다른 PC 세션이라 끝내고 다시 띄웠다 (#270): 사용자가 붙기를 새로 청할 때까지({@link #userAsked}) 다시 하지 않는다
     * (되풀이 막기). 다시 띄운 세션도 다르면 그 PC 가 그 주사율을 못 내는 것이라 간직해 둔다 ({@link #rateCantKey})
     */
    private boolean relaunched;
    /** 마지막으로 시작한 연결 ({@link #connecting}). 아직 없으면 null */
    private Attempt current;
    /** 다른 갈래로 바뀐 모니터 주사율을 이미 다룬(알렸거나 다시 띄운) 새 요청 주사율 (mHz): 같은 것으로 되풀이하지 않는다. 없으면 0 */
    private int monitorRateHandled;

    RelaunchDecision(MoonlightStream.Store store) {
        this.store = store;
    }

    // ================= 소식 (메인 스레드) =================
    /** 사용자가 붙기를 새로 청했다 (문라이트로 들어오기·connect): 다시 띄우기를 다시 한 번 할 수 있다 */
    void userAsked() { relaunched = false; }

    /**
     * 연결을 시작한다 (요청 시작). askedMilliHz 는 PC 에 요청하는 주사율, followsMonitor 는 그 요청이 모니터 주사율을 따른 것인지
     * ({@code set fps} 로 정했으면 false: 모니터가 바뀌어도 보지 않는다). 그 연결의 소식은 돌려준 {@link Attempt} 로 받는다
     */
    Attempt connecting(String pcUuid, int askedMilliHz, boolean followsMonitor) {
        current = new Attempt(pcUuid, askedMilliHz, followsMonitor);
        monitorRateHandled = 0;
        return current;
    }

    /** 마지막으로 시작한 연결의 요청이 모니터 주사율을 따른다 ({@link #monitorRate} 가 볼 것이 있다) */
    boolean followsMonitor() { return current != null && current.followsMonitor; }

    /** 연결 하나 ({@link #connecting}). 연결을 버린 뒤에 온 소식도 그 연결의 것으로 받는다 (부르는 쪽이 거를 것은 거른다) */
    final class Attempt {
        final String pcUuid;
        final int askedMilliHz;
        final boolean followsMonitor;
        /** 이 연결이 PC 세션을 새로 띄운다 (noPcSession). 이어 붙은(resume) 세션만 주사율이 어긋날 수 있다 */
        private boolean launched;

        private Attempt(String pcUuid, int askedMilliHz, boolean followsMonitor) {
            this.pcUuid = pcUuid;
            this.askedMilliHz = askedMilliHz;
            this.followsMonitor = followsMonitor;
        }

        /**
         * 이 연결이 PC 세션을 새로 띄운다 (launch): 가상 디스플레이가 이 요청의 주사율이 된다 (#389, 이어 붙을 때 견준다).
         * 버린 연결이 본 것이라도 받는다: PC 세션이 없던 것은 사실이고, 그 연결의 launch 가 이미 PC 에 닿았으면 다음 연결은 resume 이다
         */
        void launched() {
            launched = true;
            store.setSetting(launchFpsKey(pcUuid), hzText(askedMilliHz));
        }

        /**
         * 붙었다. 이어 붙은(resume) PC 세션을 띄울 때의 요청이 이번 요청과 다른 주사율 갈래면 다시 띄운다 (#389, F-41).
         * Apollo 는 가상 디스플레이(SudoVDA)를 쓰는 세션에 이어 붙을 때 디스플레이 모드를 다시 걸지 않는다 (v0.4.6 nvhttp resume:
         * {@code if (no_active_sessions && !proc::proc.virtual_display) configure_display}). 12-06 실기: 144 로 띄운 세션에 120 으로
         * 이어 붙으니 `Display refresh rate [143.97Hz]`·`Requested frame rate [120fps]` — DWM 은 144 로 그리고 캡처는 고르게 120fps 라
         * 프레임 간격 판정({@link #rateSeen})은 못 보는데, 창을 끌면 5장에 1번 건너뛴다.
         * 기억이 없으면(앱을 다시 깔았다 등) 프레임 간격 판정에 맡긴다. 막기는 {@link #rateSeen} 과 같다 (한 번만, 못 냄 기억).
         * 다시 띄우지 않으면 부르는 쪽이 이어서 모니터 주사율을 본다 ({@link #monitorRate}: 맺는 동안 바뀌었을 수 있다)
         */
        Answer started() {
            if (launched) return Answer.KEEP_SILENT;
            int launch = StreamSettings.milliHzOr(store.setting(launchFpsKey(pcUuid)), 0);
            String asked = hzText(askedMilliHz);
            @NotShown("로그에만 나가는 글")
            String limit = " (Pocketop 이 띄운 세션만 안다: 다른 기기나 PC 쪽에서 다시 띄웠으면 모른다)";
            if (launch == 0) {
                return Answer.keep("이어 붙은 PC 세션: 띄울 때 요청한 fps 를 Pocketop 이 모른다(앱을 다시 깔았거나 다른 기기·PC 쪽에서 띄움) — "
                        + "가상 디스플레이 주사율은 프레임 간격으로만 판정한다");
            }
            String was = hzText(launch);
            if (sameRate(askedMilliHz, launch)) {
                return Answer.keep("이어 붙은 PC 세션: Pocketop 이 " + was + "fps 로 띄운 세션이라 이번 요청 " + asked + "fps 와 같은 갈래" + limit);
            }
            @NotShown("로그에만 나가는 글")
            String head = "이어 붙은 PC 세션을 Pocketop 이 " + was + "fps 로 띄웠다: 이번 요청 " + asked + "fps 와 달라 가상 디스플레이가 " + was
                    + "Hz 그대로다 (Apollo 는 이어 붙을 때 모드를 다시 걸지 않는다)";
            int cant = StreamSettings.milliHzOr(store.setting(rateCantKey(pcUuid)), 0);
            if (cant != 0 && sameRate(askedMilliHz, cant)) {
                return Answer.note(head + " — 새로 띄운 세션도 " + hzText(cant) + "fps 를 못 낸 PC 라 다시 띄우지 않는다 (moon \"quit\" 하면 잊는다)");
            }
            if (relaunched) return Answer.note(head + " — 한 번 다시 띄운 뒤라 되풀이하지 않는다");
            relaunched = true;
            return Answer.relaunch(head + " — PC 세션을 끝내고 다시 띄운다" + limit,
                    Texts.get(R.string.moon_relaunch_hz, was, asked));
        }

        /**
         * 스트림 PC 가 요청(watchedMilliHz)이 아니라 gotMilliHz 쯤으로 보낸다 — 통계 스레드의 {@link Watch} 가 본 박자 (#217·#270, 사용자 12-06).
         * watchedMilliHz 는 그 눈이 견준 요청으로 보통 이 연결의 {@link #askedMilliHz} 와 같다 (이름을 따로 둔 것은 필드를 가리지 않게, #411 리뷰).
         * 다른 주사율 갈래({@value #RELAUNCH_PERCENT}% 넘게 차이)의 이어 붙은(resume) PC 세션이면 가상 디스플레이가 예전 주사율 그대로라
         * 다시 띄운다 — 사용자가 붙기를 새로 청한 뒤로 한 번만. 새로 띄운 세션이 다르면 PC 가 그 주사율을 못 내는 것이라 알리기만 하고,
         * 그 (PC, 요청 주사율)을 간직해 요청이 바뀔 때까지 다시 띄우지 않는다 ({@link #rateCantKey}). 같은 갈래의 작은 차이는 알리기만 한다
         */
        Answer rateSeen(int watchedMilliHz, int gotMilliHz) {
            String asked = hzText(watchedMilliHz), got = hzText(gotMilliHz);
            @NotShown("로그에만 나가는 글")
            String saw = "스트림 PC 가 요청한 " + asked + "fps 가 아니라 " + got + "fps 쯤으로 보낸다 — ";
            if (sameRate(gotMilliHz, watchedMilliHz)) {
                return Answer.note(saw + RELAUNCH_PERCENT + "% 안의 차이(같은 주사율의 mHz 차이, F-33)라 다시 띄우지 않는다. 맞추려면 moon \"quit\" 뒤 다시 붙는다");
            }
            String key = rateCantKey(pcUuid);
            if (launched) {
                store.setSetting(key, asked);
                return Answer.note(saw + "새로 띄운 PC 세션이라 PC 가 그 주사율을 못 낸다: 요청이 바뀔 때까지 다시 띄우지 않는다 (moon \"quit\" 하면 잊는다)");
            }
            int cant = StreamSettings.milliHzOr(store.setting(key), 0);
            if (cant != 0 && sameRate(watchedMilliHz, cant)) {
                return Answer.note(saw + "새로 띄운 세션도 " + hzText(cant) + "fps 를 못 낸 PC 라 다시 띄우지 않는다 (moon \"quit\" 하면 잊는다)");
            }
            if (relaunched) return Answer.note(saw + "한 번 다시 띄운 뒤라 되풀이하지 않는다");
            relaunched = true;
            String why = Texts.get(R.string.moon_relaunch_fps, got, asked);
            return Answer.relaunch(why + " (이어 붙은 PC 세션의 가상 디스플레이는 예전 주사율 그대로다)", why);
        }
    }

    /**
     * 붙어 있는 동안 모니터 주사율이 바뀌었다 (#389): 지금 모니터로 새로 붙으면 요청할 주사율 nowMilliHz 가 지금 연결의 요청과
     * {@value #RELAUNCH_PERCENT}% 넘게 다르면 다시 띄운다. 문라이트를 받는 채 설정을 120 → 144 로 바꾸고 모니터를 다시 꽂으면 모니터는
     * 144 로 붙는데 스트림은 120fps 그대로 이어진다 (12-06 실기: {@code 자체 페이서: 박자(143.97 Hz)가 스트림(119.96 fps)보다 느려
     * 191장을 시각표 없이 보냈다}). 거꾸로(144 → 120)도 같다.
     * <ul>
     * <li>부르는 쪽은 붙어 있는 연결이 마지막으로 시작한 연결이고 그 요청이 모니터를 따를 때({@link #followsMonitor}), 잰 박자가
     *   모드나 SF 가 확인한 주사율과 맞을 때만 부른다 (아직 못 쟀으면 모드의 60 으로 읽혀(F-39) 120 스트림을 60 으로 다시 띄우게 된다).
     * <li>그 PC 가 새 주사율을 못 낸다고 간직돼 있으면({@link #rateCantKey}) 다시 띄우지 않고 알리기만 한다.
     * <li>같은 바뀜으로는 한 번만 (박자를 다시 재도 되풀이하지 않는다). 다시 띄운 연결은 새 요청으로 붙으니 그 뒤로는 같은 갈래다.
     *   "사용자가 새로 청한 뒤로 한 번" 은 보지 않는다. 끝내기가 안 먹어 다시 이어 붙은 세션이 다르면 {@link Attempt#rateSeen} 의
     *   "한 번만" 이 막는다 (여기서 다시 띄우면 그 기억을 올린다).
     * </ul>
     */
    Answer monitorRate(int nowMilliHz) {
        Attempt a = current;
        if (a == null || !a.followsMonitor) return Answer.KEEP_SILENT;
        if (sameRate(nowMilliHz, a.askedMilliHz) || (monitorRateHandled != 0 && sameRate(nowMilliHz, monitorRateHandled))) return Answer.KEEP_SILENT;
        monitorRateHandled = nowMilliHz;
        String asked = hzText(a.askedMilliHz), next = hzText(nowMilliHz);
        int cant = StreamSettings.milliHzOr(store.setting(rateCantKey(a.pcUuid)), 0);
        if (cant != 0 && sameRate(nowMilliHz, cant)) {
            return Answer.note("모니터 주사율이 바뀌었다: 스트림은 " + asked + "fps 로 요청했고 모니터는 지금 " + next + "fps 를 받는다 — 새로 띄운 세션도 "
                    + hzText(cant) + "fps 를 못 낸 PC 라 다시 띄우지 않는다 (moon \"quit\" 하면 잊는다)");
        }
        relaunched = true;
        String why = Texts.get(R.string.moon_relaunch_monitor, next);
        return Answer.relaunch(why + " (붙어 있던 스트림은 " + asked + "fps 로 요청한 것)", why);
    }

    /** 사용자가 그 PC 의 PC 세션을 끝낸다 (debug moon quit·폰 화면): 그 PC 가 못 낸 주사율의 기억을 잊는다 (다른 PC 의 것은 그대로) */
    void userQuit(String pcUuid) { store.setSetting(rateCantKey(pcUuid), null); }

    /** Pocketop 이 그 PC 의 PC 세션을 끝냈다 (끝냈다는 답을 받음): 띄울 때의 주사율 기억도 지운다 (다음에 그 PC 를 쓰는 쪽이 새로 띄운다) */
    void pcSessionEnded(String pcUuid) { store.setSetting(launchFpsKey(pcUuid), null); }

    /** mHz 를 로그·저장 값의 Hz 글로 ("120", "119.995") */
    static String hzText(int milliHz) {
        return milliHz % 1000 == 0 ? String.valueOf(milliHz / 1000) : String.format(java.util.Locale.US, "%.3f", milliHz / 1000.0);
    }

    // ================= 통계 스레드: 다른 박자 보기 =================
    /**
     * 연결 하나에서 스트림 PC 가 요청과 다른 주사율로 보내는지 보는 눈 (#217·#270·#389). 통계 스레드만 쓴다 (엔진 Link 마다 하나).
     * 엔진이 PC 간격을 넘기면 다른 박자를 봤는지 답하고, 본 것은 연결마다 한 번만 답한다 (그 뒤로는 메인 스레드의 {@link Attempt#rateSeen} 몫).
     * <p>
     * 붙은 뒤 30초의 빠른 확인({@link #early}): 1초마다 최근 PC 간격({@link FrameTrace#recentGaps})을 보고, 다른 화면 주사율로 보내는지
     * 가린다. 120fps 를 요청했는데 60Hz PC 세션에 이어 붙은 때(20초 검사는 간격이 요청의 1.5배면 이어진 구간이 없어 답하지 못한다),
     * 144fps 를 요청했는데 120Hz 세션에 이어 붙은 때다 (#389, 12-06 실기).
     * <ul>
     * <li>최근 PC 간격이 화면 주사율의 한 박자에 모였고 요청과 {@value #FAR_PERCENT}% 넘게 다를 때만 다른 주사율로 본다
     * ({@link FrameTrace.Cadence#farFrom}). 멈춘 화면·드문 갱신은 흩어지거나 느린 재전송에 모여 판정하지 않는다.
     * <li>그 30초 동안 요청 박자로 이어진 구간({@link FrameTrace#beatRun}: 요청 박자 ±({@value #BEAT_PERCENT}% + ms 눈금)의 간격 셋)이
     * 한 번이라도 보였으면 다른 주사율로 보지 않는다 (#270 리뷰): 120Hz 세션에서 60fps 영상·게임이 돌면 간격이 16.7ms 에 모여도
     * 커서·창 같은 다른 갱신이 8ms 간격을 잇달아 낸다. 30초 내내 60fps 영상만 바뀌면 여전히 가릴 수 없다.
     * 예전 기준(요청의 1.25배 미만 간격 하나)은 144 요청(6.94ms)이면 8.68ms 까지라 120Hz 세션의 8ms 간격을 요청 박자로 보았고,
     * 60Hz 세션이 PC 시각의 흔들림으로 내는 7·8ms 간격 하나에도 걸렸다 (#389).
     * <li>두 번 잇달아 그렇게 보여야 답한다.
     * </ul>
     * 20초 검사({@link #steady}): 번호가 이어진 20초의 PC 간격이 한 값에 모였고 요청과 {@value #STEADY_PPM}ppm 넘게 다를 때.
     */
    static final class Watch {
        private final int askedMilliHz;
        private final long askedNs;
        private int misses;
        private boolean sawAskedBeat;
        private FrameTrace.Cadence last = FrameTrace.recentCadence(new long[0]);
        /** 다른 박자를 봤다고 이미 답했다 (연결마다 한 번) */
        private boolean told;

        /** @param askedMilliHz 이 연결이 요청한 주사율 */
        Watch(int askedMilliHz) {
            this.askedMilliHz = askedMilliHz;
            this.askedNs = 1_000_000_000_000L / askedMilliHz;
        }

        /** 다른 박자를 봤다고 이미 답했다. 그 뒤로는 보지 않는다 */
        boolean told() { return told; }

        /**
         * 빠른 확인: 1초마다 최근 PC 간격(ms, 끊긴 자리 0: {@link FrameTrace#recentGaps})을 본다. 다른 주사율로 보내는 것이 두 번
         * 잇달아 보였으면 true (근거는 {@link #last}). 이미 답했으면 false
         */
        boolean early(long[] recentGapsMs) {
            if (told) return false;
            last = FrameTrace.recentCadence(recentGapsMs);
            if (FrameTrace.beatRun(recentGapsMs, askedNs, BEAT_PERCENT)) sawAskedBeat = true;
            misses = !sawAskedBeat && last.farFrom(askedNs, FAR_PERCENT) ? misses + 1 : 0;
            if (misses < 2) return false;
            told = true;
            return true;
        }

        /**
         * 20초 검사: 번호가 이어진 PC 간격의 박자({@link FrameTrace#streamCadence})가 한 값에 모였고 요청과 {@value #STEADY_PPM}ppm
         * 넘게 다르면 true. 60.000fps 세션에 59.951 로 붙으면 20초에 한 장이 남아 자체 페이서가 버린다. 이미 답했으면 false
         */
        boolean steady(FrameTrace.Cadence actual) {
            if (told || !actual.steady()) return false;
            double asked = askedMilliHz / 1000.0, got = actual.hz();
            if (Math.abs(got - asked) < asked * (STEADY_PPM / 1e6)) return false;
            told = true;
            return true;
        }

        /** 마지막으로 {@link #early} 에 준 간격들의 박자 (로그·알림의 근거) */
        FrameTrace.Cadence last() { return last; }

        /** 요청 박자로 이어진 구간을 본 적이 있다 (그 뒤로는 다른 주사율로 보지 않는다) */
        boolean sawAskedBeat() { return sawAskedBeat; }
    }
}
