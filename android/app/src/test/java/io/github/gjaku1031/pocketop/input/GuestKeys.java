package io.github.gjaku1031.pocketop.input;

import java.util.BitSet;

/**
 * 앱이 보낸 스캔코드 누름·뗌을 컴포지터와 게스트 앱이 어떻게 받는지 흉내 내어 센다 (#98).
 * 규칙 둘만 옮겼다:
 * <ul>
 * <li>컴포지터는 이미 눌린 키의 누름을 버린다 ({@code compositor.c} 의 {@code key_event}: {@code g_keys_down}).</li>
 * <li>게스트 앱은 마지막에 눌린 키가 눌려 있는 동안 스스로 반복한다 (Wayland 의 키 반복은 받는 앱이 한다. 수식키는 반복하지 않는다).</li>
 * </ul>
 * 손가락이 뗀 키가 게스트에 눌린 채 남으면 그 뒤가 틀어진다: 게스트가 혼자 반복하고(더 들어감), 그 키의 다음 누름은 버려진다(빠짐).
 */
public final class GuestKeys {
    /** 게스트 앱이 반복을 시작하기까지와 그 간격 (ms): KDE 기본값 600ms 뒤 초당 25번 */
    private static final int REPEAT_AFTER = 600, REPEAT_EVERY = 40;

    /** 게스트에 닿은 누름·뗌 */
    public int downs, ups;
    /** 빠짐: 게스트에 눌린 채 남은 키라 컴포지터가 버린 누름 */
    public int droppedDowns;
    /** 더 들어감: 손가락은 뗐는데 게스트 앱이 혼자 만든 반복 */
    public int phantomRepeats;
    /** 뗌이 안 간 횟수: 이번 누름은 게스트에 닿았는데 손가락을 뗄 때 뗌이 가지 않았다 (그 키가 게스트에 눌린 채 남는다) */
    public int unpaired;
    /** 그중 백스페이스 */
    public int unpairedBackspace;

    private final BitSet guestDown = new BitSet();
    private final BitSet fingerDown = new BitSet();
    /** 손가락이 누르기 전부터 게스트에 눌린 채 남아 있던 키 (앞선 누름의 뗌이 안 갔다: 다시 세지 않는다) */
    private final BitSet stuckBefore = new BitSet();
    private int repeating = -1;
    private long repeatFrom, now;

    /** 시각이 흘렀다: 그 사이 게스트 앱이 만든 반복을 센다 */
    public void advance(long timeMs) {
        if (repeating >= 0 && !fingerDown.get(repeating)) {
            long first = repeatFrom + REPEAT_AFTER;
            long from = Math.max(0, Math.floorDiv(now - first, REPEAT_EVERY) + 1), to = Math.floorDiv(timeMs - first, REPEAT_EVERY);
            if (to >= from) phantomRepeats += (int) (to - from + 1);
        }
        now = timeMs;
    }

    /** 손가락이 누르거나 뗐다. 뗌은 앱이 그 사건을 다 다룬 뒤에 알린다 */
    public void finger(int scan, boolean down) {
        fingerDown.set(scan, down);
        if (down) stuckBefore.set(scan, guestDown.get(scan));
        else if (guestDown.get(scan) && !stuckBefore.get(scan)) {
            unpaired++;
            if (scan == TypingScript.BACKSPACE) unpairedBackspace++;
        }
    }

    /** 앱이 컴포지터에 보낸 누름·뗌 */
    public void key(int scan, boolean down) {
        if (down) {
            if (guestDown.get(scan)) { droppedDowns++; return; }
            guestDown.set(scan);
            downs++;
            if (!modifier(scan)) { repeating = scan; repeatFrom = now; }
        } else {
            guestDown.clear(scan);
            ups++;
            if (repeating == scan) repeating = -1;
        }
    }

    /** 지금 게스트에 눌려 있는 키의 수 */
    public int held() { return guestDown.cardinality(); }

    private static boolean modifier(int scan) {
        return scan == TypingScript.CTRL || scan == TypingScript.SHIFT || scan == TypingScript.ALT || scan == TypingScript.META;
    }
}
