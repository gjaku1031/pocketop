package io.github.gjaku1031.pocketop.ui;

import java.util.List;

/**
 * 타일 격자의 손가락 하나 (#27): 누름과, 꾹 눌러 든 타일. 든 뒤에는 손을 떼도 누름이 되지 않는다.
 * 칸 번호가 아니라 타일 id 로 쥔다: 누르고 있는 사이에 격자가 다시 그려져 그 칸의 타일이 바뀌어도 다른 타일이 눌리지 않게.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class TileTouch {
    /** 손을 뗐을 때 할 일. 둘 다 null 이면 아무 일 없다 */
    record End(String press, String drop) { }

    private static final End NOTHING = new End(null, null);

    private int finger = -1;
    private String pressed, lifted;

    /** 누르고 있는 타일 (없으면 null) */
    String pressed() { return pressed; }

    /** 들고 있는 타일 (없으면 null) */
    String lifted() { return lifted; }

    /** 이 격자를 누르고 있는 손가락 (없으면 -1) */
    int finger() { return finger; }

    /** 첫 손가락이 닿음. id 는 그 자리의 타일(눌리는 빈칸은 격자가 지은 이름), 눌리지 않는 자리면 null */
    void down(int finger, String id) {
        this.finger = finger;
        pressed = id;
        lifted = null;
    }

    /** 손가락이 id 위로 움직임: 들기 전에 타일을 벗어나면 누름이 풀린다. 풀렸으면 true */
    boolean over(String id) {
        if (pressed == null || pressed.equals(id)) return false;
        pressed = null;
        return true;
    }

    /** 꾹 눌렀다: 누르고 있던 타일을 든다. 들었으면 true */
    boolean lift() {
        if (pressed == null) return false;
        lifted = pressed;
        pressed = null;
        return true;
    }

    /** 손을 뗐다. id 는 그 자리의 타일 */
    End up(String id) {
        End e = lifted != null ? new End(null, lifted) : pressed != null && pressed.equals(id) ? new End(pressed, null) : NOTHING;
        cancel();
        return e;
    }

    void cancel() {
        finger = -1;
        pressed = lifted = null;
    }

    /** 격자의 타일이 바뀌었다: 누르거나 들고 있던 것이 사라졌으면 놓는다 */
    void tiles(List<String> ids) {
        if (pressed != null && !ids.contains(pressed) || lifted != null && !ids.contains(lifted)) cancel();
    }
}
