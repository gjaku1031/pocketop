package io.github.gjaku1031.pocketop.screen.monitor;

import java.util.function.Consumer;

/**
 * 우리 화면 가운데 폰의 앞에 있는 것과, 그것이 모든 화면을 통틀어 맨 앞인지. DeX 가 모니터에서 포커스를 가져가면 폰에 보이는 채로 맨 앞이 아니게 된다.
 * 화면이 바뀔 때는 앞의 것이 내려간 뒤에 뒤의 것이 올라온다. 안드로이드 없이 돈다 (JVM 시험). 메인 스레드 전용.
 *
 * @param <A> 화면
 */
public final class PhoneFront<A> {
    private A resumed, top;
    private Consumer<Boolean> watcher;

    /**
     * 맨 앞이 되거나 잃을 때 들을 것. 하나뿐이라 앞의 것은 그만 듣는다.
     *
     * @param w 맨 앞이 됐거나 맨 앞에서 창 포커스를 얻었으면 true, 어느 쪽이든 잃었으면 false 를 받는다
     */
    public void watch(Consumer<Boolean> w) { watcher = w; }

    /**
     * 그만 듣는다. 화면을 새로 열면 새것이 듣기 시작한 뒤에 옛것이 닫히므로, 그새 다른 것이 듣고 있으면 그대로 둔다.
     *
     * @param w {@link #watch} 에 준 것
     */
    public void unwatch(Consumer<Boolean> w) { if (watcher == w) watcher = null; }

    /**
     * 화면이 앞으로 왔다 (onResume).
     *
     * @param a 그 화면
     */
    public void resumed(A a) { resumed = a; }

    /**
     * 화면이 앞에서 내려갔다 (onPause).
     *
     * @param a 그 화면
     */
    public void paused(A a) {
        if (resumed == a) resumed = null;
        if (top == a) top = null;
    }

    /**
     * 모든 화면을 통틀어 맨 앞이 됐거나 잃었다 (onTopResumedActivityChanged).
     *
     * @param a  그 화면
     * @param on 맨 앞이 됐으면 true
     */
    public void top(A a, boolean on) {
        if (on) top = a;
        else if (top == a) top = null;
        else return;   // 다른 우리 화면이 이미 이어받았다
        if (watcher != null) watcher.accept(on);
    }

    /**
     * 화면의 창이 포커스를 얻거나 잃었다 (onWindowFocusChanged). 맨 앞인 채로도 잃는다: 모니터의 홈이 가져갔거나(F-200), 폰의 알림 창이 열렸거나,
     * 사람이 홈으로 쓸어 올리는 중이다.
     * 앞에 있는 화면의 것만 알린다. 맨 앞이 아닌데 얻은 것은 알리지 않는다.
     *
     * @param a   그 화면
     * @param has 얻었으면 true
     */
    public void focus(A a, boolean has) {
        if (resumed != a || watcher == null) return;
        if (!has || top == a) watcher.accept(has);
    }

    /** @return 앞에 있는 우리 화면. 없으면(다른 앱을 쓰는 중이면) null */
    public A resumed() { return resumed; }

    /** @return 우리 화면이 모든 화면을 통틀어 맨 앞이면 true */
    public boolean top() { return top != null; }

    /** @return 우리 화면이 폰에 보이는데 맨 앞은 다른 디스플레이에 있으면 true */
    public boolean lost() { return resumed != null && top == null; }

    /**
     * 우리 화면이 폰에 보이는데 키가 모니터로 샜는지: 그때만 우리 화면을 앞으로 부른다 (F-200).
     * 창 포커스를 잃은 것은 까닭이 되지 않는다. 홈이나 최근 앱으로 쓸어 올리면 안드로이드는 포커스부터 가져가고, 우리를 맨 앞에서 내리는 것은
     * 움직임이 끝난 뒤(0.4초, 손가락을 대고 있으면 몇 초라도)다. 그 사이에 부르면 나가려던 사람이 되돌아온다.
     *
     * @param onMonitor 키가 모니터의 우리 창으로 간다. 안드로이드의 포커스는 하나라, 폰에서 나가는 중이면 그 창에 없다
     * @param recent    모니터 화면을 막 띄웠거나 눌렀다: 맨 앞자리까지 잃었어도 사람이 DeX 를 쓰는 것이 아니다
     * @return 불러야 하면 true
     */
    public boolean strayed(boolean onMonitor, boolean recent) { return resumed != null && onMonitor && (top != null || recent); }
}
