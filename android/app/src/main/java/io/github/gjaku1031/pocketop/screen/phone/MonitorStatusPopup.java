package io.github.gjaku1031.pocketop.screen.phone;

/**
 * 모니터 상태 창을 언제 띄우고 닫는지 (#464 결정 9): 예전엔 머리줄이 알릴 것이 없을 때 '외부 모니터 없음'·'모니터 분리됨'·'깨어나는 중'·
 * '연결 재시도 중'·'모니터에 띄우지 못했어요' 를 회색 글로 띄웠다. 이제 폰 화면 위의 창으로 띄우고, 창 바깥을 누르면 닫힌다.
 * <ul>
 * <li>새 상태 글이 오면 띄운다 (떠 있으면 글만 바꾼다).</li>
 * <li>같은 글이 또 오면 아무 일 없다: 사람이 닫은 글을 다시 띄우지 않는다.</li>
 * <li>문제가 풀리면(모니터에 띄움) 떠 있던 창을 닫고, 다음 문제는 같은 글이라도 다시 띄운다.</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험). 메인 스레드 전용.
 */
final class MonitorStatusPopup {
    enum Act { NONE, SHOW, CLOSE }

    /** 지금 떠 있는 글 (null = 닫힘) */
    private String shown;
    /** 이번 문제 동안 마지막으로 띄운 글 (사람이 닫아도 남는다) */
    private String last;

    /**
     * 모니터 상태 글이 바뀌었을 수 있다. problem = 지금 상태 글, 문제가 없으면 null.
     * SHOW 면 {@link #shown} 글로 창을 띄우거나 글을 바꾸고, CLOSE 면 닫는다
     */
    Act changed(String problem) {
        if (problem == null) {
            last = null;
            if (shown == null) return Act.NONE;
            shown = null;
            return Act.CLOSE;
        }
        if (problem.equals(last)) return Act.NONE;
        last = problem;
        shown = problem;
        return Act.SHOW;
    }

    /** 사람이 바깥을 눌러 닫았다 */
    void dismissed() { shown = null; }

    /** 디버그로 그 글을 띄운다 (같은 글이어도) */
    void force(String text) {
        last = text;
        shown = text;
    }

    String shown() { return shown; }
}
