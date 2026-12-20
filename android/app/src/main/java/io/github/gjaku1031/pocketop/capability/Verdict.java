package io.github.gjaku1031.pocketop.capability;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 능력 하나의 판정과 까닭. 글은 읽을 때 꺼낸다 (기기 언어가 바뀔 수 있다).
 *
 * @param state  되는지 ({@link State})
 * @param reason 까닭 글의 {@code R.string} 이름
 */
public record Verdict(State state, @StringRes int reason) {
    /** 판정: 됨·안 됨·모름. label 은 화면에 보일 이름의 {@code R.string} */
    public enum State {
        YES(R.string.capability_yes), NO(R.string.capability_no),
        /** 아직 모르거나 설정에 달렸다. 숨기지 않고 해 본다 */
        MAYBE(R.string.capability_maybe);

        @StringRes public final int label;
        State(int label) { this.label = label; }
    }

    /**
     * 이 폰에서는 안 되는지: 안 되면 화면에서 숨기고, 하라고 재촉하지 않는다.
     *
     * @return {@link State#NO} 면 true
     */
    public boolean no() { return state == State.NO; }

    /**
     * 까닭을 앱의 언어로 꺼낸다.
     *
     * @return 까닭 한 줄
     */
    public String why() { return Texts.get(reason); }
}
