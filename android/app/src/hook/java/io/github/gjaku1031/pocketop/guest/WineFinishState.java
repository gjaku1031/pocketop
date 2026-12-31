package io.github.gjaku1031.pocketop.guest;

/**
 * Windows 프로그램 준비가 이 프로세스에서 무엇을 기다리는지 (상태 하나, 리뷰 12-20). 안드로이드 없이 돈다 (WineFinishStateTest).
 * <ul>
 * <li>{@link Wait#NONE}: 기다리는 것이 없다 (할 것이 없거나, 돌고 있거나, 됐다).</li>
 * <li>{@link Wait#NEEDED}: 할 것이 있는데 못 했다 (안 됨·망 없음·이 판에서 그만둠·모바일 데이터). 홈 타일과 상시 알림이 '다시 시도' 를 권하고,
 *     이 프로세스에서는 저절로 다시 돌지 않는다 (다음 앱 시작이나 사람이 '다시 시도').</li>
 * <li>{@link Wait#AFTER_JOB}: 다른 우분투 일이 줄을 잡고 있었다. 상시 알림이 떠 있는 한 '다음 앱 시작' 은 오지 않으므로 그 일이 끝나면 다시 본다.
 *     '다시 시도' 도 권한다.</li>
 * <li>{@link Wait#AFTER_DESKTOP}: 데스크탑이 이미 떠 있어 닫지 않고 미뤘다. 꺼 둔 데스크탑을 다시 띄우기 직전에 시작한다.</li>
 * </ul>
 */
final class WineFinishState {
    /** 기다리는 것 */
    enum Wait { NONE, NEEDED, AFTER_JOB, AFTER_DESKTOP }

    private Wait wait = Wait.NONE;

    /** @return 지금 기다리는 것 */
    synchronized Wait now() { return wait; }

    /** @return 사람이 시키지 않은 확인(앱 시작·일이 끝남·데스크탑 시작 전)이 돌아도 된다 */
    synchronized boolean auto() { return wait != Wait.NEEDED; }

    /** @return 홈 타일·상시 알림이 '다시 시도' 를 권한다 */
    synchronized boolean needed() { return wait == Wait.NEEDED || wait == Wait.AFTER_JOB; }

    /**
     * 정한 일을 적는다
     * @param plan 정한 일
     * @param busy 다른 우분투 일이 돌았다 (LATER 의 까닭)
     */
    synchronized void planned(WineFinish.Plan plan, boolean busy) {
        switch (plan) {
            case LATER: wait = busy ? Wait.AFTER_JOB : Wait.NEEDED; break;
            case GAVE_UP: case METERED: wait = Wait.NEEDED; break;
            case DESKTOP_RUNNING: wait = Wait.AFTER_DESKTOP; break;
            default: wait = Wait.NONE; break;
        }
    }

    /** 돌리려 했는데 그새 다른 일이 줄을 잡았다 */
    synchronized void refused() { wait = Wait.AFTER_JOB; }

    /**
     * 우분투 일 하나가 끝났다
     * @param wine 끝난 것이 Windows 프로그램 준비 자신이다
     * @return 지금 다시 봐야 한다 (그 일을 기다리고 있었다)
     */
    synchronized boolean jobEnded(boolean wine) {
        if (wine || wait != Wait.AFTER_JOB) return false;
        wait = Wait.NONE;
        return true;
    }

    /** @return 꺼 둔 데스크탑을 다시 띄우기 직전: 미뤄 둔 것이 있어 지금 시작해야 한다 */
    synchronized boolean desktopStarting() {
        if (wait != Wait.AFTER_DESKTOP) return false;
        wait = Wait.NONE;
        return true;
    }

    /** @param ok 끝까지 됐다. 아니면 '다시 시도' 를 권하고 이 프로세스에서는 저절로 다시 돌지 않는다 */
    synchronized void finished(boolean ok) { wait = ok ? Wait.NONE : Wait.NEEDED; }
}
