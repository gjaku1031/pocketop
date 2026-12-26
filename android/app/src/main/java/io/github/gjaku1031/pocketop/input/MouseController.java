package io.github.gjaku1031.pocketop.input;

import android.view.MotionEvent;

import io.github.gjaku1031.pocketop.moonlight.StreamInput;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 포인터 캡처된 상대 이동 마우스 → 모니터 위 커서. 데스크탑은 컴포지터로, 문라이트는 스트림 PC 로.
 * 모니터 안내 화면(데스크탑이 아직 없음, ADR-0031 결정 3)에서는 Pocketop 커서만 움직인다: 누를 것이 없다.
 * 모니터 모달이 떠 있는 동안은 어느 앱으로도 가지 않고 Pocketop 커서와 모달의 버튼만 움직인다 ({@link Host#modal})
 */
public class MouseController {
    /** 모니터 화면 쪽: 크기와 마우스가 갈 곳 */
    public interface Host {
        /** @return 모니터 화면의 너비 (px). 아직 배치되지 않았으면 0 */
        int viewWidth();
        /** @return 모니터 화면의 높이 (px). 아직 배치되지 않았으면 0 */
        int viewHeight();
        /**
         * 커서의 자리·보임이 바뀌었을 수 있다. 그릴 곳(커서 레이어 / 모니터 창의 오버레이)은 Pocketop 커서 module 이 정한다
         * ({@code PocketopCursor.update}): 커서 레이어가 맡는 동안 모니터 창은 다시 그리지 않는다 (F-23)
         */
        void cursorMoved();
        /** @return 모니터에 우분투 GUI 앱(데스크탑)이 떠 있으면 그 연결, 아니면 null */
        default io.github.gjaku1031.pocketop.gui.GuiClient gui() { return null; }
        /** GUI 클릭 직전: 조합 중인 한글을 확정 (다른 입력란으로 넘어가지 않게) */
        default void guiBeforeClick() { }
        /** @return 모니터 앱이 문라이트면 스트림 PC 로 가는 입력, 아니면 null */
        default StreamInput stream() { return null; }
        /** @return 문라이트 영상이 그려진 사각형 (모니터 좌표) */
        default android.graphics.Rect streamRect() { return new android.graphics.Rect(); }
        /**
         * Pocketop 커서를 보일 수 있나 (규칙은 입력 잡기 module {@code InputCapture.pocketopCursor}: 마우스 잡기 && 문라이트 PC 커서가 아님).
         * 기본은 잡은 채로 본다 (시험의 가짜 화면)
         *
         * @return 보일 수 있으면 true
         */
        default boolean pocketopCursor() { StreamInput s = stream(); return s == null || s.pocketopCursor(); }
        /**
         * 모니터 모달의 마우스 쪽 (결정 41). 떠 있는 동안 이동·버튼·휠은 데스크탑과 스트림 PC 로 가지 않는다
         *
         * @return 모니터 모달이 떠 있으면 그 마우스 쪽, 아니면 null
         */
        default Modal modal() { return null; }
        /**
         * 폰 출력(폰 화면을 데스크탑의 둘째 출력으로)의 마우스 쪽.
         *
         * @return 두 출력에 걸친 마우스 자리. 없으면 null: 마우스는 모니터 안에서만 움직인다
         */
        default io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer phoneOutput() { return null; }
    }

    /** 모니터 모달의 마우스 쪽: 왼쪽 버튼의 누름과 뗌. (x, y) = 그때의 Pocketop 커서 자리 (모니터 px) */
    public interface Modal {
        /**
         * 왼쪽 버튼을 눌렀거나 뗐다.
         *
         * @param x    그때의 Pocketop 커서 x (모니터 px)
         * @param y    그때의 Pocketop 커서 y (모니터 px)
         * @param down 눌렀으면 true, 뗐으면 false
         */
        void button(float x, float y, boolean down);
    }

    final Host host;
    public float x = 200, y = 200;
    /** Pocketop 커서가 보인다. 쓰는 곳은 {@link #updateCursor} 하나 */
    private boolean visible;
    public float sensitivity = 1.6f;

    /**
     * 커서를 (0, 0) 에 숨긴 채로 만든다. 메인 스레드에서만 쓴다.
     *
     * @param host 모니터 화면 쪽
     */
    public MouseController(Host host) { this.host = host; }

    /** @return Pocketop 커서가 보이는가 ({@link #updateCursor} 가 정한 것) */
    public boolean visible() { return visible; }

    /** Pocketop 커서 보임을 규칙({@link Host#pocketopCursor})대로 다시 정한다. 커서가 움직였을 때·잡기나 문라이트 커서가 바뀌었을 때 */
    public void updateCursor() {
        // 마우스가 폰 출력으로 넘어가 있으면 모니터의 커서는 숨긴다 (폰 화면이 제 커서를 그린다). 모니터 모달이 떠 있으면 보인다:
        // 마우스는 모달의 버튼을 가리킨다
        visible = host.pocketopCursor() && (host.modal() != null || !onPhone());
    }

    /** 마우스가 폰 출력 위에 있다 */
    private boolean onPhone() {
        io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer p = host.phoneOutput();
        return p != null && p.onPhone();
    }

    /**
     * 디버그 {@code gui click·rclick}: 커서를 그 자리로. 보임은 규칙대로 (문라이트 PC 커서 모드면 숨긴 채).
     *
     * @param px 커서 x (모니터 px)
     * @param py 커서 y (모니터 px)
     */
    public void pointAt(float px, float py) {
        x = px;
        y = py;
        updateCursor();
    }

    int lastButtons;
    /** 갈 곳이 바뀔 때 누르고 있던 버튼 ({@link #retarget}): 손을 뗄 때까지 없는 것으로 친다 */
    private int stale;

    /**
     * 마우스가 갈 곳이 곧 바뀌거나 (모니터 모달이 뜨거나 닫힌다, 모니터 앱을 바꾼다) 뗌이 오지 않게 된다 (마우스를 놓는다). 바뀌기 전에 부른다: 누르고 있던 버튼을 지금 갈 곳에서 떼고,
     * 손을 뗄 때까지 새 곳에는 누른 것으로 치지 않는다. 그러지 않으면 끌던 버튼이 게스트에 눌린 채 남고, 모달이 뜨기 전에 누른
     * 버튼이 모달의 버튼을 누른다
     */
    public void retarget() {
        int held = lastButtons;
        if (held == 0) return;
        if (host.modal() == null) {
            StreamInput s = host.stream();
            io.github.gjaku1031.pocketop.gui.GuiClient g = s == null ? host.gui() : null;
            if (s != null) streamMove(s, 0, 0, 0);
            else if (g != null) guiMove(g, 0, 0, 0);
        }
        lastButtons = 0;
        stale = held;
    }

    /**
     * 마우스 지연 재기 ({@link MouseLag}): 이동 하나가 들어온 때와 그 처리가 끝난 때를 받는 곳. 그 사이에 나간 커서 갱신이
     * 그 이동의 것이다. 재지 않을 때는 받는 쪽이 바로 돌아간다
     */
    public interface Trace {
        /**
         * 이동 하나가 들어왔다 (처리하기 전).
         *
         * @param eventNs  사건 시각 (커널이 찍은 것, CLOCK_MONOTONIC ns). 묶여 온 사건이면 마지막 것
         * @param oldestNs 묶여 온 사건의 첫 것 (하나면 eventNs 와 같다)
         * @param samples  묶인 사건 수: 안드로이드가 박자에 모아 넘기면 여럿이다
         * @param real     진짜 마우스. false 는 원 그리기 (사건 시각은 그 박자의 시각)
         */
        void moved(long eventNs, long oldestNs, int samples, boolean real);
        /**
         * 그 이동의 처리가 끝났다. 커서는 늘 이 자리에 그린다.
         *
         * @param x 이동 뒤의 Pocketop 커서 x (모니터 px)
         * @param y 이동 뒤의 Pocketop 커서 y (모니터 px)
         */
        void done(float x, float y);
        /**
         * 진짜 마우스의 버튼 상태가 바뀌었다 (클릭 자리 재기).
         *
         * @param eventNs 사건 시각 (CLOCK_MONOTONIC ns)
         * @param buttons 바뀐 뒤의 상태 (MotionEvent.BUTTON_* 비트)
         * @param x       그때의 Pocketop 커서 x = 클릭·끌기가 가는 자리 (모니터 px)
         * @param y       그때의 Pocketop 커서 y (모니터 px)
         */
        default void buttons(long eventNs, int buttons, float x, float y) { }
    }

    /** 없으면 재지 않는다 */
    public Trace trace;

    /**
     * 포인터 캡처된 진짜 마우스 한 사건을 받는다: 이동·버튼·휠을 지금 갈 곳(모달·스트림 PC·데스크탑)으로.
     *
     * @param ev 포인터 캡처로 받은 사건
     */
    public void onCapturedEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            captured(true, 0, 0, lastButtons, ev.getAxisValue(MotionEvent.AXIS_VSCROLL), ev.getAxisValue(MotionEvent.AXIS_HSCROLL));
            return;
        }
        // 상대 이동 (캡처 모드에서는 getX/getY 가 이동량)
        float dx = ev.getX(), dy = ev.getY();
        int history = ev.getHistorySize();
        for (int i = 0; i < history; i++) { dx += ev.getHistoricalX(i); dy += ev.getHistoricalY(i); }
        moved(eventNs(ev, -1), eventNs(ev, history > 0 ? 0 : -1), history + 1, dx, dy, ev.getButtonState());
    }

    /**
     * 진짜 마우스의 이동·버튼 사건 하나 (MotionEvent 를 푼 것). 재는 중이면({@link #trace}) 이동의 앞뒤와, 버튼이 바뀌었으면 그때의
     * 자리를 알린다 — 버튼 줄은 이동 줄 뒤다 (그 사건의 이동까지 한 자리에서 눌렸다)
     */
    void moved(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons) {
        Trace t = dx != 0 || dy != 0 ? trace : null;
        int was = lastButtons;
        if (t != null) t.moved(eventNs, oldestNs, samples, true);
        captured(false, dx, dy, buttons, 0, 0);
        if (t != null) t.done(x, y);
        if (lastButtons != was && trace != null) trace.buttons(eventNs, lastButtons, x, y);
    }

    /**
     * 입력 상주가 읽은 마우스의 이동과 버튼 상태 (ADR-0037, {@code shellinput.ShellMouse}): 포인터 캡처로 받은 것과 같은 입구로 넣는다.
     * 모니터 모달·지연 재기·원 그리기 멈춤을 같이 탄다. 값의 뜻은 {@link Trace#moved} 와 같다 (samples 는 이동이 없으면 0)
     *
     * @param eventNs  사건 시각 (CLOCK_MONOTONIC ns), 묶여 온 사건이면 마지막 것
     * @param oldestNs 묶여 온 사건의 첫 것
     * @param samples  묶인 사건 수, 이동이 없으면 0
     * @param dx       가로 이동 (마우스 단위)
     * @param dy       세로 이동 (마우스 단위)
     * @param buttons  버튼 상태 (MotionEvent.BUTTON_* 비트)
     */
    public void shellMoved(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons) {
        moved(eventNs, oldestNs, samples, dx, dy, buttons);
    }

    /**
     * 입력 상주가 읽은 휠: 포인터 캡처의 휠과 같은 입구로.
     *
     * @param vertical   세로 칸 수 (위가 양수)
     * @param horizontal 가로 칸 수 (오른쪽이 양수)
     */
    public void shellWheel(float vertical, float horizontal) { captured(true, 0, 0, lastButtons, vertical, horizontal); }

    /** 사건 시각 (ns). history < 0 이면 마지막 것, 아니면 묶인 것 가운데 그 차례. 안드로이드 14 전에는 ms 단위로만 읽힌다 */
    private static long eventNs(MotionEvent ev, int history) {
        if (io.github.gjaku1031.pocketop.capability.Api.android14())
            return history < 0 ? ev.getEventTimeNanos() : ev.getHistoricalEventTimeNanos(history);
        return (history < 0 ? ev.getEventTime() : ev.getHistoricalEventTime(history)) * 1_000_000L;
    }

    /**
     * 명령 {@code input click}·{@code input move}: 커서를 모니터의 그 자리에 놓고 데스크탑에 알린다. 이동량이 아니라 자리를 바로 찍는다:
     * 마우스가 폰 출력 위에 있으면 모니터로 돌아오고, 감도의 소수 오차도 없다. 버튼은 지금 상태 그대로. 메인 스레드에서 부른다
     *
     * @param tx 갈 자리 x (모니터 px, 화면 밖이면 가장자리)
     * @param ty 갈 자리 y (모니터 px, 화면 밖이면 가장자리)
     * @return 놓았으면 true. 모니터 화면이 없거나 아직 배치되지 않아 자리를 정할 수 없으면 아무것도 하지 않고 false
     */
    public boolean inject(float tx, float ty) {
        if (!sized()) return false;
        stopCircle("명령");
        io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer p = host.phoneOutput();
        if (p != null) p.toMonitor();
        x = tx;
        y = ty;
        keepInside(host.viewWidth(), host.viewHeight());
        io.github.gjaku1031.pocketop.gui.GuiClient g = host.modal() == null && host.stream() == null ? host.gui() : null;
        if (g != null) placePointer(g);
        updateCursor();
        host.cursorMoved();
        return true;
    }

    /**
     * 명령 {@code input click}: 버튼 하나를 누르거나 뗀다. 진짜 마우스와 같은 입구({@link #captured})로, 다른 버튼은 지금 상태 그대로. 메인 스레드에서 부른다.
     * @param mask {@code MotionEvent.BUTTON_PRIMARY}·{@code BUTTON_SECONDARY}·{@code BUTTON_TERTIARY}
     * @param down 누름이면 true, 뗌이면 false
     */
    public void press(int mask, boolean down) {
        captured(false, 0, 0, down ? (lastButtons | stale | mask) : ((lastButtons | stale) & ~mask), 0, 0);
    }

    /** 진짜 마우스 (MotionEvent 를 푼 것, 단위 테스트는 여기로). 원을 그리는 중에 사람이 움직이거나 누르면 원을 멈춘다: 사람 입력이 이긴다 */
    void captured(boolean scroll, float dx, float dy, int buttons, float v, float h) {
        // 갈 곳이 바뀔 때 누르고 있던 버튼은 뗄 때까지 없는 것이다 ({@link #retarget}). 휠 사건에는 버튼의 지금 상태가 없다
        if (!scroll) { stale &= buttons; buttons &= ~stale; }
        if (circle != null && (scroll || dx != 0 || dy != 0 || buttons != lastButtons)) stopCircle("진짜 마우스");
        if (scroll) wheel(v, h);
        else relative(dx, dy, buttons);
    }

    /**
     * 상대 이동과 버튼 상태: 진짜 마우스와 원 그리기({@link #circle})가 같이 지나는 입구.
     * 데스크탑은 컴포지터로, 문라이트는 스트림 PC 로, 그 밖(모니터 안내)은 Pocketop 커서만
     */
    void relative(float dx, float dy, int buttons) { relative(dx, dy, buttons, true); }

    /** real = 진짜 마우스. 원 그리기(false)는 커서의 보임을 그대로 둔다 (숨긴 커서를 되살리지 않는다) */
    private void relative(float dx, float dy, int buttons, boolean real) {
        Modal m = host.modal();
        if (m != null) { modalMove(m, dx, dy, buttons); if (real) updateCursor(); host.cursorMoved(); return; }
        StreamInput s = host.stream();
        if (s != null) { streamMove(s, dx, dy, buttons); if (real) updateCursor(); host.cursorMoved(); return; }
        io.github.gjaku1031.pocketop.gui.GuiClient g = host.gui();
        if (g != null) { guiMove(g, dx, dy, buttons); if (real) updateCursor(); host.cursorMoved(); return; }
        if (dx != 0 || dy != 0) moveBy(dx, dy);
        lastButtons = buttons;
        if (real) updateCursor();
        host.cursorMoved();
    }

    /**
     * 모니터 모달이 떠 있다: Pocketop 커서만 움직이고, 왼쪽 버튼의 누름과 뗌을 그 자리와 함께 모달에 알린다. 다른 버튼은 삼킨다.
     * 모달이 그 답으로 닫히며 {@link #retarget} 을 부를 수 있어 버튼 상태를 먼저 적는다. 폰 출력 위에 있던 마우스는 움직이면 모니터로
     * 온 것이다: 모달이 닫힌 뒤에도 커서는 옮겨 둔 자리에 있다. 움직이지 않았으면(키보드로 답함) 폰 위의 자리로 돌아간다
     */
    private void modalMove(Modal m, float dx, float dy, int buttons) {
        if (dx != 0 || dy != 0) {
            io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer p = host.phoneOutput();
            if (p != null) p.toMonitor();
            moveBy(dx, dy);
        }
        int changed = buttons ^ lastButtons;
        lastButtons = buttons;
        if ((changed & MotionEvent.BUTTON_PRIMARY) != 0) m.button(x, y, (buttons & MotionEvent.BUTTON_PRIMARY) != 0);
    }

    /** 휠 (v 는 AXIS_VSCROLL 위로 양수, h 는 AXIS_HSCROLL). 모니터 안내와 모니터 모달에서는 갈 곳이 없다 */
    void wheel(float v, float h) {
        if (host.modal() != null) { updateCursor(); host.cursorMoved(); return; }
        StreamInput s = host.stream();
        if (s != null) { s.wheel(v, h); updateCursor(); host.cursorMoved(); return; }
        io.github.gjaku1031.pocketop.gui.GuiClient g = host.gui();
        if (g != null) { placePointer(g); g.axis(Math.round(-v * 120), Math.round(h * 120)); updateCursor(); host.cursorMoved(); return; }
        updateCursor();
        host.cursorMoved();
    }

    /**
     * Pocketop 커서를 w x h 안으로 들인다 (해상도가 줄었다, Pocketop 커서 module 이 부른다). 그러지 않으면 다음 이동까지 화면 밖에
     * 있어 보이지 않는다. 데스크탑·PC 로는 보내지 않는다: 다음 이동이나 누름·휠이 들인 자리에서 간다
     *
     * @param w 새 너비 (px)
     * @param h 새 높이 (px)
     */
    public void keepInside(int w, int h) {
        x = Math.max(0, Math.min(w - 1, x));
        y = Math.max(0, Math.min(h - 1, y));
    }

    /**
     * 모니터 화면의 크기를 안다. 모니터가 빠졌으면 1, 새 모니터 화면이 배치되기 전에는 0 이다. 그 크기 안으로 들이면 커서가 왼쪽 위 끝으로
     * 튀고 데스크탑에도 그 자리가 간다: 크기를 모르는 동안은 커서를 있던 자리에 둔다
     */
    private boolean sized() { return host.viewWidth() > 1 && host.viewHeight() > 1; }

    /** Pocketop 커서를 이동량 × 감도만큼 옮긴다 (모니터 밖으로 나가지 않게). 크기를 모르면 그대로 둔다 */
    private void moveBy(float dx, float dy) {
        if (!sized()) return;
        x = Math.max(0, Math.min(host.viewWidth() - 1, x + dx * sensitivity));
        y = Math.max(0, Math.min(host.viewHeight() - 1, y + dy * sensitivity));
    }

    /**
     * 데스크탑의 포인터를 보이는 커서의 자리로 (누름과 휠의 바로 앞). 커서는 데스크탑에 알리지 않고도 옮겨진다: 모니터 모달 위에서 움직임,
     * 해상도가 줄어 안으로 들임, 컴포지터가 새로 뜸. 그대로 누르면 보이는 곳이 아니라 앞서 보낸 자리에 들어간다
     */
    private void placePointer(io.github.gjaku1031.pocketop.gui.GuiClient g) {
        io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer p = host.phoneOutput();
        boolean phone = p != null && p.onPhone();
        int px = (int) (phone ? p.phoneX() : x), py = (int) (phone ? p.phoneY() : y);
        if (g.pointerAt(phone, px, py)) return;
        if (phone) g.phoneTouch(2, px, py);
        else g.move(px, py);
    }

    /** 안드로이드 버튼 → 데스크탑의 evdev 버튼. 이동마다 지나는 길이라 한 번만 만든다 */
    private static final int[][] GUI_BUTTONS = {{MotionEvent.BUTTON_PRIMARY, io.github.gjaku1031.pocketop.gui.GuiClient.BTN_LEFT},
            {MotionEvent.BUTTON_SECONDARY, io.github.gjaku1031.pocketop.gui.GuiClient.BTN_RIGHT},
            {MotionEvent.BUTTON_TERTIARY, io.github.gjaku1031.pocketop.gui.GuiClient.BTN_MIDDLE},
            {MotionEvent.BUTTON_BACK, io.github.gjaku1031.pocketop.gui.GuiClient.BTN_SIDE},
            {MotionEvent.BUTTON_FORWARD, io.github.gjaku1031.pocketop.gui.GuiClient.BTN_EXTRA}};

    /** 우분투 GUI 앱: 커서 위치(모니터 픽셀)·버튼을 그대로 컴포지터로 */
    void guiMove(io.github.gjaku1031.pocketop.gui.GuiClient g, float dx, float dy, int buttons) {
        if (dx != 0 || dy != 0) {
            // 폰 출력이 켜져 있으면 두 출력에 걸쳐 옮긴다: 맞닿은 가장자리에서 폰으로 넘어가고 돌아온다.
            // 폰 위에 있는 동안 모니터 자리(x, y)는 넘어간 곳에 그대로 둔다. 버튼과 휠은 컴포지터가 포인터가 있는 출력으로 보낸다
            io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer p = host.phoneOutput();
            io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer.Spot s =
                    p == null ? null : p.move(x, y, dx * sensitivity, dy * sensitivity);
            if (s == null) {
                moveBy(dx, dy);
                if (sized()) g.move((int) x, (int) y);
            } else if (s.phone) {
                g.phoneTouch(2, (int) s.x, (int) s.y);
            } else {
                x = s.x;
                y = s.y;
                g.move((int) x, (int) y);
            }
        }
        int changed = buttons ^ lastButtons;
        if ((changed & buttons) != 0) {
            host.guiBeforeClick();
            placePointer(g);
        }
        for (int[] mb : GUI_BUTTONS) if ((changed & mb[0]) != 0) g.button(mb[1], (buttons & mb[0]) != 0);
        lastButtons = buttons;
    }

    /** 안드로이드 버튼 → 스트림 PC 의 버튼. 옆 버튼(뒤로·앞으로)은 X1·X2 */
    private static final int[][] STREAM_BUTTONS = {{MotionEvent.BUTTON_PRIMARY, StreamInput.BUTTON_LEFT},
            {MotionEvent.BUTTON_SECONDARY, StreamInput.BUTTON_RIGHT}, {MotionEvent.BUTTON_TERTIARY, StreamInput.BUTTON_MIDDLE},
            {MotionEvent.BUTTON_BACK, StreamInput.BUTTON_X1}, {MotionEvent.BUTTON_FORWARD, StreamInput.BUTTON_X2}};

    /**
     * 문라이트: 스트림 PC 로. 상대 모드 하나: Pocketop 커서는 그 자리에 두고 이동량을 감도 없이 그대로 보낸다
     * (PC 커서가 움직인다).
     */
    void streamMove(StreamInput s, float dx, float dy, int buttons) {
        if (dx != 0 || dy != 0) s.moveBy(dx, dy);
        int changed = buttons ^ lastButtons;
        for (int[] mb : STREAM_BUTTONS) if ((changed & mb[0]) != 0) s.button(mb[1], (buttons & mb[0]) != 0);
        lastButtons = buttons;
    }

    // ================= 원 그리기 (디버그 debug mouse circle) =================

    /** 박자를 주는 곳. 진짜는 메인 스레드의 Choreographer(폰 박자), 시험은 가짜 */
    public interface Frames {
        /**
         * 다음 박자에 한 번 부른다.
         *
         * @param frame 그 박자의 시각(ns)을 받는 것
         */
        void next(java.util.function.LongConsumer frame);
    }

    Frames frames = f -> android.view.Choreographer.getInstance().postFrameCallback(f::accept);
    private MouseCircle circle;

    /**
     * 원 그리기를 시작한다 (돌던 것은 새것으로 바꾼다). 박자마다 원 위의 다음 자리까지의 이동을 진짜 마우스와 같은
     * 입구({@link #relative})로 넣는다: 우분투 GUI 는 컴포지터 move, 문라이트는 스트림 PC, 커서는 커서 레이어 cursorMoved.
     * 버튼은 지금 상태 그대로 (누르지 않는다). show 가 false 면 커서의 보임을 바꾸지 않는다 (마우스 잡기를 끈 채 숨긴 커서를 되살리지 않는다).
     * true 면 진짜 마우스가 움직였을 때처럼 보인다 (문라이트는 PC 커서라 숨긴다).
     * 메인 스레드에서 부른다. Activity 가 사라지거나 마우스 잡기를 끄거나 모니터 앱을 바꾸면 부르는 쪽이 {@link #stopCircle} 한다.
     * <p>
     * 첫 박자에 커서를 원의 시작 자리(모니터 가운데 + 반지름, 가운데 높이)로 한 번에 옮긴다: 커서가 모서리 근처면 원이 화면 끝에
     * 걸려 납작해진다. 첫 박자까지 미루는 것은 모니터 화면이 아직 배치되지 않았을 수 있어서다 (크기 0, 디버그 인텐트로 막 뜬 때).
     * 그때도 크기가 없으면 옮기지 않고 그 자리에서 돈다. 문라이트는 PC 커서 자리를 모르므로 옮기지 않는다
     *
     * @param c    원 궤적
     * @param show false 면 커서의 보임을 바꾸지 않는다
     */
    public void circle(MouseCircle c, boolean show) {
        circle = c;
        placed = false;
        if (show) {
            updateCursor();
            host.cursorMoved();
        }
        frames.next(t -> circleFrame(c, t));
    }

    /** 이번 원의 시작 자리로 옮겼나 (첫 박자에) */
    private boolean placed;

    private void place(MouseCircle c) {
        if (streamRelative() || !sized()) return;
        float k = gain();
        float sx = Math.min(host.viewWidth() - 1, host.viewWidth() / 2f + (float) c.radius), sy = host.viewHeight() / 2f;
        if (sx != x || sy != y) relative((sx - x) / k, (sy - y) / k, lastButtons, false);
    }

    /** 문라이트 (상대 모드 하나): 이동량이 감도 없이 PC 로 간다 */
    private boolean streamRelative() { return host.stream() != null; }

    /** 감도 (0 이하로 잘못 들어와도 나누지 않게) */
    private float gain() { return sensitivity > 0 ? sensitivity : 1; }

    /**
     * 원 그리기가 돌고 있으면 멈춘다.
     *
     * @param why 멈춘 까닭 (로그)
     * @return 돌고 있었으면 true
     */
    public boolean stopCircle(@NotShown("로그") String why) {
        MouseCircle c = circle;
        if (c == null) return false;
        circle = null;
        android.util.Log.i(LOG_TAG, "mouse circle 멈춤 (" + why + ", " + c.steps() + " 박자)");
        return true;
    }

    /** @return 원 그리기가 도는 중인가 */
    public boolean circling() { return circle != null; }

    private void circleFrame(MouseCircle c, long frameNanos) {
        if (circle != c) return;   // 멈췄거나 새 원으로 바뀜
        if (!placed) { placed = true; place(c); }
        float[] d = c.step(frameNanos);
        // 반지름이 모니터 px 이 되게: 감도를 곱하는 길은 감도로 나눠 넣는다. 문라이트는 감도 없이 PC 로 가므로 그대로
        float k = streamRelative() ? 1 : gain();
        if (d != null && (d[0] != 0 || d[1] != 0)) {
            Trace t = trace;
            if (t != null) t.moved(frameNanos, frameNanos, 1, false);
            relative(d[0] / k, d[1] / k, lastButtons, false);
            if (t != null) t.done(x, y);
        }
        if (d == null || c.done()) {
            circle = null;
            android.util.Log.i(LOG_TAG, "mouse circle 끝 (" + c.describe() + ", " + c.steps() + " 박자)");
            return;
        }
        frames.next(t -> circleFrame(c, t));
    }

    /** PocketopActivity.TAG 와 같다 (디버그 명령의 답 줄과 같이 보이게) */
    private static final String LOG_TAG = "Pocketop";

    /** 문라이트: Pocketop 마우스의 지금 자리를 StreamInput 에 알린다 (PC 로는 보내지 않는다: PC 커서 확인이 PC 커서를 거기 둔다) */
    public void syncStream() {
        StreamInput s = host.stream();
        if (s == null) return;
        android.graphics.Rect r = host.streamRect();
        s.pocketopSpot(x, y, r.left, r.top, r.width(), r.height());
    }
}
