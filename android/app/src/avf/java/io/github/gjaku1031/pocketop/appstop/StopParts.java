package io.github.gjaku1031.pocketop.appstop;

/** 일꾼 상주의 다른 앱 끄기: 데스크탑 전용 모드가 쓴다. 지금 판의 짝은 {@code src/hook} 에 있다 */
public final class StopParts {
    private StopParts() { }

    /**
     * 상주가 뜰 때 한 번.
     *
     * @param pkg 앱의 패키지 이름
     * @param uid 앱의 uid
     * @return 끄고 되돌리는 자리
     */
    public static StopDesk open(String pkg, int uid) { return ResidentStop.open(pkg, uid); }
}
