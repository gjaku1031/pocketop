package io.github.gjaku1031.pocketop.notice;

/** 다른 묶음의 시험이 진짜 알림 코어로 묻고 답하게 하는 길 */
public final class TestNotices {
    private TestNotices() { }

    public static Notices make() {
        return new Notices(() -> 0, new PastNotices.Store() {
            @Override public String load() { return null; }
            @Override public void save(String text) { }
        });
    }

    /** 기다리는 첫 요청이 뜰 때까지 */
    public static Notices.Waiting first(Notices n) throws InterruptedException {
        while (n.waiting().isEmpty()) Thread.sleep(2);
        return n.waiting().get(0);
    }

    /** 화면 잠금이 있는 폰. 생체 확인은 아무도 하지 않는다: 허용은 건너뛰기로만 끝난다 */
    public static Notices.Gate locked(UnlockSkip skip) {
        return new Notices.Gate() {
            @Override public boolean skip() { return skip.on(); }
            @Override public boolean secure() { return true; }
            @Override public void unlock(PocketopRequest r, Runnable ok) { }
        };
    }
}
