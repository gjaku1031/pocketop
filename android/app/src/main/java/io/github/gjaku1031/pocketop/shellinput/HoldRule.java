package io.github.gjaku1031.pocketop.shellinput;

import java.util.HashSet;
import java.util.Set;

/**
 * 셸 길의 주인이 정하는 것 (ADR-0037): 모니터 화면이 바란 종류를 지금 쥐어도 되는지, 키보드와 마우스가 어디로 가는지. 안드로이드를
 * 모르는 순수한 값이다 (JVM 시험). 서비스와 함께 사는 {@link ShellInput} 이 하나 쥔다: Activity 가 바뀌어도 이어진다.
 * <p>
 * <b>폰 화면이 켜져 있고 잠기지 않았을 때만 쥔다</b>. 잠금 화면은 폰의 것이라 비밀번호를 키보드로 칠 수 있어야 하고,
 * 꺼진 화면은 키보드로 깨울 수 있어야 한다. 폰에 글을 받는 창이 떠 있는 동안도 놓는다 ({@link #typing}).
 * 바란 종류는 그대로 적어 둔다: 풀리거나 닫히면 다시 쥔다.
 */
final class HoldRule {
    /** 키보드와 마우스가 가는 곳 */
    enum Where {
        /** 말할 것이 없다: 길을 꺼 두었거나 모니터 화면이 없다 */
        NONE,
        /** 둘 다 모니터로 */
        MONITOR,
        /** 사용자가 키보드를 놓았다: 마우스만 모니터로 */
        MOUSE_ONLY,
        /** 사용자가 마우스를 놓았다: 키보드만 모니터로 */
        KEYBOARD_ONLY,
        /** 사용자가 둘 다 놓았다 */
        PHONE,
        /** 폰 화면이 꺼졌거나 잠겼다 */
        LOCKED,
        /** 폰에 글이나 비밀번호를 받는 창이 떠 있다 */
        TYPING,
        /** 입력 상주에 붙지 못했다: 안드로이드가 주는 길이라 앞에 있는 앱으로 간다 */
        FOREGROUND
    }

    private int wanted;
    private boolean open = true;
    /** 글을 받고 있는 창. 수가 아니라 누구인지 적는다: 화면이 바뀔 때 새 화면의 창이 뜬 뒤에 옛 화면이 제 것을 닫는다 */
    private final Set<Object> typing = new HashSet<>();

    /** 모니터 화면이 바란 종류 ({@link InputWire#HOLD} 의 비트, 0 = 없음) */
    void wanted(int kinds) { wanted = kinds; }
    int wanted() { return wanted; }

    /** 폰 화면의 지금. 쥐어도 되는지가 바뀌었으면 true */
    boolean phone(boolean screenOn, boolean locked) {
        boolean now = screenOn && !locked, changed = now != open;
        open = now;
        return changed;
    }

    /**
     * 폰에 글을 받는 창이 떴다·닫혔다. 떠 있는 동안 키보드와 마우스는 폰의 것이다: 이 길은 포커스를 보지 않아, 쥔 채 두면 친 글과
     * 비밀값이 모니터 앱으로 간다. 쥐어도 되는지가 바뀌었으면 true
     */
    boolean typing(Object who, boolean up) {
        boolean was = typing.isEmpty();
        if (up) typing.add(who); else typing.remove(who);
        return was != typing.isEmpty();
    }

    /** 지금 쥘 종류 */
    int kinds() { return open && typing.isEmpty() ? wanted : 0; }

    /**
     * 셸 길을 쓰려 해도 되나. 기본이 켬이므로 무선 디버깅을 허락하지 않은 폰에서는 꺼 둔 것과 같아야 한다: 띄워 보지도 알리지도 않는다.
     * @param on       설정이 켜져 있다
     * @param use      무선 디버깅을 쓰기로 했다
     * @param paired   페어링되어 있다
     * @param launched 띄운 상주가 남아 있을 수 있다: 페어링이 풀린 뒤에도 그것에는 붙는다
     */
    static boolean ready(boolean on, boolean use, boolean paired, boolean launched) { return on && use && (paired || launched); }

    Where where(boolean on, boolean connected) {
        if (!on || wanted == 0) return Where.NONE;
        if (!connected) return Where.FOREGROUND;
        if (!open) return Where.LOCKED;
        if (!typing.isEmpty()) return Where.TYPING;
        boolean keyboard = (wanted & InputWire.KEYBOARD) != 0, mouse = (wanted & InputWire.MOUSE) != 0;
        return keyboard ? mouse ? Where.MONITOR : Where.KEYBOARD_ONLY : mouse ? Where.MOUSE_ONLY : Where.PHONE;
    }

    /**
     * 짧은 토스트로도 알릴 바뀜인가: 사용자가 단축키를 눌렀거나, 모니터로 가던 것이 끊겼다. 화면이 잠기고 풀리는 것과 모니터를 꽂고
     * 빼는 것은 사용자가 한 일에 따라오는 것이라 알림 글만 고친다
     */
    static boolean toast(Where was, Where now, boolean chord) {
        if (now == was || now == Where.NONE) return false;
        return chord || now == Where.FOREGROUND && (was == Where.MONITOR || was == Where.MOUSE_ONLY || was == Where.KEYBOARD_ONLY);
    }
}
