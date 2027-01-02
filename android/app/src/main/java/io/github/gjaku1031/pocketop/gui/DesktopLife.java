package io.github.gjaku1031.pocketop.gui;

/**
 * 메인 프로세스가 아는 데스크탑의 지금: 떴는지, 띄운 지 얼마인지, 그만뒀는지, 스스로 끝났는지.
 * 컴포지터가 알리는 상태({@code DesktopCodes.DESKTOP_*})와 이쪽에서 한 일(끄기, Surface 넘기기)을 받아 {@link GuiClient} 가 모니터 안내에 준다.
 * <p>
 * 스스로 끝났는지는 여기서만 안다: 떠 있던 데스크탑이 끄기({@link #quit}) 없이 '띄우는 중' 이나 '그만둠' 이 되면 죽은 것이다.
 * 컴포지터 프로세스째 죽어도 같다 (그쪽의 기억은 함께 사라진다). 시각은 부르는 쪽이 준다 (단위 시험)
 */
final class DesktopLife {
    private boolean up, gaveUp, lost;
    /** 그만 띄운 까닭 ({@code DesktopCodes.DESKTOP_*}). {@link #gaveUp} 일 때만 뜻이 있다 */
    private int how;
    /** 띄우기 시작한 때 (ms). 띄우는 중이 아니면 -1 */
    private long since = -1;

    boolean up() { return up; }

    /** 컴포지터가 그만 띄웠다: 잇달아 끝났거나 ({@link DesktopRestarts}) 아래의 셋 가운데 하나다 */
    boolean gaveUp() { return gaveUp; }

    /** 그만 띄운 까닭이 이 폰에서 켜져 있는 다른 Pocketop 이다 */
    boolean otherApp() { return gaveUp && how == DesktopCodes.DESKTOP_OTHER_APP; }

    /** 그만 띄운 까닭이 누가 우분투를 끈 것이다 */
    boolean ubuntuOff() { return gaveUp && how == DesktopCodes.DESKTOP_UBUNTU_OFF; }

    /** 되풀이해 죽은 것이 아니라 띄우지 못했다 */
    boolean failed() { return gaveUp && how == DesktopCodes.DESKTOP_FAILED; }

    /** 폰의 메모리가 모자라 우분투를 켜지 못했으면 모자란 양 (MB). 아니면 0 */
    int shortMb() { return gaveUp && code() == DesktopCodes.DESKTOP_NO_ROOM ? how >> DesktopCodes.DESKTOP_MB_SHIFT : 0; }

    /** 돌다가 폰의 메모리가 모자라 우분투를 껐다 */
    boolean ranOut() { return gaveUp && how == DesktopCodes.DESKTOP_RAN_OUT; }

    private int code() { return how & (1 << DesktopCodes.DESKTOP_MB_SHIFT) - 1; }

    /** 떠 있던 데스크탑이 스스로 끝났고 아직 다시 뜨지 않았다: 열려 있던 프로그램이 닫혔다 */
    boolean lost() { return lost; }

    /** 띄우기 시작한 뒤 흐른 시간 (ms). 띄우는 중이 아니면 0 */
    long startingMs(long now) { return since < 0 ? 0 : now - since; }

    /** 모니터 Surface 를 넘긴다: 떠 있지 않으면 컴포지터가 띄우기 시작한다. 이미 띄우는 중이면 false */
    boolean surface(long now) {
        if (up || since >= 0) return false;
        starting(now);
        return true;
    }

    /** Surface 를 거뒀다: 보일 곳이 없는 동안은 컴포지터도 다시 띄우지 않으니 '오래 걸림' 으로 세지 않는다 */
    void surfaceGone() { since = -1; }

    /** 데스크탑이 막 깔렸다: 깔리기를 기다린 시간은 띄우는 데 걸린 시간이 아니다. 컴포지터의 '띄우는 중' 은 이보다 늦게 온다 */
    void installed(long now) { if (since >= 0) since = now; }

    void starting(long now) {
        ended();
        gaveUp = false;
        since = now;
    }

    void cameUp() {
        up = true;
        gaveUp = lost = false;
        since = -1;
    }

    /** @param how 까닭: {@code DesktopCodes.DESKTOP_GAVE_UP}·{@code DESKTOP_OTHER_APP}·{@code DESKTOP_UBUNTU_OFF}·{@code DESKTOP_FAILED}·{@code DESKTOP_NO_ROOM}·{@code DESKTOP_RAN_OUT} */
    void stopped(int how) {
        ended();
        gaveUp = true;
        this.how = how;
        if (ubuntuOff()) lost = false;   // 끈 것은 죽은 것이 아니다 (quit 과 같다)
        since = -1;
    }

    /** 사용자나 Pocketop 이 껐다: 죽은 것이 아니다 */
    void quit() {
        up = gaveUp = lost = false;
        since = -1;
    }

    private void ended() {
        lost |= up;
        up = false;
    }
}
