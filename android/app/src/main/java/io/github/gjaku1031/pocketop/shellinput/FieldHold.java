package io.github.gjaku1031.pocketop.shellinput;

import android.view.View;
import android.view.ViewTreeObserver;

import java.util.function.Consumer;

/**
 * 글 칸이 키보드를 받을 수 있는 동안 (pocketop #155): 칸의 창이 포커스를 쥔 동안이다. 창이 닫히면 끝나고, 창을 둔 채 다른 앱으로 가면 쉬었다가
 * 돌아오면 이어진다: 그 사이의 키보드는 '다른 앱을 열어도 모니터로' 가 하려는 대로 모니터의 것이다.
 */
final class FieldHold implements View.OnAttachStateChangeListener, ViewTreeObserver.OnWindowFocusChangeListener {
    private final Consumer<Boolean> typing;

    private FieldHold(Consumer<Boolean> typing) { this.typing = typing; }

    /** 창을 띄우기 전에 부른다: 뜨는 사이에 친 글도 모니터로 가지 않게 바로 true 를 알린다 */
    static void watch(View field, Consumer<Boolean> typing) {
        field.addOnAttachStateChangeListener(new FieldHold(typing));
        typing.accept(true);
    }

    @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnWindowFocusChangeListener(this); }

    @Override public void onViewDetachedFromWindow(View v) {
        v.getViewTreeObserver().removeOnWindowFocusChangeListener(this);
        typing.accept(false);
    }

    @Override public void onWindowFocusChanged(boolean has) { typing.accept(has); }
}
