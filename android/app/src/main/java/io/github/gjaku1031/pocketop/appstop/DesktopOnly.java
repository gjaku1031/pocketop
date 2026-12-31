package io.github.gjaku1031.pocketop.appstop;

import java.io.IOException;
import java.util.List;

/** 데스크탑 전용 모드의 화면 쪽: 설정의 줄과 켜기 전에 보이는 창이 읽는 것. avf 판만 꽂는다. 바꾸는 것은 명령 {@code pocketop only …} 이 한다 */
public interface DesktopOnly {
    /**
     * 설정의 줄.
     *
     * @param on  모드를 켜 두었다
     * @param sub 지금 상태나 안 되는 까닭 (화면의 글). 없으면 null
     */
    record Look(boolean on, String sub) { }

    /** 앱 하나가 어떻게 되나 */
    enum Fate { /** 끈다 */ STOP, /** 끌 것이지만 지금 통화·녹음·녹화 중이라 끝난 뒤에 끈다 */ BUSY, /** 사람이 남기라고 했다 */ CHOSEN, /** 늘 남긴다 */ KEEP }

    /**
     * 앱 하나.
     *
     * @param pkg   패키지
     * @param label 이름
     * @param fate  어떻게 되나
     * @param why   남기는 까닭 (화면의 글). 끄는 앱이면 null
     */
    record App(String pkg, String label, Fate fate, String why) { }

    /**
     * 켜면 일어날 일.
     *
     * @param notice 앱을 끄면 잃는 것과 우분투의 메모리가 어떻게 되는지 (화면의 글)
     * @param apps   앱들, 이름 차례
     */
    record Plan(String notice, List<App> apps) { }

    /** @return 설정의 줄. 싸다 (메인 스레드) */
    Look look();

    /**
     * 폰에 물어 정한다. 몇 초 걸린다: 뒷 스레드에서만.
     *
     * @return 켜면 일어날 일
     * @throws IOException 묻지 못했거나 이 폰에서 되지 않는다. 까닭은 {@code ShownFailure} 의 글
     */
    Plan plan() throws IOException;

    /** 앱의 알림을 모두 지운 뒤에: 되돌리지 못한 앱이 남아 있으면 그 알림을 다시 띄운다. 아무 스레드 */
    void remind();

    /**
     * Pocketop 이 스스로 뜨지 않을 때(폰이 다시 켜졌는데 자동 시작을 껐거나 종료해 둠): 앞에서 되돌리지 못한 앱을 한 번 되돌려 보고, 못 하면 바로 알린다.
     *
     * @param done 끝나면 뒷 스레드에서 불린다
     * @return 할 일이 있었다. 거짓이면 {@code done} 을 부르지 않는다
     */
    boolean giveBack(Runnable done);

    /**
     * {@link #look} 이 바뀌면 부를 것을 단다.
     *
     * @param r 메인 스레드에서 불린다
     */
    void addObserver(Runnable r);

    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것
     */
    void removeObserver(Runnable r);

    /** 꽂힌 것을 쥐는 자리 */
    final class Plugged {
        private static volatile DesktopOnly it;

        private Plugged() { }
    }

    /**
     * 꽂는다. 앱이 뜰 때 조립이 부른다.
     *
     * @param d 이 판의 것
     */
    static void use(DesktopOnly d) { Plugged.it = d; }

    /** @return 꽂힌 것. 이 판에 없으면 null */
    static DesktopOnly get() { return Plugged.it; }
}
