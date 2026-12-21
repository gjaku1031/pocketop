package io.github.gjaku1031.pocketop.session;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 상시 알림({@link PocketopService})에 쓸 글. 우분투를 만지는 동안은 그 진행이고, 앱을 나간 사이 끝났으면 다음에 앱을 볼 때까지 그 결과다. 백업과 복원은 안 됐을 때만 적는다.
 * 그 밖에는 입력을 셸에서 읽는 동안 키보드·마우스가 가는 곳, 아니면 세션이 이어진다는 글이다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험)
 *
 * @param title   알림 제목 (앱의 언어)
 * @param text    알림 본문 (앱의 언어)
 * @param percent 0~100, 얼마나 걸릴지 모르는 단계면 {@link #UNKNOWN}, 도는 일이 없으면 {@link #NONE}
 */
public record SessionNotice(String title, String text, int percent) {
    public static final int NONE = -1, UNKNOWN = -2;

    /**
     * @param job  돌거나 마지막에 돈 설치 일의 이름. 없으면 null
     * @param failed 설치든 백업이든 마지막 일이 안 된 까닭. 없으면 null
     * @param ok   마지막 설치 일이 됐다
     * @param seen 일이 끝난 뒤 사람이 앱을 보았다
     * @param input 키보드·마우스가 가는 곳. 입력을 셸에서 읽지 않으면 null
     */
    static SessionNotice of(boolean running, String job, String step, long done, long total, GuestWork.Failure failed, boolean ok, boolean seen, String input) {
        if (running) return new SessionNotice(job, step, total > 0 ? (int) Math.min(100, done * 100 / total) : UNKNOWN);
        if (!seen && failed != null) return new SessionNotice(failed.title(), Texts.get(R.string.session_job_failed, failed.why()), NONE);
        if (job != null && !seen && ok) return new SessionNotice(job, Texts.get(R.string.session_job_done), NONE);
        return new SessionNotice(Texts.get(R.string.session_title), input != null ? input : Texts.get(R.string.session_text), NONE);
    }

    /**
     * 지금 설치·백업 일의 상태로 알림 글을 정한다. {@code PocketopService} 가 알림을 고칠 때마다 부른다.
     *
     * @param g     우분투 설치 일
     * @param seen  일이 끝난 뒤 사람이 앱을 보았다 (보았으면 끝난 결과는 더 적지 않는다)
     * @param input 키보드·마우스가 가는 곳. 입력을 셸에서 읽지 않으면 null
     * @return 알림에 쓸 글
     */
    public static SessionNotice of(GuestInstall g, boolean seen, String input) {
        GuestInstall.Job j = g.job();
        return of(g.running() && j != null, j == null ? null : j.title(), g.step(), g.done(), g.total(), GuestWork.PROCESS.failed(), g.finishedOk(), seen, input);
    }
}
