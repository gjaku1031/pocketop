package io.github.gjaku1031.pocketop.guest;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 끝나지 못하고 멈춰 있는 우분투 설치: 어디까지 했고 왜 멈췄는지. 이어서 할 수 있는 것만이다. 글은 보일 때마다 그때의 언어로 꺼낸다.
 *
 * @param step  몇 번째 걸음까지 갔는지. 모르면 0
 * @param of    걸음의 수. 모르면 0
 * @param doing 그 걸음에서 하던 일. 모르면 null
 * @param why   멈춘 까닭
 */
public record InstallCut(int step, int of, ShownText doing, Why why) {
    /** 멈춘 까닭. 사람이 먼저 할 일이 있는 것만 가른다 */
    public enum Why {
        /** 폰의 저장 공간이 모자랐다 */
        SPACE(R.string.cut_why_space, R.string.cut_todo_space),
        /** 네트워크가 끝내 없었다 */
        NETWORK(R.string.cut_why_network, R.string.cut_todo_network),
        /** 안드로이드가 앱의 네트워크를 막았다 (VPN, 데이터 절약) */
        BLOCKED(R.string.cut_why_blocked, R.string.cut_todo_blocked),
        /** 허락받지 않은 모바일 데이터로 바뀌었다. 이어서 하면 먼저 묻는다 */
        METERED(R.string.cut_why_metered, R.string.cut_todo),
        /** 그만뒀는데 가상 머신을 끄지 못했다: 멈춘 것이 아니고, 허락받지 않은 모바일 데이터도 쓰고 있을 수 있다 */
        STILL_ON(R.string.cut_why_still_on, R.string.cut_todo_still_on),
        /** 그 밖: 사람이 멈춤, 앱이나 폰이 꺼짐, 다른 실패 */
        OTHER(0, R.string.cut_todo);

        private final int why, todo;

        Why(@StringRes int why, @StringRes int todo) {
            this.why = why;
            this.todo = todo;
        }
    }

    /** @return 멈춘 것을 봤으면 true. 가상 머신을 끄지 못했으면 false: 멈췄다고도 이어서 하라고도 하지 않는다 */
    public boolean stopped() { return why != Why.STILL_ON; }

    /** @return 어떻게 됐는지: 설치가 멈췄거나, 가상 머신을 끄지 못했거나 */
    public String title() { return Texts.get(stopped() ? R.string.notice_interrupted : R.string.cut_still_on); }

    /** @return 사람이 할 일 */
    public String todo() { return Texts.get(why.todo); }

    /** @return 까닭을 짧게. 말할 것이 없으면 빈 글 */
    public String reason() { return why.why == 0 ? "" : Texts.get(why.why); }

    /** @return 어디까지 했는지: '6/7(데스크톱 받는 중)'. 모르면 빈 글 */
    public String reached() { return of == 0 || doing == null ? "" : Texts.get(R.string.cut_reached, step, of, doing.get()); }

    /** @return 어디까지 했고 왜 멈췄는지. 둘 다 모르면 빈 글 */
    public String note() { return joined(reached(), reason()); }

    /** @return 홈 타일의 부제: 멈췄다는 것과 할 일 */
    public String tile() {
        if (!stopped()) return Texts.get(R.string.cut_line, title(), todo());
        return Texts.get(R.string.cut_line, Texts.get(R.string.install_cut) + (of == 0 ? "" : " " + step + "/" + of), todo());
    }

    /** @return 머리줄 한 줄: 멈췄다는 것, 어디까지, 까닭, 할 일 */
    public String headline() { return Texts.get(R.string.cut_line, joined(title(), note()), todo()); }

    private static String joined(String a, String b) { return a.isEmpty() || b.isEmpty() ? a + b : a + " · " + b; }
}
