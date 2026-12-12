package io.github.gjaku1031.pocketop.capability;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/** 능력 하나의 판정과 까닭. 글은 읽을 때 꺼낸다 (기기 언어가 바뀔 수 있다) */
public record Verdict(State state, @StringRes int reason) {
    public enum State {
        YES(R.string.capability_yes), NO(R.string.capability_no),
        /** 아직 모르거나 설정에 달렸다. 숨기지 않고 해 본다 */
        MAYBE(R.string.capability_maybe);

        @StringRes public final int label;
        State(int label) { this.label = label; }
    }

    /** 이 폰에서는 안 된다: 화면에서 숨기고, 하라고 재촉하지 않는다 */
    public boolean no() { return state == State.NO; }

    public String why() { return Texts.get(reason); }
}
