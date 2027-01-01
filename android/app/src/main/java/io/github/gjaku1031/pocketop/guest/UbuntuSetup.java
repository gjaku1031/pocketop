package io.github.gjaku1031.pocketop.guest;

import android.content.Context;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.function.Function;

/**
 * 우분투를 깔고 고치고 맞추는 일 (docs/avf/DESIGN.md "앱 안의 이음새"). 까는 법은 판마다 다르고, 설정·설치 가이드·머리줄·명령은 이것만 안다.
 * 프로세스에 하나이고 한 번에 한 가지만 돈다. 백업과도 겹치지 않는다 ({@link GuestWork}).
 * 부르는 쪽은 붙었다 떨어질 수 있어 상태는 여기에 두고 그쪽은 읽기만 한다. 우분투의 프로그램을 돌리는 것은 {@link Guest} 다.
 */
public interface UbuntuSetup {
    /**
     * 프로세스에 하나인 것을 꺼낸다. 처음 부를 때 끊긴 일을 되돌리느라 디스크를 만질 수 있다.
     *
     * @param c 아무 Context. 앱이 {@link Host} 여야 한다
     * @return 늘 같은 것. 꽂기 전(단위 시험)이면 아무것도 깔지 않는 것({@link NoSetup})
     */
    static UbuntuSetup get(Context c) { return GuestParts.setup(c); }

    /**
     * 이 판의 구현을 꽂는다. 앱의 모든 프로세스에서, 다른 것보다 먼저.
     *
     * @param f 아무 Context 를 받아 프로세스에 하나인 것을 주는 것
     */
    static void use(Function<Context, UbuntuSetup> f) { GuestParts.setup = f; }

    /** 설치 일의 종류 (위 목록). 이름은 머리줄·알림에 보인다 */
    enum Job {
        BASE(R.string.job_name_base), REFRESH(R.string.ubuntu_refresh_title), DESKTOP(R.string.ubuntu_desktop_title),
        DESKTOP_REMOVE(R.string.ubuntu_desktop_remove_title),
        DRIVER(R.string.job_name_driver), WINE_FINISH(R.string.job_name_wine_finish),
        KWIN(R.string.job_name_kwin), VIDEO_DECODE(R.string.job_name_video_decode);

        /** 이름의 리소스 번호 */
        final int title;

        Job(int title) { this.title = title; }
        /**
         * 일의 이름을 앱의 언어로.
         *
         * @return 머리줄·알림·설정 화면에 보일 이름 (예: '우분투 설치')
         */
        public String title() { return Texts.get(title); }
    }

    /** 설치 상태를 듣는 쪽 (설정 화면·설치 가이드·폰 화면) */
    interface Listener {
        /** 상태가 바뀌었다 (받는 바이트·로그 줄마다 올 수 있다). 아무 스레드에서나 불린다 */
        void onChanged();
    }

    /**
     * 게스트 프로그램을 띄워 쓰는 쪽 (데스크탑·로컬 셸). 1단계가 쓰던 rootfs 를 갈아 끼우기 직전에 멈추고, 끝나면(실패해도) 다시 띄운다.
     * 모두 메인 스레드에서 불린다. PocketopActivity 가 단다
     */
    interface GuestUsers {
        /** 게스트 프로그램(데스크탑·로컬 셸)을 멈춘다: rootfs 를 갈아 끼우기 직전 */
        void stop();
        /** 멈춘 것을 다시 띄운다: 갈아 끼우기가 끝났거나 실패한 뒤 */
        void resume();
        /** 설치 일 하나가 끝까지 됐다 (1단계·갱신·2단계): 깔리기를 기다리던 것을 띄운다 */
        void installed();
    }

    /**
     * 설치 일이 앱에 부탁하는 일. 서비스는 위 층(조립)의 것이라 이 패키지는 모른다: 앱({@code PocketopApp})이 구현한다 (docs/layers.md 꼴 3)
     */
    interface Host {
        /** 긴 일을 시작한다: 끝날 때까지 프로세스가 죽지 않게 포그라운드 서비스를 띄운다 */
        void keepAlive();

        /** 우분투의 프로그램이 모두 끝났다 (기준 화면의 폰 연결이 다음에 우분투가 새로 켜진 것으로 안다). 게스트는 기준 화면을 모른다 */
        void ubuntuOff();
    }

    /**
     * Windows 프로그램 준비({@link Job#WINE_FINISH})와 KWin 바꾸기({@link Job#KWIN}) 동안 데스크탑을 붙잡는 쪽 (조립이 단다: 모니터 앱 module 의 hold·release).
     * 까닭: 마무리가 apt 로 패키지를 깔고 감싸개를 잇는 동안 사람의 apt·Wine 프로그램과 겹치지 않게, KWin 은 반쯤 바뀐 채로 뜨지 않게
     */
    interface DesktopGate {
        /**
         * 데스크탑을 내린 채 둔다. 아무 스레드
         *
         * @param why 붙잡는 일 ({@link Job#WINE_FINISH} 나 {@link Job#KWIN}). 모니터의 안내가 이것을 따른다
         */
        void close(Job why);
        /**
         * 그 일이 붙잡은 것만 푼다. 아무 스레드, 여러 번 불려도 된다
         *
         * @param why {@link #close} 에 준 일
         */
        void open(Job why);
        /** 데스크톱이 떠 있어 미뤘다: 꺼 둔 데스크톱을 다시 띄우기 직전에 {@link #beforeDesktop} 을 불러 달라. 아무 스레드 */
        void deferToDesktop();
    }

    /** Windows 프로그램을 여는 것(Wine)이 깔려 있는지 */
    enum Wine {
        /** 깔려 있다 */
        ON,
        /** 앱이 깐 뒤 사람이 지웠다: 앱은 다시 깔지 않는다 */
        REMOVED,
        /** 없다 */
        OFF
    }

    /**
     * 설정 줄에 붙일 형편 하나.
     *
     * @param text     보일 글 (앱의 언어)
     * @param checking 아직 확인하는 중: 답이 오면 {@link Listener} 로 알린다
     */
    record Note(String text, boolean checking) { }

    // ================= 화면이 읽는 것 =================
    /**
     * 설치 일이 도는지.
     *
     * @return 돌고 있으면 true
     */
    boolean running();

    /**
     * 우분투를 (다시) 까는 중이고 아직 쓰던 것을 바꾸지 않아 멈출 수 있는지.
     *
     * @return 1단계가 멈출 수 있는 곳에 있으면 true
     */
    boolean replaceStoppable();

    /**
     * 돌고 있거나 마지막으로 돈 일.
     *
     * @return 그 일. 한 번도 안 돌았으면 null
     */
    Job job();

    /**
     * 지금 하는 단계.
     *
     * @return 사람이 읽는 글 (앱의 언어 또는 게스트 스크립트가 준 글). 단계가 없으면 빈 글
     */
    String step();

    /**
     * 지금 단계에서 한 양 ({@link #total} 과 같은 단위, 받기면 바이트).
     *
     * @return 한 양. 진행률을 모르는 단계면 0
     */
    long done();

    /**
     * 지금 단계의 전체 양.
     *
     * @return 전체 양. 진행률을 모르는 단계면 0
     */
    long total();

    /**
     * 지금 단계와 몇 % 인지 한 줄.
     *
     * @return "단계 42%" 꼴 (진행률을 모르면 단계만)
     */
    String progress();

    /**
     * 마지막 일이 실패한 까닭.
     *
     * @return 사용자 글 (앱의 언어). 실패하지 않았으면 null
     */
    String error();

    /**
     * 마지막 일이 끝까지 됐는지.
     *
     * @return 됐으면 true (돌고 있거나 실패했으면 false)
     */
    boolean finishedOk();

    /**
     * 다시 설치하면 지워지는 우분투가 있는지 (허용 모달의 글). 지우는 쪽과 같은 기준이다.
     *
     * @return files/linuxfs 가 있으면 true (망가져 띄울 수 없는 것도)
     */
    boolean replaces();

    /**
     * 앱이 뜨며 제자리를 잃은 홈을 지금 홈 안에 비켜 두었으면, 그것을 알릴 글.
     *
     * @return 사용자 글, 그런 일이 없으면 null
     */
    String keptHome();

    /**
     * 우분투가 가상 머신에서 도는 판인지. 그 판은 데스크탑까지 한 번에 깔고, 가상 머신을 켤 권한을 adb 로 받아야 해서 무선 디버깅 짝짓기가
     * 우분투보다 먼저다 (adb 는 앱의 것이라 우분투가 없어도 된다).
     *
     * @return 그런 판이면 true
     */
    default boolean inVm() { return false; }

    /**
     * 우분투를 깔거나 켜기 전에 풀어야 할 것.
     *
     * @param text     사용자 글
     * @param wireless 무선 디버깅에 짝지으면 풀린다. 거짓이면 이 폰에서는 안 된다
     */
    record Before(String text, boolean wireless) { }

    /**
     * 우분투를 깔거나 켜기 전에 풀어야 할 것이 있는지.
     *
     * @return 풀 것. 없으면 null
     */
    default Before before() { return null; }

    /**
     * 이 폰에서는 무엇을 해도 우분투를 켤 수 없는지. 그러면 깔라고 권하지 않는다.
     *
     * @return 켤 수 없으면 true
     */
    default boolean impossible() {
        Before b = before();
        return b != null && !b.wireless();
    }

    /**
     * 우분투를 쓰는 동안 이 폰에서 조심할 것.
     *
     * @return 사용자 글. 없으면 null
     */
    default String caution() { return null; }

    /**
     * 도는 설치의 걸음.
     *
     * @param step 몇 번째
     * @param of   걸음의 수
     */
    record Walk(int step, int of) { }

    /**
     * 도는 설치가 지금 몇 번째 걸음인지. 디스크를 읽지 않는다.
     *
     * @return 걸음. 돌지 않거나 아직 모르거나 걸음을 세지 않는 판이면 null
     */
    default Walk walk() { return null; }

    /**
     * {@link #walk} 가 바뀔 때만 부르는 Listener. {@link Listener#onChanged} 는 받는 바이트마다 오므로, 걸음만 보이는 쪽은 이것으로 거른다.
     *
     * @param r 걸음이 바뀌었을 때 부를 일 (부른 스레드에서)
     * @return {@link #addListener} 에 달 Listener
     */
    default Listener onWalkChanged(Runnable r) {
        java.util.concurrent.atomic.AtomicReference<Walk> seen = new java.util.concurrent.atomic.AtomicReference<>(walk());
        return () -> {
            Walk now = walk();
            if (!java.util.Objects.equals(seen.getAndSet(now), now)) r.run();
        };
    }

    /**
     * 끝나지 못하고 멈춰 있는 설치. {@link Job#DESKTOP} 으로 이어서 한다. 디스크를 읽는다.
     *
     * @return 멈춘 설치. 없거나 지금 돌고 있거나 이 판이 가리지 못하면 null
     */
    default InstallCut cut() { return null; }

    /** 일을 시작하면 지워지는 사람의 것 */
    enum Loss {
        /** 없다 */
        NONE,
        /** 우분투의 시스템. 홈은 남는다 */
        SYSTEM,
        /** 홈까지 */
        HOME
    }

    /**
     * 일을 지금 시작하면 일어나는 일 가운데 사람에게 먼저 물어야 하는 것. 확인 창의 글과 실행이 같은 것을 본다.
     *
     * @param loss    지워지는 것
     * @param metered 모바일 데이터나 데이터 제한 Wi-Fi 로 받을 양 (바이트, 어림). 그런 네트워크가 아니면 0
     */
    record Plan(Loss loss, long metered) {
        /** @return 물을 것이 있으면 true */
        public boolean asks() { return loss != Loss.NONE || metered > 0; }

        /**
         * 이것에 허락한 사람이 지금 일어날 일에도 허락한 것인지.
         *
         * @param now 지금 시작하면 일어나는 일
         * @return 그러면 true
         */
        public boolean covers(Plan now) { return loss == now.loss && (metered > 0 || now.metered == 0); }
    }

    /**
     * 일을 지금 시작하면 무엇이 지워지고 무엇으로 받는지.
     *
     * @param j        할 일
     * @param keepHome {@link #start(Job, boolean)} 의 것
     * @return 사람에게 물을 것
     */
    default Plan plan(Job j, boolean keepHome) {
        return new Plan(j != Job.BASE || !replaces() ? Loss.NONE : keepHome ? Loss.SYSTEM : Loss.HOME, 0);
    }

    // ================= 듣기 =================
    /**
     * 상태를 듣는 쪽을 단다 (같은 것을 두 번 달지 않는다).
     *
     * @param l 아무 스레드에서나 불린다
     */
    void addListener(Listener l);

    /**
     * {@link #addListener} 로 단 것을 뗀다.
     *
     * @param l 단 것과 같은 객체
     */
    void removeListener(Listener l);

    /**
     * 우분투가 있는지·온전한지가 바뀌었을 수 있을 때만 부르는 Listener: rootfs 가 새로 들어갔을 때와 일이 시작되고 끝날 때.
     * {@link Listener#onChanged} 는 받는 바이트와 로그 줄마다 오므로, 파일로 상태를 읽는 쪽은 이것으로 거른다
     *
     * @param r 바뀌었을 수 있을 때 부를 일 (부른 스레드에서)
     * @return {@link #addListener} 에 달 Listener
     */
    Listener onGuestChanged(Runnable r);

    /**
     * 게스트 프로그램을 띄워 쓰는 쪽을 단다 (하나만, 갈아 끼운다). PocketopActivity 가 단다.
     *
     * @param u 메인 스레드에서 불린다
     */
    void setGuestUsers(GuestUsers u);

    /**
     * u 가 지금 달린 것일 때만 뗀다 (Activity 가 새로 만들어지며 먼저 단 뒤 옛 것이 떼는 순서 대비).
     *
     * @param u 떼려는 것
     */
    void clearGuestUsers(GuestUsers u);

    // ================= 자리 =================
    /**
     * 앱 폴더가 있는 저장소의 남은 자리 (디버그 {@code guest free} 로 흉내 냈으면 그 값).
     *
     * @return 바이트
     */
    long freeBytes();

    /**
     * 데스크탑 설치를 시작하는 데 필요한 빈자리. 이미 받아 둔 만큼은 뺀다 (끊겼다 다시 할 때).
     *
     * @return 바이트 (적어도 1 GiB)
     */
    long desktopFree();

    /**
     * 우분투 설치를 시작하는 데 필요한 빈자리.
     *
     * @return 바이트
     */
    long baseFree();

    /**
     * 우분투 설치가 받는 양.
     *
     * @return 바이트 (어림)
     */
    long baseDownload();

    /**
     * 데스크탑 설치가 받는 양.
     *
     * @param language 앱의 언어 ({@code GuestLanguage.code()}): 언어마다 받는 것이 다르다
     * @return 바이트 (어림)
     */
    long desktopDownload(String language);

    /**
     * 우분투가 쓰는 용량을 잰다. 몇 초 걸린다: 뒷 스레드에서.
     *
     * @return 잰 값
     */
    GuestSize size();

    // ================= 시작 · 멈춤 =================
    /**
     * 설치 일을 뒷 스레드에서 시작한다. 시작하면 포그라운드 서비스를 띄워 프로세스를 붙잡는다.
     *
     * @param j        할 일
     * @param keepHome BASE 에서만: 이미 있는 rootfs 를 갈아 끼울 때 /home/ubuntu 를 새 rootfs 로 옮긴다 ('다시 설치'). 거짓이면 전부 지운다 ('초기화')
     * @return 시작했으면 true. 이미 다른 일(백업 포함, {@link GuestWork})이 돌고 있으면 false
     */
    boolean start(Job j, boolean keepHome);

    /**
     * {@link #start(Job, boolean)} 과 같되, 시킨 그 일의 끝을 볼 것을 준다.
     *
     * @param j        할 일
     * @param keepHome {@link #start(Job, boolean)} 의 것
     * @return 시작한 일. 이미 다른 일이 돌고 있으면 null
     */
    GuestRun begin(Job j, boolean keepHome);

    /**
     * {@link #begin(Job, boolean)} 과 같되, 사람이 허락한 것과 지금 일어날 일이 다르면 시작하지 않는다. 허락을 기다리는 동안 바뀔 수 있다.
     *
     * @param j        할 일
     * @param keepHome {@link #start(Job, boolean)} 의 것
     * @param agreed   사람에게 보이고 허락받은 {@link #plan}
     * @return 시작한 일이나 시작하지 못한 까닭이 든 것. 이미 다른 일이 돌고 있으면 null
     */
    default GuestRun begin(Job j, boolean keepHome, Plan agreed) { return begin(j, keepHome); }

    /**
     * 그 일 가운데 마지막으로 시작한 것 (다른 길로 시작한 일의 끝을 볼 때).
     *
     * @param j 일
     * @return 도는 중이거나 끝난 일, 이 프로세스에서 시작한 적이 없으면 null
     */
    GuestRun lastRun(Job j);

    /**
     * 다시 설치를 멈춘다: 쓰던 우분투는 그대로다.
     *
     * @return 멈췄으면 true. 이미 바꿔 넣기 시작했거나 다른 일이 돌면 false
     */
    boolean cancelReplace();

    /**
     * 일하다 프로세스가 죽어 남은 일이 있으면 이어서 한다. 앱이 뜰 때 한 번.
     * 쓰던 우분투가 있는 다시 설치는 바꿔 넣기가 시작된 뒤에만 이어서 한다 (남은 것은 옛것 치우기와 패키지뿐이다). 그 전이면 쓰던 우분투가
     * 그대로이니, 다시 하려면 사람이 다시 골라야 한다
     * @return 이어서 하지 않은 까닭 (사람에게 알릴 글). 이어서 하거나 남은 일이 없으면 null
     */
    String resume();

    /**
     * 앱을 올린 뒤 깔린 우분투를 이 판에 맞춘다. 앱이 뜰 때 한 번, 뒷 스레드에서, 끊긴 일을 이은({@link #resume}) 다음에.
     * GPU 드라이버가 옛 판이면 그것만 갈아 끼우고, KWin 이 화면 버퍼를 잃어버리는 판이면 고친 것으로 바꾸고 (ADR-0084),
     * Wine 에 새 판의 몫(감싸개·FEX·글꼴)을 마저 깐다 (ADR-0071). 한 번에 하나만 돌므로 겹치면 뒤의 것이 저마다 미룬다
     */
    void checksAfterStart();

    /**
     * 디버그 인텐트 {@code debug guest <sub>} (docs/DEBUGGING.md). {@code status} 는 어느 판이나 답한다.
     *
     * @param command 낱말들 (예: "status")
     * @return 답 한 줄 (로그와 명령의 상태로 나간다)
     */
    String debug(String command);

    // ================= 데스크탑의 부품 =================
    /**
     * 꺼 둔 데스크탑을 다시 띄우기 직전 (모니터 앱 module 의 open, 메인 스레드): 미뤄 둔 KWin 바꾸기나 마무리가 있으면 지금 시작해 데스크탑을 붙잡는다.
     * 둘 다 있으면 KWin 이 먼저다 (받아 두어 짧다). 남은 하나는 다음에 띄울 때 한다.
     * 데스크탑은 방금 꺼졌으므로 떠 있는지는 다시 보지 않는다 (메인 스레드에서 /proc 을 훑지 않는다)
     * @return 시작했다 (데스크탑은 끝난 뒤 열린다)
     */
    boolean beforeDesktop();

    /** 설정의 영상 하드웨어 해독이 바뀌었다: 부품을 받아 놓거나 지운다. 메인 스레드에서 불러도 된다 */
    void videoDecodeChanged();

    /**
     * 설정 화면에 붙일 영상 하드웨어 해독의 형편. 기다리지 않으므로 메인 스레드에서 불러도 된다: 데몬에 이어지는지는 뒤에서 확인하고,
     * 답이 오면 {@link Listener} 로 알린다.
     *
     * @return 켰지만 지금 하드웨어로 풀지 못하는 이유나 진행. 없으면 null
     */
    Note videoDecodeNote();

    /**
     * 영상 하드웨어 해독의 지금 (명령 {@code video-decode status}). 데몬에 이어지는지 확인하느라 1초까지 기다릴 수 있다: 뒷 스레드에서.
     *
     * @return 한 줄, 부른 스레드의 언어로
     */
    String videoDecode();

    /**
     * Windows 프로그램을 여는 것(Wine)이 지금 깔려 있는지. 디스크를 읽는다: 뒷 스레드에서.
     *
     * @return 깔림, 사람이 지움, 없음
     */
    Wine wine();

    /**
     * 사람이 '다시 시도' 를 눌렀다 (상시 알림·명령 {@code wine finish}): 이 판의 횟수와 '나중에' 를 따지지 않는다
     * @return 시작하지 못한 까닭 (사람에게 보일 글), 시작했으면 null
     */
    String wineFinishRetry();

    /**
     * '나중에' (상시 알림·명령 {@code wine later}): 데스크탑을 바로 연다. 도는 스크립트는 끊지 않고 끝까지 간다
     * (apt·dpkg 를 중간에 끊으면 잠금과 반쯤 깐 패키지가 사람의 apt 에 남는다: 우분투 갱신·데스크톱 설치를 화면에서 멈추지 않는 것과 같은 까닭).
     * @return 붙잡고 있던 데스크탑을 열었다
     */
    boolean wineFinishLater();

    /** @return Windows 프로그램 준비가 돌며 데스크탑을 붙잡고 있다 ('나중에' 를 누를 수 있다) */
    boolean wineFinishHolding();

    /**
     * Windows 프로그램 준비가 지금 도는지.
     *
     * @return {@link Job#WINE_FINISH} 가 돌고 있으면 true
     */
    boolean wineFinishing();

    /**
     * Wine 이 깔렸는데 Windows 프로그램 준비가 안 됐고 지금 돌지도 않는지: 그러면 '다시 시도' 를 권한다 (안 됨·망 없음·이 판에서 그만둠).
     *
     * @return 권할 때면 true
     */
    boolean wineFinishNeeded();
}
