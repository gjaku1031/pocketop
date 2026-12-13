package io.github.gjaku1031.pocketop.shellinput;

import android.view.View;
import android.view.ViewTreeObserver;

import java.util.function.Consumer;

/**
 * 글 칸이 키보드를 받을 수 있는 동안 (pocketop #155): 칸의 창이 포커스를 쥔 동안이다. 창이 닫히면 끝나고, 창을 둔 채 다른 앱으로 가면 쉬었다가
 * 돌아오면 이어진다: 그 사이의 키보드는 '다른 앱을 열어도 모니터로' 가 하려는 대로 모니터의 것이다.
 */
final class FieldHold implements ViewTreeObserver.OnWindowFocusChangeListener {
    private final Consumer<Boolean> typing;
    private boolean gone;

    /** 창을 띄우기 전에 만든다: 뜨는 사이에 친 글도 모니터로 가지 않게 바로 true 를 알린다 */
    FieldHold(Consumer<Boolean> typing) {
        this.typing = typing;
        typing.accept(true);
    }

    static void watch(View field, Consumer<Boolean> typing) {
        FieldHold hold = new FieldHold(typing);
        field.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnWindowFocusChangeListener(hold); }
            @Override public void onViewDetachedFromWindow(View v) { hold.closed(); }
        });
    }

    @Override public void onWindowFocusChanged(boolean has) { if (!gone) typing.accept(has); }

    /** 창이 닫혔다. 이 뒤의 포커스 알림은 듣지 않는다: 다시 잡으면 돌려줄 때가 없다 */
    void closed() {
        gone = true;
        typing.accept(false);
    }
}
