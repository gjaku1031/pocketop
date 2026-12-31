package io.github.gjaku1031.pocketop.command;

/** 운영과 같은 명령 표에 가짜 기능을 단 것 ({@link TestCatalog}) */
public final class TestExchange {
    private TestExchange() { }

    /**
     * @param developer 개발자 옵션을 켠 것으로
     * @return 우분투에서 온 명령을 맡는 것
     */
    public static Exchange guest(boolean developer) { return of(Entrance.GUEST, developer); }

    /**
     * @param from      들어온 입구
     * @param developer 개발자 옵션을 켠 것으로
     * @return 그 입구에서 온 명령을 맡는 것
     */
    public static Exchange of(Entrance from, boolean developer) {
        TestCatalog t = new TestCatalog();
        t.developer = developer;
        return t.exchange(from);
    }
}
