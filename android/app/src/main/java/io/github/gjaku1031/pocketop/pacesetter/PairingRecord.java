package io.github.gjaku1031.pocketop.pacesetter;

/**
 * 기준 화면 페어링 기록 (#481, ADR-0025 결정 4·7): '페어링함'(지금 무선 디버깅이 Pocketop 키를 받는다고 믿는지)과 '페어링된 적'을 쥐고,
 * 사건을 받아 '페어링이 풀렸어요' 알림을 띄울지 정한다. 머리줄 글은 {@code PhoneHeadline.pacerLine} 의 몫이다.
 * 안드로이드 클래스를 쓰지 않는다: 저장소는 {@link Store} (운영은 {@link PairingPrefs}, 시험은 가짜).
 * <p>
 * 프로세스마다 기준 화면 일꾼({@link MonitorPacesetter})이 하나 쥐고 사건을 메인 스레드에서 준다. 값 읽기는 저장소를 그때그때 읽어
 * 같은 프로세스의 어느 스레드에서도 된다: 폰 셸 {@link PhoneShell}·한 번 셸 {@link PhoneCommand} 는 제 것을 만들어 읽기만 한다.
 * MODE_PRIVATE 저장소는 다른 프로세스(예: {@code :wayland})와 같아지지 않는다.
 */
final class PairingRecord {
    /** 이 기기의 것이라 설정 내보내기에 들지 않는 저장소 ({@code pocketop-pacesetter}) */
    interface Store {
        /** '페어링함' */
        boolean paired();
        /** 이 폰에서 페어링된 적 (null = 기록 없음: #456 전 설치) */
        Boolean pairedOnce();
        void write(boolean paired, boolean pairedOnce);
    }

    private final Store store;
    /** 이번 모니터 연결에서 '페어링이 풀렸어요' 알림을 띄웠다 (#456, 모니터를 뽑으면 다시: 알림을 지운 뒤에도 페어링할 길이 보이게) */
    private boolean noticed;
    /** 페어링 알림(코드 입력)을 띄운 뒤 결과가 오기 전 */
    private boolean pairing;

    PairingRecord(Store store) { this.store = store; }

    // ================= 값 =================
    boolean paired() { return store.paired(); }

    /** 이 폰에서 페어링된 적이 있다 (#456): '풀렸어요' 알림·머리줄은 그때만 */
    boolean pairedOnce() {
        return paired() || Boolean.TRUE.equals(store.pairedOnce());
    }

    /** 페어링이 풀렸다: 지금 '페어링함' 이 없는데 이 폰에서 페어링된 적은 있다 */
    boolean lost() { return !paired() && pairedOnce(); }

    /** 페어링하는 중 (코드 입력 알림을 띄운 뒤 결과가 오기 전) */
    boolean pairing() { return pairing; }

    // ================= 사건 (메인 스레드) =================
    /** 걸기가 붙어 셸을 썼다 (APPLIED·IGNORED): 무선 디버깅이 키를 받는다 */
    void keyAccepted() { setPaired(true); }

    /**
     * 걸기·풀기가 붙다가 무선 디버깅이 키를 받지 않는 것을 봤다 (NOT_PAIRED, F-47). '페어링함' 을 지운다. 알릴지
     */
    boolean keyRejected() {
        boolean was = paired();
        setPaired(false);
        if (!was || pairing) return false;
        noticed = false;   // 방금 풀렸다: 이번 연결에서 이미 띄웠어도 다시
        return notice();
    }

    /** 걸기가 '페어링함' 이 없어 붙어 보지도 않고 막혔다. 알릴지 (모니터가 없으면 걸 일이 없어 조르지 않는다) */
    boolean notPairedBlocked(boolean monitor) {
        return monitor && !pairing && notice();
    }

    /**
     * 폰 셸이 붙다가 키를 거절당했다. 그것만으로 '페어링함' 을 지우지 않는다: 폰 셸이 페어링 전에 붙기 시작해 페어링 뒤에 거절을
     * 알리면 방금 한 페어링을 지우게 된다. 기준 화면 일꾼이 직접 붙어 볼지 (지금 '페어링함' 이고 페어링하는 중이 아닐 때)
     */
    boolean shellRejected() { return paired() && !pairing; }

    /** 페어링을 시작했다 (코드 입력 알림) */
    void pairingStarted() { pairing = true; }

    /** 페어링을 마쳤다 (ok = 키를 받음) 또는 그만두었다 (false). 실패면 '페어링함' 은 그대로 */
    void pairingEnded(boolean ok) {
        pairing = false;
        if (ok) setPaired(true);
    }

    /** 모니터를 뺐다: 다음 연결에서 다시 알린다 */
    void monitorRemoved() { noticed = false; }

    /** 이번 연결에서 아직 안 알렸고 페어링된 적이 있으면 알린다 (처음 페어링 전이면 머리줄의 처음 안내만, 메인 12-08) */
    private boolean notice() {
        if (noticed || !pairedOnce()) return false;
        noticed = true;
        return true;
    }

    /** '페어링함' 을 바꾼다. 페어링된 적은 바꾸기 전 값까지 보고 적는다 (옛 설치가 풀릴 때도 남게) */
    private void setPaired(boolean p) {
        store.write(p, pairedOnce() || p);
    }
}
