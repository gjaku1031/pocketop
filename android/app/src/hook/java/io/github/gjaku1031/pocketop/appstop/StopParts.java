package io.github.gjaku1031.pocketop.appstop;

/** 일꾼 상주의 다른 앱 끄기. 이 판에는 없다: 게스트가 앱과 uid 가 같아 상주의 문을 두드릴 수 있으므로 자리를 아예 만들지 않는다. avf 판의 짝은 {@code src/avf} 에 있다 */
public final class StopParts {
    private StopParts() { }

    /**
     * 상주가 뜰 때 한 번.
     *
     * @param pkg 앱의 패키지 이름
     * @param uid 앱의 uid
     * @return 이 판에서는 늘 null
     */
    public static StopDesk open(String pkg, int uid) { return null; }
}
