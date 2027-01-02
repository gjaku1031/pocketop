package io.github.gjaku1031.pocketop.gui;

import static io.github.gjaku1031.pocketop.gui.DesktopCodes.*;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;
import android.view.Surface;

/**
 * 데스크탑 서비스가 메인 프로세스에서 받는 쪽: {@link GuiClient} 가 실은 값을 꺼내 아래 메서드로 부른다. 싣는 꼴은 여기와 {@link GuiClient}
 * 두 곳뿐이고, 받아서 무엇을 하는지는 판마다의 {@link GuiService} 에 있다.
 * <p>
 * 모두 Binder 스레드에서 불린다. 메인이 답을 기다리는 것(동기)은 {@link #surface}·{@link #refresh}·{@link #clear}·{@link #desktopWanted}·
 * {@link #phoneSize}·{@link #phoneSurface} 여섯이고 나머지는 순서만 지켜진다. Surface 를 거두는 둘({@link #clear}, null 을 받은 {@link #phoneSurface})은
 * 다른 스레드에 맡기고 먼저 돌아오면 안 된다: 메인은 답을 받자마자 그 Surface 를 없앤다. 몸이 빈 것은 그 일이 없는 판이 있어서다
 */
abstract class DesktopStub extends Binder {
    /**
     * 모니터의 Surface 를 받는다.
     *
     * @param s  모니터 창의 Surface. 꺼내지 못했으면 null
     * @param w  너비 (px)
     * @param h  높이
     * @param hz 바라는 주사율과 게스트에 알릴 주사율
     */
    abstract void surface(Surface s, int w, int h, OutputRefresh hz);

    /** 모니터가 도는 주사율이 바뀌었다 (Hz). Surface 는 그대로다 */
    abstract void refresh(float activeHz);

    /** Surface 가 곧 없어진다: 손을 뗀 뒤에 돌아와야 한다 */
    abstract void clear();

    abstract void move(int x, int y);

    /** evdev 버튼 번호와 1 누름 · 0 뗌 */
    abstract void button(int button, int down);

    /** 휠. 한 칸이 120 이고 양수는 아래·오른쪽이다 */
    abstract void axis(int vertical, int horizontal);

    /** evdev 키 번호와 1 누름 · 0 뗌 */
    abstract void key(int code, int down);

    /** 조합이 끝난 글자 */
    abstract void commit(String text);

    /** 조합 중인 글자. 빈 글이면 조합이 없어졌다 */
    abstract void preedit(String text);

    /** 앱 메뉴의 검색칸이 글자를 받을 때까지 기다린다 */
    abstract void awaitField();

    abstract void keyboardLayout(String xkb);

    /** 폰 클립보드의 글. secret = 복사한 앱이 비밀로 표시했다 */
    abstract void clipboard(String text, boolean secret);

    /** 소리를 낼 곳 */
    abstract void audioTarget(String target);

    /** 게스트 출력의 지금 음량 (pulseaudio 날값) */
    abstract void guestVolume(int raw);

    /** 게스트의 브라우저를 앞으로. 주소가 있으면 먼저 연다 */
    abstract void openBrowser(String url);

    /** 메인 프로세스가 (다시) 붙었다: 이제 이쪽으로 보낸다 */
    abstract void watch(IBinder main);

    /** 데스크탑이 떠 있기를 바라나 */
    abstract void desktopWanted(boolean on);

    /** 우분투나 데스크탑을 까는 일이 끝났다 */
    abstract void installed();

    /** 데스크탑을 내리고 이 프로세스를 끝낸다 */
    abstract void quit();

    /** 디버그: 게스트 명령 하나 */
    void command(String cmd) { }

    /** 디버그: 박자 설정 ({@link PaceSetting}) */
    void pace(String setting) { }

    /** 기준 화면이 모니터로 걸렸나 */
    void pacesetter(boolean monitor) { }

    /** 폰 출력의 크기 "너비 높이" */
    void phoneSize(String spec) { }

    /** 폰 출력을 그릴 Surface. null 이면 거둔다: 손을 뗀 뒤에 돌아와야 한다 */
    void phoneSurface(Surface s) { }

    /**
     * 폰 출력을 그릴 Surface 와 그 크기. 크기가 쓸데없는 판은 위의 것만 받는다.
     *
     * @param s 폰 화면의 Surface. null 이면 거둔다: 손을 뗀 뒤에 돌아와야 한다
     * @param w 너비 (px)
     * @param h 높이
     */
    void phoneSurface(Surface s, int w, int h) { phoneSurface(s); }

    /**
     * 게스트의 폰 출력을 켜거나 끈다. 기존 방식은 게스트의 명령이 한다.
     *
     * @param on 켜려면 true
     */
    void phoneOn(boolean on) { command("/usr/local/bin/pocketop-phone-output " + (on ? "on" : "off")); }

    /** 폰 출력의 터치: 0 누름 · 1 뗌 · 2 움직임 */
    void phoneTouch(int action, int x, int y) { }

    @Override protected final boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
        try {
            if (take(code, data)) return true;
        } catch (Throwable t) {
            Log.e(TAG, "transact " + code, t);
        }
        try { return super.onTransact(code, data, reply, flags); } catch (RemoteException e) { return false; }
    }

    private boolean take(int code, Parcel data) {
        switch (code) {
            case T_SURFACE: {
                Surface s = surfaceIn(data);
                int w = data.readInt(), h = data.readInt();
                float wantedHz = data.readFloat(), activeHz = data.readFloat();
                surface(s, w, h, new OutputRefresh(wantedHz, activeHz));
                return true;
            }
            case T_REFRESH: refresh(data.readFloat()); return true;
            case T_CLEAR: clear(); return true;
            case T_MOVE: move(data.readInt(), data.readInt()); return true;
            case T_BUTTON: button(data.readInt(), data.readInt()); return true;
            case T_AXIS: axis(data.readInt(), data.readInt()); return true;
            case T_KEY: key(data.readInt(), data.readInt()); return true;
            case T_COMMIT: commit(data.readString()); return true;
            case T_PREEDIT: { String t = data.readString(); preedit(t == null ? "" : t); return true; }
            case T_AWAIT_FIELD: awaitField(); return true;
            case T_KEYBOARD_LAYOUT: keyboardLayout(data.readString()); return true;
            case T_CLIPBOARD: clipboard(data.readString(), data.readInt() != 0); return true;
            case T_AUDIO: audioTarget(data.readString()); return true;
            case T_GUEST_VOLUME: guestVolume(data.readInt()); return true;
            case T_OPEN: openBrowser(data.readString()); return true;
            case T_CURSOR_WATCH: watch(data.readStrongBinder()); return true;
            case T_DESKTOP: desktopWanted(data.readInt() != 0); return true;
            case T_INSTALLED: installed(); return true;
            case T_QUIT: quit(); return true;
            case T_CMD: command(data.readString()); return true;
            case T_PACE: pace(data.readString()); return true;
            case T_PACESETTER: pacesetter(data.readInt() != 0); return true;
            case T_PHONE_OUTPUT: phoneSize(data.readString()); return true;
            case T_PHONE_SURFACE: phoneSurface(surfaceIn(data), data.readInt(), data.readInt()); return true;
            case T_PHONE_ON: phoneOn(data.readInt() != 0); return true;
            case T_PHONE_DOWN: phoneTouch(0, data.readInt(), data.readInt()); return true;
            case T_PHONE_UP: phoneTouch(1, data.readInt(), data.readInt()); return true;
            case T_PHONE_MOVE: phoneTouch(2, data.readInt(), data.readInt()); return true;
            default: return false;
        }
    }

    private static Surface surfaceIn(Parcel data) { return data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null; }
}
