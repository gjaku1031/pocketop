package io.github.gjaku1031.pocketop.screen.monitor;

import io.github.gjaku1031.pocketop.gui.CursorPicture;

/**
 * 커서 레이어: 모니터의 Pocketop 커서를 모니터 창과 따로 떠 있는 작은 레이어로 두고, 마우스가 움직이면 그 자리만 옮긴다.
 * <p>
 * 커서를 모니터 창({@code OverlayView})에 그리면 마우스가 움직이는 동안 프레임마다 창 전체(2560x1440)의 새 버퍼가
 * GPU 를 거쳐 올라간다. SurfaceFlinger 는 그 버퍼의 GPU 완료를 기다리느라 같은 화면의 프레임(문라이트 영상, 우분투 GUI 의
 * zero-copy 레이어)까지 한 박자 늦게 표시한다 (docs/FINDINGS.md F-23). 레이어는 한 번 그려 두고 자리만 옮기므로 버퍼도
 * GPU 도 거치지 않는다.
 * <p>
 * 레이어는 모니터 앱의 화면(SurfaceView) 하나에 붙는다. 어느 앱의 화면인지는 여기서 가리지 않는다: 붙은 곳({@code H})만 기억한다.
 * (옛 모니터 터미널의 빈 화면 cursorHost 는 모니터 터미널과 함께 없앴다.)
 * <p>
 * 여기는 무엇을 언제 시킬지만 정한다 (안드로이드 클래스 없음, 단위 테스트). 실제 레이어는 {@link Sprite} 가 만든다:
 * 운영은 {@link CursorSprite} 의 SurfaceControl. 커서를 레이어에 둘지 오버레이에 그릴지는 Pocketop 커서 module({@link PocketopCursor})이 정한다.
 * 메인 스레드 전용.
 *
 * @param <H> 레이어가 붙는 화면 (운영에서는 SurfaceView)
 */
final class CursorLayer<H> {
    /** 커서 그림을 담은 실제 레이어 하나 (화면의 Surface 하나에 딸린다). 안드로이드의 Surface 와 헷갈리지 않게 이름을 달리했다 */
    public interface Sprite {
        /**
         * Pocketop 화살표를 그 배율로 그린 레이어를 숨긴 채로 만든다.
         *
         * @param scale 화살표 배율 (1 = 기본 크기)
         * @return 만들었으면 true, 못 만들면 false (그 뒤로는 부르지 않는다)
         */
        boolean create(float scale);
        /**
         * 그 그림의 레이어를 (x, y) 로 옮기고 보이거나 숨긴다 (다른 그림은 숨긴다).
         *
         * @param x       커서가 가리키는 자리의 x (모니터 화면 px)
         * @param y       커서가 가리키는 자리의 y (모니터 화면 px)
         * @param visible 보이면 true
         * @param picture null 이면 Pocketop 화살표, 아니면 밖에서 받은 그림(데스크탑의 게스트 그림)
         */
        void place(float x, float y, boolean visible, CursorPicture picture);
        /** 만든 레이어를 없앤다 */
        void release();
    }

    /** 지금 붙어 있는 화면. 없으면 커서를 맡지 않는다 */
    private H host;
    /** 그 화면에 레이어를 만드는 것. 만들기에 실패하면 화면은 그대로인 채 이것만 null 이 된다 */
    private Sprite sprite;
    private boolean created;
    private float scale;
    /** 마지막으로 보낸 자리·그림(null = 화살표)과 보임 (같은 것을 다시 보내지 않는다. 그림은 같은 것(동일성)인지로 가린다) */
    private float x, y;
    private CursorPicture picture;
    private boolean visible;

    /** 지금 붙어 있는 화면 (없으면 null) */
    H host() { return host; }

    /**
     * 지금 커서를 레이어에 둘 수 있는 화면 상태인가. 모니터 앱을 가리지 않는 한 규칙이다: 레이어가 붙은 화면이 있고,
     * 그 화면이 보이고, 상태 글 화면이 그것을 덮지 않았다 — 레이어는 화면의 자식이라 모니터 창(상태 글·모니터 안내) 밑에 깔린다.
     * false 면 레이어를 숨기고 오버레이가 커서를 그린다 ({@link PocketopCursor}).
     *
     * @param hostShown  붙은 화면({@link #host})이 보인다. 붙은 화면이 없으면 무엇을 넘기든 false 다
     * @param coverShown 상태 글 화면이 보인다
     */
    boolean onScreen(boolean hostShown, boolean coverShown) {
        return host != null && hostShown && !coverShown;
    }

    /** 레이어를 붙일 곳이 생겼다 (화면 host 의 Surface 가 생김). 옛 것이 있으면 놓는다 */
    void attach(H host, Sprite s) {
        release();
        this.host = host;
        sprite = s;
    }

    /**
     * 화면 host 의 Surface 가 사라졌다. 지금 붙어 있는 화면이 아니면 아무 일도 없다: 화면이 갈릴 때 새 화면의 Surface 가
     * 먼저 생기고 옛 것이 나중에 사라져도, 새 화면에 만든 레이어를 옛 화면의 알림이 지우지 않는다
     */
    void detach(H host) {
        if (host != this.host) return;
        release();
    }

    private void release() {
        if (sprite != null && created) sprite.release();
        host = null;
        sprite = null;
        created = false;
        visible = false;
    }

    /**
     * 커서를 (x, y) 에 그 그림(null = Pocketop 화살표)으로 보이거나 숨긴다. 레이어가 맡았으면 true — 창에 커서를 그릴 필요가 없다.
     * false 면 레이어가 없으니 부른 쪽이 창에 그린다. 게스트가 그림을 바꾸면 새 그림 객체가 오므로 자리가 같아도 다시 놓는다
     */
    boolean show(float x, float y, boolean visible, float scale, CursorPicture picture) {
        if (sprite == null) return false;
        if (!visible) {
            // 숨은 동안의 이동은 보내지 않는다 (문라이트에서는 마우스가 계속 움직여도 Pocketop 커서는 없다)
            if (this.visible) {
                this.visible = false;
                sprite.place(this.x, this.y, false, this.picture);
            }
            return true;
        }
        if (created && scale != this.scale) {
            sprite.release();
            created = false;
        }
        if (!created) {
            this.scale = scale;
            this.visible = false;
            if (!sprite.create(scale)) {
                // 한 번 안 되면 그 자리에서는 다시 해 보지 않는다: 움직일 때마다 실패를 되풀이하지 않게
                sprite = null;
                return false;
            }
            created = true;
        }
        if (this.visible && x == this.x && y == this.y && picture == this.picture) return true;
        this.x = x;
        this.y = y;
        this.picture = picture;
        this.visible = true;
        sprite.place(x, y, true, picture);
        return true;
    }
}
