package io.github.gjaku1031.pocketop.gui;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 우분투 데스크탑이 정한 커서 그림 한 장: 게스트(중첩 KWin)가 컴포지터에 {@code wl_pointer.set_cursor} 로 준 그림·기준점,
 * 또는 "숨김". 커서 레이어는 데스크탑 화면에서 Pocketop 화살표 대신 이 그림을 쓴다 — 자리는 여전히 Pocketop 커서 레이어가 받는 즉시
 * 옮기고(F-23·F-29), 그림만 게스트 것이다. 컴포지터가 커서를 출력에 합성하는 길({@code nativeSetCursorComposite})은 쓰지 않는다:
 * 커서가 움직일 때마다 화면 프레임을 다시 만들게 되어 F-23 의 지연이 돌아온다.
 * <p>
 * 원본은 컴포지터의 {@code WaylandCompositor.nativeCursorSnapshot(int[])} (DroidDeck 상류 {@code droiddeck_cursor_snapshot}):
 * {@code [serial, hidden, w, h, hx, hy, 픽셀 w*h…]}. 픽셀은 {@code 0xAARRGGBB} 이고 알파가 곱해져 있다 (wl_shm ARGB8888,
 * dmabuf 는 컴포지터가 B8G8R8A8 로 읽어 같은 꼴). 기준점(hx, hy)은 그림의 왼쪽 위에서 잰 픽셀이다 — 컴포지터가 게스트에
 * 배율 1 로 알리고 {@code set_buffer_scale} 을 받지 않으므로 표면 좌표 = 버퍼 픽셀.
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트). 이 그림을 쓸지는 Pocketop 커서 module({@code PocketopCursor})이 정하고, 비트맵으로 만드는 것은 커서 레이어({@code CursorSprite}):
 * 픽셀·기준점·상자는 문라이트의 PC 커서 그림과 같은 {@link CursorPicture} 다.
 */
public final class GuestCursor extends CursorPicture {
    /** 스냅샷 머리 칸 수 */
    public static final int HEADER = 6;
    /**
     * 넘길 그림의 한 변 상한 (px). Breeze 48px 를 배율 2 로 그려도 96 이다. 이보다 크면 넘기지 않는다 —
     * 메인 프로세스로 가는 oneway Binder 한 번에 싣는 양(상한 128x128 = 64KB)을 묶어 둔다
     */
    public static final int MAX_SIDE = 128;
    /** 스냅샷을 받을 배열 크기: 컴포지터의 상한(CURSOR_MAX_PX = 256x256)까지 받는다 (작으면 네이티브가 아무것도 주지 않는다) */
    public static final int SNAPSHOT_INTS = HEADER + 256 * 256;

    /** 컴포지터가 그림·숨김을 바꿀 때마다 1 씩 는다. 0 = 게스트가 아직 아무것도 정하지 않았다 */
    public final int serial;
    public final boolean hidden;

    private GuestCursor(int serial, boolean hidden, int w, int h, int hotX, int hotY, int[] colors) {
        super(w, h, hotX, hotY, w, h, colors);
        this.serial = serial;
        this.hidden = hidden;
    }

    @NotShown("로그")
    @Override public String toString() { return "serial " + serial + (hidden ? " 숨김" : ""); }

    /**
     * 게스트가 커서를 숨겼다 (set_cursor 에 표면 없음, 커서 표면이 사라짐).
     *
     * @param serial 컴포지터가 그림을 바꿀 때마다 올리는 번호
     * @return 숨김 그림
     */
    public static GuestCursor hidden(int serial) {
        return new GuestCursor(serial, true, 0, 0, 0, 0, new int[0]);
    }

    /**
     * 스냅샷 앞 n 칸을 읽는다.
     *
     * @param snap {@code nativeCursorSnapshot} 이 채운 배열 (머리 다음에 픽셀)
     * @param n    채운 칸 수
     * @return 그림. 꼴이 맞지 않거나(머리가 모자람, 크기가 0·음수·상한 넘음, 픽셀이 모자람) n 이 0 이면 null
     */
    public static GuestCursor parse(int[] snap, int n) {
        if (snap == null || n < HEADER || n > snap.length) return null;
        int serial = snap[0];
        if (snap[1] != 0) return hidden(serial);
        int w = snap[2], h = snap[3];
        if (w <= 0 || h <= 0 || w > MAX_SIDE || h > MAX_SIDE || n < HEADER + w * h) return null;
        int[] c = new int[w * h];
        for (int i = 0; i < c.length; i++) c[i] = unpremultiply(snap[HEADER + i]);
        return new GuestCursor(serial, false, w, h, snap[4], snap[5], c);
    }

    /**
     * 스냅샷 머리만 보고, 넘길 만한 크기인가 (숨김은 늘 넘긴다).
     *
     * @param snap 스냅샷 배열
     * @param n    채운 칸 수
     * @return 넘길 만하면 true
     */
    public static boolean sendable(int[] snap, int n) {
        if (snap == null || n < HEADER) return false;
        return snap[1] != 0 || (snap[2] > 0 && snap[3] > 0 && snap[2] <= MAX_SIDE && snap[3] <= MAX_SIDE);
    }

    /** 알파가 곱해진 0xAARRGGBB → 곱하지 않은 것 */
    static int unpremultiply(int p) {
        int a = p >>> 24;
        if (a == 0) return 0;
        if (a == 255) return p;
        int r = Math.min(255, ((p >> 16) & 0xff) * 255 / a);
        int g = Math.min(255, ((p >> 8) & 0xff) * 255 / a);
        int b = Math.min(255, (p & 0xff) * 255 / a);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /**
     * 데스크탑 화면의 픽셀 하나에 게스트 출력의 픽셀이 몇인가: 화면(SurfaceView) 너비 / 컴포지터 출력 너비.
     * 지금은 컴포지터가 화면 크기 그대로 출력을 만들어 1 이다.
     *
     * @param viewW   화면(SurfaceView) 너비 (px)
     * @param outputW 컴포지터 출력 너비 (px)
     * @return 배율, 모르는 값이면 1
     */
    public static float scale(int viewW, int outputW) {
        if (viewW <= 0 || outputW <= 0) return 1f;
        return viewW / (float) outputW;
    }
}
