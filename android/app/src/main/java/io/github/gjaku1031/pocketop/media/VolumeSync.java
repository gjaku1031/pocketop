package io.github.gjaku1031.pocketop.media;

import java.util.HashMap;
import java.util.Map;

/**
 * 폰 미디어 음량과 데스크탑(게스트 pulseaudio 의 'Pocketop' 출력) 음량을 하나로 맞추는 판단. 무엇을 바꿀지만 정하고, 바꾸는 일은
 * {@link GuestVolume} 이 한다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 * <ul>
 * <li><b>진짜 값은 폰이다</b> ({@code STREAM_MUSIC}의 단계와 음소거). 데스크탑은 그 값을 비춘다. 조용해지면({@link #SETTLE_MS}) 데스크탑을
 *     폰 값으로 맞춰 둔다: 어떤 순서로 무엇이 와도 끝에는 같아진다.</li>
 * <li>데스크탑에서 사람이 바꾼 것(KDE 소리 위젯)은 폰에 청한다. 폰은 단계가 적어(보통 15) 데스크탑의 5% 한 걸음이 같은 단계로
 *     반올림되면 위젯이 제자리로 튕긴다: 그때는 움직인 쪽으로 한 단계 민다.</li>
 * <li><b>메아리</b>: 이쪽이 써 넣은 값이 되돌아와도 사람이 바꾼 것으로 보지 않는다. 폰은 지금 값을 바로 읽으므로 써 넣은 값 그대로
 *     돌아오지만, 늦게 온 방송에 대비해 써 넣기 직전 값과 써 넣은 값을 {@link #ECHO_MS} 동안 기억한다. 데스크탑은 써 넣는 중에 읽은 값을
 *     믿지 않는다({@code trusted}): 써 넣기가 없을 때 읽은 값이 마지막으로 써 넣은 값과 다르면 사람이 바꾼 것이다.
 *     그래서 폰은 사람의 데스크탑 손길로만 바뀌고, 데스크탑은 사람의 폰 손길과 맞춤으로만 바뀐다: 서로 되받아 흔들리지 않는다.</li>
 * <li>반올림 흔들림이 없게 데스크탑 값은 폰 단계에서 바로 구한다({@link #rawOf}): {@code indexOf(rawOf(i)) == i}.</li>
 * </ul>
 * 데스크탑 음량은 pulseaudio 의 날값(0 ~ {@link #NORM}, 100% = {@link #NORM}, KDE 는 150% 까지)이다. 폰 단계로 나눠 떨어지게 퍼센트가 아니라 날값으로 쓴다.
 */
public final class VolumeSync {
    /** pulseaudio 의 100% (PA_VOLUME_NORM) */
    public static final int NORM = 0x10000;
    /** 폰에 써 넣은 값의 방송이 늦게 와도 메아리로 볼 때 (ms) */
    static final long ECHO_MS = 2000;
    /** 마지막 손길 뒤 이만큼 조용하면 데스크탑을 폰 값으로 맞춘다 (ms). 끌고 있는 위젯과 다투지 않게 */
    static final long SETTLE_MS = 800;

    /** 할 일. 바꿀 것만 null 이 아니다 */
    static final class Act {
        /** 폰 단계 (0 ~ max) */
        Integer phoneIndex;
        Boolean phoneMute;
        /** 데스크탑 날값 (0 ~ {@link #NORM}) */
        Integer guestRaw;
        Boolean guestMute;
        boolean none() { return phoneIndex == null && phoneMute == null && guestRaw == null && guestMute == null; }
        @Override public String toString() {
            return "phone " + phoneIndex + (phoneMute != null ? (phoneMute ? " mute" : " unmute") : "")
                    + ", guest " + guestRaw + (guestMute != null ? (guestMute ? " mute" : " unmute") : "");
        }
    }

    private final int max;
    /** 마지막으로 안 값. 모르면 null */
    private Integer phoneIndex, guestRaw;
    private boolean phoneMute, guestMute;
    /** 폰에서 메아리로 볼 값 → 언제까지 */
    private final Map<Integer, Long> phoneIndexEcho = new HashMap<>();
    private final Map<Boolean, Long> phoneMuteEcho = new HashMap<>();
    /** 이 때가 지나면 맞춘다 */
    private long settleAt;

    /**
     * 맞춤을 만든다. 값은 처음 {@link #phone}·{@link #guest} 로 알려 준다.
     *
     * @param max 폰 미디어 음량의 가장 큰 단계 ({@code getStreamMaxVolume(STREAM_MUSIC)}, 1 이상)
     */
    VolumeSync(int max) { this.max = Math.max(1, max); }

    /**
     * 폰 단계 → 데스크탑 날값. 폰 소리 페이지의 퍼센트({@code round(i*100/max)})와 KDE 가 보이는 퍼센트가 같다.
     *
     * @param index 폰 단계 (0 ~ max)
     * @return 데스크탑 날값 (0 ~ {@link #NORM})
     */
    int rawOf(int index) { return (int) Math.round(clamp(index, 0, max) * (double) NORM / max); }

    /**
     * 데스크탑 날값 → 가장 가까운 폰 단계 (100% 넘는 값은 가장 큰 단계).
     *
     * @param raw 데스크탑 날값
     * @return 폰 단계 (0 ~ max)
     */
    int indexOf(int raw) { return (int) clamp(Math.round(raw * (double) max / NORM), 0, max); }

    /**
     * 폰 음량이 바뀌었다 (방송이 왔다, 처음 붙었다).
     *
     * @param index 지금 폰 단계
     * @param mute  지금 음소거인가
     * @param now   지금 (ms, 늘어나기만 하는 시계)
     * @return 할 일 (데스크탑에 비추기)
     */
    Act phone(int index, boolean mute, long now) {
        index = (int) clamp(index, 0, max);
        // 음소거된 폰은 단계를 0 으로 알린다 (AudioService.getStreamVolume 의 약속). 단계는 그대로 둔다: 데스크탑 막대가 0 으로 내려가지 않게
        if (mute && phoneIndex != null) index = phoneIndex;
        boolean first = phoneIndex == null;
        boolean changed = first || index != phoneIndex || mute != phoneMute;
        boolean byHand = first || (index != phoneIndex && !echo(phoneIndexEcho, index, now))
                || (mute != phoneMute && !echo(phoneMuteEcho, mute, now));
        phoneIndex = index;
        phoneMute = mute;
        Act a = new Act();
        if (!changed || guestRaw == null) return a;
        // 메아리로 본 값도 폰의 지금 값이다 (진짜 값): 바로 비추지는 않고, 조용해지면 맞춤이 비춘다
        settleAt = Math.max(settleAt, now + SETTLE_MS);
        return byHand ? toGuest(a) : a;
    }

    /**
     * 데스크탑 음량을 읽었다 (게스트 출력에 일이 생겼다, 처음 붙었다, 써 넣은 뒤 다시 읽었다).
     *
     * @param raw     지금 데스크탑 날값 (채널 가운데 큰 것)
     * @param mute    지금 음소거인가
     * @param trusted 읽는 동안 써 넣기가 없었다. 아니면 옛 값일 수 있어 버린다 (써 넣은 뒤 다시 읽은 값이 뒤따른다)
     * @param now     지금 (ms)
     * @return 할 일 (폰에 청하기. 처음이면 데스크탑을 폰 값으로)
     */
    Act guest(int raw, boolean mute, boolean trusted, long now) {
        Act a = new Act();
        if (!trusted) return a;
        raw = Math.max(0, raw);
        boolean first = guestRaw == null;
        boolean volByHand = !first && raw != guestRaw;
        boolean muteByHand = !first && mute != guestMute;
        guestRaw = raw;
        guestMute = mute;
        if (phoneIndex == null) return a;
        // 처음 읽은 데스크탑 값은 따르지 않는다: 새로 뜬 pulseaudio 는 늘 100% 다. 폰 값을 비춘다
        if (first) return toGuest(a);
        if (!volByHand && !muteByHand) return a;
        settleAt = now + SETTLE_MS;
        if (volByHand) {
            int i = indexOf(raw);
            int here = rawOf(phoneIndex);
            // 같은 단계로 반올림되면 움직인 쪽으로 한 단계: 위젯의 한 걸음이 늘 폰을 움직인다 (맞춤이 되돌리지 않게)
            if (i == phoneIndex && raw != here) i = (int) clamp(i + (raw > here ? 1 : -1), 0, max);
            if (i != phoneIndex) {
                remember(phoneIndexEcho, phoneIndex, now);
                remember(phoneIndexEcho, i, now);
                phoneIndex = i;
                a.phoneIndex = i;
            }
        }
        if (muteByHand && mute != phoneMute) {
            remember(phoneMuteEcho, phoneMute, now);
            remember(phoneMuteEcho, mute, now);
            phoneMute = mute;
            a.phoneMute = mute;
        }
        return a;
    }

    /**
     * 게스트 pulseaudio 에 다시 붙었다: 데스크탑 값을 모르는 것으로 돌린다. pulseaudio 가 새로 떴으면 출력이 100% 로 돌아가 있는데,
     * 그것을 사람이 올린 것으로 보면 폰 음량이 가장 크게 바뀐다. 다음에 읽는 값은 {@link #guest} 의 처음 값이 되어 폰 값을 비춘다.
     */
    void guestLost() { guestRaw = null; }

    /**
     * 조용해졌으면 데스크탑을 폰 값으로 맞춘다. {@link #settleDelay} 뒤에 부른다.
     *
     * @param now 지금 (ms)
     * @return 할 일 (데스크탑에 비추기). 아직 손길이 이어지거나 이미 같으면 빈 것
     */
    Act settle(long now) {
        Act a = new Act();
        if (now < settleAt || phoneIndex == null || guestRaw == null) return a;
        return toGuest(a);
    }

    /**
     * 맞춤을 언제 부를지.
     *
     * @param now 지금 (ms)
     * @return 그때까지 남은 ms (0 이면 바로)
     */
    long settleDelay(long now) { return Math.max(0, settleAt - now); }

    /** @return 데스크탑이 폰 값과 같은가 (둘 다 알 때) */
    boolean same() {
        return phoneIndex != null && guestRaw != null && guestRaw == rawOf(phoneIndex) && guestMute == phoneMute;
    }

    /** 데스크탑을 폰 값으로 (다른 칸만). 써 넣을 값을 데스크탑의 값으로 둔다: 써 넣은 뒤 믿을 수 있게 읽은 값이 이와 다르면 사람이 바꾼 것이다 */
    private Act toGuest(Act a) {
        int want = rawOf(phoneIndex);
        if (guestRaw == null || guestRaw != want) {
            guestRaw = want;
            a.guestRaw = want;
        }
        if (guestMute != phoneMute) {
            guestMute = phoneMute;
            a.guestMute = phoneMute;
        }
        return a;
    }

    private static <K> void remember(Map<K, Long> m, K v, long now) { m.put(v, now + ECHO_MS); }

    private static <K> boolean echo(Map<K, Long> m, K v, long now) {
        Long until = m.get(v);
        return until != null && now <= until;
    }

    private static long clamp(long v, long lo, long hi) { return Math.max(lo, Math.min(hi, v)); }
}
