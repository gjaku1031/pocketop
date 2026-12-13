package io.github.gjaku1031.pocketop.shellinput;

import java.util.HashMap;
import java.util.Map;

/**
 * 누르고 있는 키의 누른 때. 안드로이드에 돌려주는 키는 반복과 뗌에도 처음 누른 때를 {@code downTime} 으로 실어야 한다:
 * 안드로이드는 이것이 같아야 한 번의 누름으로 본다. 재생/멈춤은 다르면 아예 듣지 않는다 (F-151). 한 스레드에서만 쓴다.
 */
final class DownTimes {
    private final Map<Integer, Long> downAt = new HashMap<>();

    /** 이 사건에 실을 {@code downTime}. 누른 것을 못 본 키의 반복과 뗌은 지금(now) */
    long of(int code, boolean down, int repeat, long now) {
        if (down && repeat == 0) downAt.put(code, now);
        Long since = down ? downAt.get(code) : downAt.remove(code);
        return since == null ? now : since;
    }
}
