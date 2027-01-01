package io.github.gjaku1031.pocketop.only;

import android.content.Context;

import io.github.gjaku1031.pocketop.appstop.DesktopOnly;

import java.io.IOException;

/** 명령 {@code pocketop only …} 이 데스크탑 전용 모드에 시키는 일. 글은 모두 부른 스레드의 언어다 */
public interface OnlyPort extends DesktopOnly {
    /**
     * 이 폰의 것을 만든다. {@link #start} 전에는 아무 일도 하지 않는다.
     *
     * @param c 아무 Context
     * @return 앱에 하나만 만든다
     */
    static OnlyPort of(Context c) { return new AndroidOnly(c.getApplicationContext()); }

    /** 듣기 시작한다. 메인 프로세스에서 한 번. 앞에서 되돌리지 못한 것이 있으면 이어서 한다 */
    void start();

    /** @return 다른 앱을 지금 끄고 있다. 모드를 켜 두었어도 데스크탑을 쓰지 않거나 끄지 못하고 있으면 거짓. 막히지 않는다 */
    boolean clearing();

    /** @return 여러 줄의 지금 상태. 앱의 이름은 없고 수만 있다 */
    String status();

    /**
     * 모드를 켜고 끈다. 끄면 앱들을 되돌리기 시작한다.
     *
     * @param on 켠다
     * @throws IOException 이 폰에서 되지 않거나 셸에 닿지 못해 켜지 못했다
     */
    void turn(boolean on) throws IOException;

    /**
     * 앱 하나를 남기거나, 남기던 것을 그만둔다.
     *
     * @param pkg  패키지
     * @param keep 남긴다
     * @throws IOException 그런 앱이 없거나 늘 남기는 앱이다
     */
    void keep(String pkg, boolean keep) throws IOException;
}
