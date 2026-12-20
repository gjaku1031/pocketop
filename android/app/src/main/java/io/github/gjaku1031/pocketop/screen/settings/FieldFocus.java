package io.github.gjaku1031.pocketop.screen.settings;

import java.util.function.Consumer;

/**
 * 폰 화면 창 안의 글 칸이 키보드를 받는 때: 칸에 포커스가 있고, 그 창도 포커스를 쥐었을 때다 ({@code shellinput.FieldHold} 와 같은 규칙).
 * 안드로이드는 다른 앱으로 가도 칸의 포커스를 그대로 둔다. 그래서 칸의 포커스만 보면 다른 앱이 앞에 있는 동안에도 키보드를 놓은 채로 남는다.
 * 그러면 모니터에 치던 키가 폰 앞 앱의 글 칸으로 간다. 창 포커스를 잃으면 놓고, 돌아오면 이어서 받는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class FieldFocus {
    private final Consumer<Boolean> typing;
    private boolean view, window, now;

    /**
     * @param typing 키보드를 받기 시작하면 true, 그치면 false 를 받는다. 바뀔 때만 부른다
     */
    FieldFocus(Consumer<Boolean> typing) { this.typing = typing; }

    /**
     * 칸의 포커스가 바뀌었다.
     *
     * @param has    칸에 포커스가 있다
     * @param window 그때 칸의 창이 포커스를 쥐었다
     */
    void view(boolean has, boolean window) {
        view = has;
        this.window = window;
        tell();
    }

    /**
     * 칸의 창 포커스가 바뀌었다 (다른 앱으로 감·돌아옴, 위에 창이 뜸).
     *
     * @param has 창이 포커스를 쥐었다
     */
    void window(boolean has) {
        window = has;
        tell();
    }

    /** 칸이 화면에서 떨어졌다: 더는 받지 않는다 */
    void gone() {
        view = false;
        tell();
    }

    /**
     * 지금 키보드를 받는가.
     *
     * @return 칸에 포커스가 있고 창도 포커스를 쥐었으면 참
     */
    boolean typing() { return now; }

    private void tell() {
        boolean on = view && window;
        if (on == now) return;
        now = on;
        typing.accept(on);
    }
}
