package io.github.gjaku1031.pocketop.moonlight;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.pacesetter.ActualRefresh;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.function.Supplier;

/**
 * 문라이트 스트림: 스트림 PC 와의 페어링·연결·끊기와, 모니터 Surface 를 빌려 쓰는 순서를 정한다.
 * 세션({@code Session})이 하나 가지고 Activity·Presentation 보다 오래 산다. 화면 쪽은 Surface 가 생기고 사라진 것만 알린다:
 * Surface 가 사라져도(Activity 가 다시 만들어짐, 모니터가 잠깐 빠짐) 연결은 그대로 두고, 새 Surface 가 오면 디코더만 다시 붙인다.
 * 5분({@link #MONITOR_WAIT_MS}) 안에 오지 않으면 사용자가 끊은 것처럼 끊는다: 소리·데이터·PC 의 화면 보내기가 끝없이 이어지지 않게.
 * <p>
 * 규칙: 모니터 앱이 문라이트가 되면({@link #enter}) 마지막 스트림 PC 에 붙고, 다른 모니터 앱으로 가면({@link #leave})
 * 연결만 끊는다. PC 세션(Apollo 의 실행 중인 앱·가상 디스플레이)은 남아서 돌아오면 resume 으로 다시 붙는다.
 * PC 세션을 끝내는 것은 {@link #quit} 뿐이다.
 * <p>
 * 메인 스레드 전용. 안드로이드와 상류 코드는 {@link Engine} 뒤에 있어 이 클래스는 순서만 안다 (단위 테스트가 가짜 엔진으로 돌린다).
 * <p>
 * 키·마우스는 {@link StreamInput} 이 영상이 오는 동안에만 보낸다 ({@link #input}).
 * <p>
 * 뒤 이슈가 붙일 자리: 소리·게임패드는 {@link Engine} 에 메서드를 더하고 {@link State#STREAMING} 일 때만 부른다.
 * 끊긴 뒤 자동으로 다시 붙기·알림은 {@link #ended} 에서 시작한다. PC 여러 대는 {@link Store} 를 넓힌다.
 */
public final class MoonlightStream {
    /** 문라이트 연결의 상태. 폰 화면 타일과 모니터의 상태 글이 이것을 따른다. */
    public enum State {
        /** 연결 없음 */
        IDLE,
        /** PC 에서 PIN 을 넣기를 기다림 */
        PAIRING,
        /** 연결을 맺는 중 */
        CONNECTING,
        /** 영상이 오는 중 */
        STREAMING
    }

    /** 스트림 PC 클립보드를 받는 쪽 (운영: ClipboardHub). 메인 스레드에서 불린다 */
    public interface PcClipboard {
        /**
         * PC 클립보드의 글 (빌 수 있다)
         *
         * @param text 받은 글
         */
        void got(String text);
        /**
         * 가져오지 않았거나 못 가져왔다. why 는 로그 한 줄 (글 내용 없음)
         *
         * @param why 까닭 한 줄
         */
        void skipped(@NotShown("로그: 가져오지 않은 까닭") String why);
    }

    /** 스트림이 기기와 상류 코드에 시키는 일. 운영은 {@link AndroidStreamEngine}. 결과 콜백은 모두 메인 스레드로, 부른 뒤에 온다 */
    public interface Engine {
        /**
         * PC 와 페어링한다. 사용자가 PC 에서 PIN 을 넣을 때까지 걸린다. 5분 안에 끝나지 않으면 failed("시간 초과 …")
         *
         * @param pc     PC 주소
         * @param pin    PC 에 넣을 숫자 4자리
         * @param result 결과를 한 번 받을 곳
         */
        void pair(StreamPc.Endpoint pc, String pin, PairResult result);
        /** 진행 중인 페어링을 그만둔다: 기다리던 요청까지 끊는다. 그 페어링의 결과는 더 오지 않는다. 없으면 아무 일도 없다 */
        void cancelPair();
        /**
         * 연결을 시작한다. PC 에 실행 중인 세션이 있으면 이어 붙고(resume) 없으면 새로 띄운다(launch). 30초 안에 붙지 못하면 ended("연결 시간 초과 …")
         *
         * @param pc       붙을 PC
         * @param settings 화질
         * @param events   이 연결의 소식을 받을 곳
         */
        void connect(StreamPc pc, StreamSettings settings, Events events);
        /** 지금 연결(맺는 중 포함)만 끊는다. PC 세션은 남긴다. 그 연결의 Events 는 더 오지 않는다 ({@link Events#noPcSession} 만 빼고) */
        void disconnect();
        /**
         * 디코더가 그릴 Surface 를 알린다 ({@code android.view.Surface}, 없으면 null). 연결 중이면 디코더를 내리거나 다시 만든다.
         * null 로 부르고 돌아오면 어느 스레드도 옛 Surface 를 건드리지 않는다.
         * refreshHz 는 모니터가 실제로 도는 주사율 ({@link MoonlightStream#monitorHz}, F-39: {@code Display} 의 값이 아니다)
         *
         * @param surface   그릴 Surface, 없으면 null
         * @param refreshHz 모니터가 실제로 도는 주사율 (Hz, Surface 가 없으면 0)
         */
        void setSurface(Object surface, float refreshHz);
        /**
         * 재 보는 스위치 (진단 낱말 {@code moon throttle}): 영상 Surface 의 '프레임 넣는 쪽 늦추기' 를 안드로이드 기본대로 둘지 끌지.
         * 저장하지 않는다. 앱이 다시 뜨면 기본(켬)이다
         *
         * @param on true 면 기본대로 켬, false 면 끔, null 이면 바꾸지 않고 묻기만
         * @return 답 한 줄
         */
        String producerThrottling(Boolean on);
        /**
         * PC 세션(실행 중인 앱·가상 디스플레이)을 끝낸다. 결과를 한 번 준다 (PC 가 10초 안에 답하지 않으면 시간 초과라는 글)
         *
         * @param pc     세션을 끝낼 PC
         * @param result 결과를 한 번 받을 곳
         */
        void quit(StreamPc pc, QuitResult result);
        /**
         * 지금 통계 한 덩이 (디버그 인텐트 stats)
         *
         * @return 여러 값을 담은 한 줄
         */
        String stats();
        /**
         * 폰 사용량 패널의 수. 붙어 있지 않으면 null
         *
         * @return 수, 또는 null
         */
        default StreamUsage usage() { return null; }
        /**
         * 프레임 흐름 (디버그 인텐트 frames): 최근 프레임들이 단계마다 어디서 끊겼는지 한 줄 ({@link FrameTrace.Summary}).
         * 프레임마다의 기록도 파일로 남긴다
         *
         * @return 한 줄
         */
        String frames();
        /**
         * 키 시각 기록을 파일로 남기고 그 자리를 한 마디로
         *
         * @param t 남길 기록
         * @return 파일 자리나 남기지 못한 까닭
         */
        @NotShown("디버그 인텐트의 답")
        default String writeKeyTimes(KeyTiming t) { return "파일로 남기지 않음"; }
        /**
         * 스트림 PC 의 클립보드에 글을 넣는다 (Apollo {@code actions/clipboard}). 네트워크는 메인 스레드 밖에서 하고,
         * PC 가 받았으면 메인 스레드에서 delivered 를 부른다. 붙어 있지 않거나 Apollo 가 아니거나 실패하면 부르지 않는다 (까닭은 로그)
         *
         * @param text      넣을 글
         * @param delivered PC 가 받으면 부를 것
         */
        default void sendClipboard(String text, Runnable delivered) { }
        /**
         * 스트림 PC 의 클립보드 글을 가져온다 (Apollo {@code GET actions/clipboard}). 네트워크는 메인 스레드 밖에서 하고,
         * 결과는 메인 스레드로 to 에 한 번 (받은 글, 또는 못 받은 까닭). Apollo 는 스트림이 붙어 있는 기기에만 주므로, 이 요청 뒤에
         * {@link #disconnect} 를 부르면 연결은 요청이 끝난 뒤에(상한 있음) 멈춘다. 붙어 있지 않으면 to.skipped
         *
         * @param to 결과를 받을 곳
         */
        default void pullClipboard(PcClipboard to) { }

        // ----- 입력. 보낼 때를 정하는 것은 {@link StreamInput}. 붙어 있지 않으면 아무 일도 없다 -----
        /**
         * 안드로이드 키 하나를 PC 로 보낸다 (상류 KeyboardTranslator 가 Windows 가상 키로 바꾼다).
         * modifiers 는 {@link StreamInput}.MOD_* 의 합. 바꿀 수 없는 키면 보내지 않고 false
         *
         * @param keyCode   안드로이드 키코드
         * @param scanCode  KeyEvent 의 scanCode
         * @param deviceId  보낸 입력 장치
         * @param down      누름이면 참
         * @param modifiers 수식키 비트
         * @return 보냈으면 참
         */
        boolean sendKey(int keyCode, int scanCode, int deviceId, boolean down, int modifiers);
        /**
         * Windows 가상 키(VK)를 그대로 보낸다 (한/영, PC 커서 토글 조합)
         *
         * @param vk        Windows 가상 키 번호
         * @param down      누름이면 참
         * @param modifiers 수식키 비트 ({@link StreamInput}.MOD_* 의 합)
         */
        void sendVk(int vk, boolean down, int modifiers);
        /**
         * 절대 좌표: 기준 크기(width × height) 안의 (x, y). PC 가 제 화면 크기로 늘린다
         *
         * @param x      가로 자리 (0 ~ width)
         * @param y      세로 자리 (0 ~ height)
         * @param width  기준 너비
         * @param height 기준 높이
         */
        void sendMousePosition(int x, int y, int width, int height);
        /**
         * 상대 이동 (마우스가 움직인 양 그대로)
         *
         * @param dx 가로 이동 (오른쪽이 양수)
         * @param dy 세로 이동 (아래가 양수)
         */
        void sendMouseMove(int dx, int dy);
        /**
         * 마우스 버튼. button 은 {@link StreamInput}.BUTTON_*
         *
         * @param button 버튼 번호
         * @param down   누름이면 참
         */
        void sendMouseButton(int button, boolean down);
        /**
         * 휠. 한 칸이 120 (Windows 의 WHEEL_DELTA), vertical 은 위로·horizontal 은 오른쪽으로 양수
         *
         * @param vertical   세로 (120 이 한 칸)
         * @param horizontal 가로 (120 이 한 칸)
         */
        void sendScroll(int vertical, int horizontal);

        // ----- PC 커서 확인: 영상에 PC 커서가 보이는지 영상을 읽어 본다. 쓰는 쪽은 {@link StreamInput} -----
        /**
         * afterMs 뒤에 지금 화면으로 나간 영상(디코더가 마지막으로 내보낸 프레임)의 한 사각형을 읽는다. 사각형 (x, y, w, h) 는
         * {@link #sendMousePosition} 과 같은 기준 크기 refW × refH 안의 좌표이고, 읽은 화소는 스트림 해상도다.
         * 결과는 메인 스레드로 한 번: 영상이 없거나 읽지 못하면 null
         *
         * @param x       사각형 왼쪽 (기준 크기 안)
         * @param y       사각형 위 (기준 크기 안)
         * @param w       사각형 너비
         * @param h       사각형 높이
         * @param refW    기준 너비
         * @param refH    기준 높이
         * @param afterMs 기다릴 시간 (ms)
         * @param done    결과를 받을 곳 (null 을 받을 수 있다)
         */
        void peek(int x, int y, int w, int h, int refW, int refH, long afterMs, java.util.function.Consumer<Peek> done);
        /**
         * ms 뒤에 메인 스레드에서 r 을 부른다
         *
         * @param ms 기다릴 시간 (ms)
         * @param r  부를 것
         */
        void later(long ms, Runnable r);
        /**
         * 지금 시각 (ns). {@link Peek#shownNs} 와 같은 시계
         *
         * @return ns
         */
        long nowNs();
        /**
         * 로그 한 줄 (운영: logcat 태그 PocketopMoonlight)
         *
         * @param line 한 줄
         */
        void log(@NotShown("로그") String line);
        /**
         * 깊은 잠에도 흐르는 시각 (ms, 운영 SystemClock.elapsedRealtime). 와이파이 쉼 글을 5분 두는 시계
         *
         * @return ms
         */
        long elapsedMs();
        /**
         * ms 동안 폰이 깊이 잠들지 않게 한다: {@link #later} 는 폰이 잠든 동안 멈춘다. 앞에 건 것은 이것으로 바뀐다
         *
         * @param ms 깨워 둘 시간 (ms). 0 이면 그만둔다 (그 앞에 시킨 연결 멈추기가 끝난 뒤에 놓는다)
         */
        void stayAwake(long ms);
        /**
         * 모바일 데이터가 켜져 있는지: 와이파이 쉼 글이 "모바일 데이터 끄기" 를 권하므로 켜져 있을 때만 알린다.
         * 운영은 TelephonyManager.isDataEnabled, 못 읽으면 설정 mobile_data. 그것도 모르면 null (알리지 않는다)
         *
         * @return 켜졌으면 참, 꺼졌으면 거짓, 모르면 null
         */
        Boolean mobileDataOn();

    }

    /** 읽은 영상 한 조각 ({@link Engine#peek}) */
    public static final class Peek {
        /** ARGB 화소 w × h 개 (한 줄씩) */
        public final int[] argb;
        public final int w, h;
        /** 읽은 프레임을 디코더에 넣은 시각 ({@link Engine#nowNs} 의 시계). 모르면 0 */
        public final long shownNs;

        /**
         * 읽은 조각을 만든다 (배열은 사본 없이 쥔다).
         *
         * @param argb    ARGB 화소 w × h 개
         * @param w       너비 (스트림 해상도의 화소)
         * @param h       높이
         * @param shownNs 디코더에 넣은 시각 (ns), 모르면 0
         */
        public Peek(int[] argb, int w, int h, long shownNs) {
            this.argb = argb;
            this.w = w;
            this.h = h;
            this.shownNs = shownNs;
        }
    }

    /** PC 세션 끝내기의 결과 */
    public interface QuitResult {
        /**
         * message 는 보일 글. endedSession 은 실행 중이던 PC 세션을 이 요청이 끝냈는지: 끝낼 PC 세션이 없었거나(Apollo 가 다시 뜬 뒤 등),
         * 끝내지 못했거나, 끝냈는지 모르면(시간 초과) false
         *
         * @param message      보일 글
         * @param endedSession 이 요청이 PC 세션을 끝냈으면 참
         */
        void done(String message, boolean endedSession);
    }

    /** 페어링의 결과. 둘 가운데 하나를 한 번 부른다. */
    public interface PairResult {
        /**
         * 페어링이 됐다.
         *
         * @param pc 페어링한 PC (인증서·UUID 를 담은 것)
         */
        void paired(StreamPc pc);
        /**
         * 페어링하지 못했다 (PIN 이 틀림·시간 초과·망).
         *
         * @param why 보일 한 줄. 폰 화면과 터미널이 각자의 언어로 꺼낸다
         */
        void failed(Supplier<String> why);
    }

    /** 연결 하나의 소식 */
    public interface Events {
        /**
         * 연결 단계가 바뀜 (보여 줄 이름)
         *
         * @param name 단계 이름
         */
        void stage(String name);
        /**
         * 연결을 맺다가 PC 에 실행 중인 PC 세션이 없는 것을 봤다 (곧 새로 띄운다, launch). 있으면(resume) 오지 않는다.
         * 연결이 아니라 PC 의 소식이라, 이 연결을 버린 뒤에도 온다 ({@link Engine#disconnect} 의 약속에서 이것만 예외)
         */
        void noPcSession();
        /** 연결됨: 영상이 오기 시작한다 */
        void started();
        /**
         * 끝남: 맺지 못했거나, 망이 끊겼거나, PC 가 끝냈다. 엔진은 이미 정리했다
         *
         * @param why 보일 한 줄
         */
        void ended(String why);
        /**
         * 스트림 PC 가 요청한 주사율(askedMilliHz)이 아니라 gotMilliHz 쯤으로 보낸다. PC 세션에 이어 붙으면(resume)
         * Apollo 는 가상 디스플레이를 다시 만들지 않아 예전 주사율 그대로다. 연결마다 한 번. 다시 띄울지는 스트림이 정한다
         * ({@link RelaunchDecision.Attempt#rateSeen}: 다른 주사율 갈래일 때만, {@link RelaunchDecision#RELAUNCH_PERCENT})
         *
         * @param askedMilliHz 요청한 주사율 (mHz)
         * @param gotMilliHz   잰 주사율 (mHz)
         */
        void rateMismatch(int askedMilliHz, int gotMilliHz);
        /**
         * 와이파이 쉼을 봤다 ({@link WifiNap.Watch}: 받음이 2.2초 박자로 0.2초씩 빈다, F-36). 쉼이 이어지면 10초마다 다시 온다.
         * 근거는 엔진이 로그에 남겼다
         */
        public void wifiNap();
        /** VPN 앱을 지나는 스트림에서 프레임을 자주 잃는다 ({@link VpnLoss.Watch}). 연결마다 한 번 */
        public void vpnLoss();
    }

    /** 스트림 PC 와 화질 설정을 간직하는 곳. 운영은 SharedPreferences ({@link AndroidStreamEngine.PrefsStore}) */
    public interface Store {
        /**
         * 고른 스트림 PC (마지막으로 페어링했거나 폰 화면에서 고른 것). 없으면 null
         *
         * @return PC, 또는 null
         */
        StreamPc lastPc();
        /**
         * 페어링한 PC 를 목록에 두고(같은 UUID 면 바꿈) 고른다
         *
         * @param pc 페어링한 PC
         */
        void savePc(StreamPc pc);
        /**
         * 페어링한 PC 들 (여러 대). 기본은 고른 것 하나만 아는 저장소
         *
         * @return 고칠 수 있는 새 목록
         */
        default java.util.List<StreamPc> pcs() {
            StreamPc p = lastPc();
            return p == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(java.util.Collections.singletonList(p));
        }
        /**
         * 목록의 PC 하나를 고른다
         *
         * @param pc 고를 PC
         */
        default void selectPc(StreamPc pc) { savePc(pc); }
        /**
         * 목록에서 지운다. 고른 PC 였으면 남은 첫 PC 를 고른다 (없으면 고른 것 없음)
         *
         * @param uuid 지울 PC 의 고유 ID
         */
        void removePc(String uuid);
        /**
         * 화질 설정 값 ({@link StreamSettings} 의 KEY_*). 없으면 null
         *
         * @param key 설정 키
         * @return 값, 또는 null
         */
        String setting(String key);
        /**
         * value 가 null 이면 지운다 (기본값으로)
         *
         * @param key   설정 키
         * @param value 값, 또는 null
         */
        void setSetting(String key, String value);
    }

    private final Engine engine;
    private final Store store;
    private final StreamInput input;
    /** 키 지연 재기 (디버그 keytime). 켰을 때만 적는다 */
    private final KeyTiming keyTiming = new KeyTiming();

    private State state = State.IDLE;
    /** 마지막 {@link #pair} 의 PIN ({@link #pairingPin} 이 PAIRING 동안만 내보인다) */
    private String pairingPin;
    /** 보일 글이 없음 */
    private static final Supplier<String> NO_MESSAGE = () -> "";
    /** 모니터와 폰에 보일 한 줄. 없으면 빈 글. {@link #say} 로만 바꾼다 */
    private Supplier<String> message = NO_MESSAGE;
    /** message 에 PIN 이 들어 있을 때, 로그에 남길 가린 글. 없으면 null (message 그대로 남겨도 된다) */
    private Supplier<String> loggedMessage;
    /** 지금 글이 '모니터 주사율을 재는 중' 이다 */
    private boolean measuring;
    /** 마지막 페어링이 됐다 */
    private boolean pairedOk;
    /** 모니터 앱이 문라이트다 */
    private boolean active;
    /** 연결되어 있기를 바란다: Surface 가 오면 붙는다. 사용자가 끊었거나 연결이 실패하면 false */
    private boolean wanted;
    private Object surface;
    /** 스트리밍 중에 모니터가 빠졌을 때 연결을 두는 시간 (사용자가 정한 5분). 화면 글 moon_monitor_gone 의 수와 같다 */
    static final long MONITOR_WAIT_MS = 5 * 60_000;
    /** 연결을 둔 채 모니터를 기다리기 시작한 시각 ({@link Engine#elapsedMs}). 기다리지 않으면 0 */
    private long monitorGoneAt;
    /** 모니터를 기다릴 때마다 오르는 번호: 앞의 기다림이 건 시계는 번호가 달라 버려진다 */
    private int monitorWait;
    private int width, height;
    /** 지금 Surface 가 올라간 모니터와 해상도를 가르는 글 ({@link #surfaceReady}). 모르면 null */
    private String monitorWho;
    /**
     * 모니터의 도는 주사율 (기준 화면 옆의 module): 요청 주사율·잰 주사율 적어 두기·첫 연결 미루기·붙은 채 바뀜이 모두 이것을
     * 본다. 바뀜 소식(기준 화면·모드가 바뀜, 박자를 다 잼)에 {@link #checkMonitorRate}
     */
    private final ActualRefresh rate;
    /** PC 세션을 다시 띄울지의 기억과 판정. 여기서는 답대로 실행만 한다 ({@link #act}) */
    private final RelaunchDecision decision;
    /** 와이파이 쉼을 머리줄에 띄울지. 연결이 바뀌어도 잊지 않는다 ({@link WifiNap.Notice}) */
    private final WifiNap.Notice nap = new WifiNap.Notice(WifiNap.SHOW_MS);
    /** VPN 탓 손실을 머리줄에 띄울지 */
    private final WifiNap.Notice vpn = new WifiNap.Notice(VpnLoss.SHOW_MS);
    /** 지금 붙었거나 붙는 중인 PC */
    private StreamPc pc;
    /** 페어링·연결을 새로 시작하거나 버릴 때마다 올린다. 옛 콜백은 번호가 달라 버려진다 */
    private int generation;
    /** 상태나 글이 바뀌면 부를 Activity (모니터 화면). 칸 하나: 마지막에 붙은 Activity 가 덮는다 */
    private Runnable listener;
    /** 상태나 글이 바뀌면 부를 쪽 그 밖 (폰 화면 상태 모으기): 여럿 */
    private final java.util.List<Runnable> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** 영상이 오기 시작할 때마다 (폰 클립보드를 PC 에 한 번 보낸다). 듣는 쪽은 하나 */
    private Runnable onStarted;
    /** PC 클립보드를 받는 쪽. 하나, 없으면 가져오지 않는다 */
    private PcClipboard pcClipboard;

    /**
     * 문라이트 스트림을 만든다. 프로세스에 하나다. 메인 스레드에서 쓴다.
     *
     * @param engine 실제로 PC 와 말하는 쪽
     * @param store  PC 와 화질 설정을 간직하는 곳
     * @param rate   모니터가 실제로 도는 주사율 (바뀌면 다시 본다)
     */
    public MoonlightStream(Engine engine, Store store, ActualRefresh rate) {
        this.engine = engine;
        this.store = store;
        this.rate = rate;
        this.input = new StreamInput(engine);
        this.decision = new RelaunchDecision(store);
        rate.listen(this::checkMonitorRate);
    }

    // ================= 보기 =================
    /**
     * 지금 상태.
     *
     * @return 상태 (null 이 아니다)
     */
    public State state() { return state; }

    /**
     * 마지막으로 시작한 페어링이 됐는지
     *
     * @return 됐으면 참
     */
    public boolean pairedOk() { return pairedOk; }

    /**
     * 지금 페어링에서 PC 에 넣을 PIN (페어링 중이 아니면 null). 폰 문라이트 페이지가 크게 보인다. 누가 {@link #pair} 를 불렀든 (명령·디버그)
     *
     * @return PIN 4자리, 또는 null
     */
    public String pairingPin() { return state == State.PAIRING ? pairingPin : null; }

    /**
     * 화면에 보일 상태 글 (앱 언어). 없으면 빈 글.
     *
     * @return 글
     */
    public String message() { return message.get(); }

    /**
     * 영상이 모니터에 보이는 중: 영상이 오고 그릴 Surface 가 있다. 스트림 중에 모니터가 빠지면 연결은 이어져도 false
     *
     * @return 보이면 참
     */
    public boolean onMonitor() { return state == State.STREAMING && surface != null; }

    /**
     * 폰 사용량 패널에 보일 수. 영상이 모니터에 보이는 동안만({@link #onMonitor}), 아니면 null: 모니터가 빠지면 디코더가 쉬어
     * 엔진에는 마지막 1초의 수만 남는다
     *
     * @return 수, 또는 null
     */
    public StreamUsage usage() { return onMonitor() ? engine.usage() : null; }

    /**
     * 스트림 PC 로 가는 키·마우스. 영상이 오는 동안에만 보낸다
     *
     * @return 입력 (늘 같은 것)
     */
    public StreamInput input() { return input; }

    /**
     * 키 시각 재기 (디버그 명령 {@code keytime}).
     *
     * @return 늘 같은 것
     */
    public KeyTiming keyTiming() { return keyTiming; }

    /**
     * 로그·디버그 답에 쓰는 한 줄. PIN 은 가려져 있다 (화면에 보일 글은 {@link #message})
     *
     * @return 한 줄
     */
    public String status() {
        String m = (loggedMessage != null ? loggedMessage : message).get();
        return state + (m.isEmpty() ? "" : " — " + m);
    }

    /**
     * 폰 머리줄에 와이파이 쉼 글(PhoneHeadline)을 띄운다: 마지막으로 본 지 {@value WifiNap#SHOW_MS}ms 안.
     * 연결이 끊긴 뒤에도 그대로다. 사라질 때도 듣는 쪽({@link #setListener}·{@link #addListener})을 부른다
     *
     * @return 띄우면 참
     */
    public boolean wifiNapping() { return nap.showing(engine.elapsedMs()); }

    /**
     * 와이파이 쉼 글의 할 일: 모바일 데이터가 켜져 있었으면 true (끄기), 아니면 false (공유기 채널 바꾸기)
     *
     * @return 모바일 데이터를 끄라고 권하면 참
     */
    public boolean napMobileData() { return nap.mobileData(); }

    /**
     * 폰 머리줄에 VPN 탓 손실 글을 띄운다: 알린 지 {@value VpnLoss#SHOW_MS}ms 안. 나머지는 {@link #wifiNapping} 과 같다
     *
     * @return 띄우면 참
     */
    public boolean vpnLosing() { return vpn.showing(engine.elapsedMs()); }

    /**
     * 폰 화면 타일의 작은 글씨
     *
     * @return 상태나 PC 이름
     */
    public String label() {
        switch (state) {
            case PAIRING: return Texts.get(R.string.moonlight_pairing);
            case CONNECTING: return Texts.get(R.string.moonlight_connecting);
            case STREAMING: return pc == null ? Texts.get(R.string.moonlight_connected) : pc.name;
            default: {
                StreamPc last = store.lastPc();
                return last == null ? Texts.get(R.string.moonlight_no_pc) : last.name;
            }
        }
    }

    /**
     * 상태나 글이 바뀌면 r 을 부른다: Activity 칸 (모니터 화면). 새 Activity 가 붙으면 옛 것을 덮는다
     *
     * @param r 부를 것
     */
    public void setListener(Runnable r) { listener = r; }

    /**
     * r 이 지금 칸에 있을 때만 뗀다: 새 Activity 가 먼저 붙고 옛 Activity 가 나중에 떨어져도 새 것은 남는다
     *
     * @param r 뗄 것
     */
    public void clearListener(Runnable r) { if (listener == r) listener = null; }

    /**
     * 상태나 글이 바뀌면 r 도 부른다 (Activity 칸과 따로, 여럿: 폰 화면 상태 모으기)
     *
     * @param r 부를 것
     */
    public void addListener(Runnable r) { listeners.add(r); }

    /**
     * {@link #addListener} 로 붙인 r 을 뗀다
     *
     * @param r 뗄 것
     */
    public void removeListener(Runnable r) { listeners.remove(r); }

    /**
     * 영상이 오기 시작할 때마다 부른다 (ClipboardHub). 듣는 쪽은 하나
     *
     * @param r 부를 것
     */
    public void setOnStarted(Runnable r) { onStarted = r; }

    /**
     * r 이 지금 듣는 쪽일 때만 뗀다
     *
     * @param r 뗄 것
     */
    public void clearOnStarted(Runnable r) { if (onStarted == r) onStarted = null; }

    /**
     * 스트림 PC 의 클립보드에 넣는다. 영상이 오는 동안에만 보내고, 보내기 시작했으면 true.
     * PC 가 받았으면 나중에 메인 스레드에서 delivered 를 부른다 (받은 것만 '보냄'으로 기록하게)
     *
     * @param text      넣을 글
     * @param delivered PC 가 받으면 부를 것
     * @return 보내기 시작했으면 참
     */
    public boolean sendClipboard(String text, Runnable delivered) {
        if (state != State.STREAMING) return false;
        engine.sendClipboard(text, delivered);
        return true;
    }

    /**
     * PC 클립보드를 받는 쪽을 둔다 (ClipboardHub). 듣는 쪽은 하나
     *
     * @param to 받는 쪽
     */
    public void setPcClipboard(PcClipboard to) { pcClipboard = to; }

    /**
     * to 가 지금 듣는 쪽일 때만 뗀다
     *
     * @param to 뗄 쪽
     */
    public void clearPcClipboard(PcClipboard to) { if (pcClipboard == to) pcClipboard = null; }

    /**
     * 스트림 PC 의 클립보드를 가져와 듣는 쪽에 준다. 영상이 오는 동안에만: 가져오기 시작했으면 true.
     * Apollo 가 아니면 묻지 않고 건너뛴다고만 알린다 (클립보드는 Apollo 만 준다).
     * 계기는 문라이트를 떠날 때(모니터 앱 바뀜·사용자가 끊음, 여기서 끊기 전에 부른다)와 Pocketop 이 포커스를 다시 얻을 때(ClipboardHub)
     *
     * @return 가져오기 시작했으면 참
     */
    public boolean pullClipboard() {
        PcClipboard to = pcClipboard;
        if (state != State.STREAMING || pc == null || to == null) return false;
        if (!pc.apollo) { to.skipped("PC 클립보드: Apollo 가 아니라 가져오지 않음"); return false; }
        engine.pullClipboard(new PcClipboard() {
            // 답이 올 때의 듣는 쪽에 준다 (그사이 Activity 가 바뀌었을 수 있다). 끊은 뒤에 와도 PC 에서 복사한 글이라 넘긴다
            @Override public void got(String text) { PcClipboard now = pcClipboard; if (now != null) now.got(text); }
            @Override public void skipped(String why) { PcClipboard now = pcClipboard; if (now != null) now.skipped(why); }
        });
        return true;
    }

    // ================= 모니터 앱 · Surface =================
    /** 모니터 앱이 문라이트가 됐다: 마지막 스트림 PC 에 붙는다 (Surface 가 아직 없으면 올 때) */
    public void enter() {
        active = true;
        wanted = true;
        decision.userAsked();
        beatPolls = 0;
        if (state == State.IDLE) say("");
        tryConnect();
        changed();
    }

    /** 다른 모니터 앱으로 갔다: 연결만 끊는다. 진행 중인 페어링은 그대로 둔다 (PC 에서 PIN 을 넣으면 저장된다) */
    public void leave() {
        active = false;
        wanted = false;
        dropAfterClipboard(NO_MESSAGE);
        changed();
    }

    /**
     * 모니터에 그릴 Surface 가 생겼다(또는 같은 Surface 의 크기가 정해졌다). who 는 그 모니터와 해상도를 가르는 글({@link #monitorWho},
     * 모르면 null: 모니터·주사율마다 잰 주사율을 따로 간직한다), width·height 는 모니터 해상도. 이 안에서 연결을 시작할 수 있다
     *
     * @param s      그릴 Surface ({@code android.view.Surface})
     * @param who    모니터와 해상도를 가르는 글, 모르면 null
     * @param width  모니터 너비 (px)
     * @param height 모니터 높이 (px)
     */
    public void surfaceReady(Object s, String who, int width, int height) {
        this.monitorWho = who;
        this.width = width;
        this.height = height;
        boolean swapped = s != surface;
        if (swapped) {
            // 시계가 늦게 돌아 아직 끊지 않았어도 5분이 넘었으면 이어 가지 않는다
            if (monitorGoneAt != 0 && engine.elapsedMs() - monitorGoneAt >= MONITOR_WAIT_MS) monitorNeverCame();
            stopMonitorWait();
            surface = s;
            engine.setSurface(s, (float) monitorHz());
        }
        if (tryConnect() || swapped) changed();
        // 붙은 채 모니터를 다시 꽂았다: 박자를 이미 잰 뒤면 여기서, 아니면 잰 뒤에 (도는 주사율의 바뀜 소식)
        if (swapped) checkMonitorRate();
    }

    /**
     * 모니터와 해상도를 가르는 글 ("DEL-61815-DELL S2725DC 2560x1440"): who 는 EDID 의 제조사·제품 번호·이름(없으면 화면 이름),
     * 해상도를 모르면(0) 붙이지 않는다. 글자·숫자·{@code @ ._-} 밖의 글자는 {@code _} 로. 주사율은 {@link #monitorId} 가 스트림이 실제로
     * 도는 것을 붙인다 (같은 모니터도 주사율마다 실제 값이 다르다, QHD 60 은 59.951Hz). 잰 주사율을 쓰기(F-39) 전의 MonitorPresentation.monitorId
     * (모드의 주사율까지 한 글)와 60Hz 모니터에서 같은 글이라 그때 적어 둔 주사율을 그대로 쓴다
     *
     * @param who    EDID 의 제조사·제품 번호·이름, 또는 화면 이름
     * @param width  너비 (px, 모르면 0)
     * @param height 높이 (px, 모르면 0)
     * @return 가르는 글
     */
    public static String monitorWho(String who, int width, int height) {
        String size = width > 0 && height > 0 ? " " + width + "x" + height : "";
        return (who + size).replaceAll("[^\\p{Alnum}@ ._-]", "_");
    }

    /**
     * 모니터가 실제로 도는 주사율 (Hz, F-39, {@link ActualRefresh#hz}): 기준 화면이 모니터일 때 잰 박자가 모드나 SurfaceFlinger 가
     * 확인한 대체 주사율과 맞으면 박자의 것 (연결 순간 경주로 120Hz 에 붙은 모니터는 119.998), 아니면 모드의 것
     *
     * @return Hz
     */
    public double monitorHz() { return rate.hz(); }

    /**
     * 모니터와 그 주사율을 가르는 글 (간직한 주사율의 키, {@link StreamSettings#monitorFpsKey}): 모니터·해상도와 실제 주사율의 반올림
     * ("DEL-… 2560x1440@120"). 모드의 주사율이 아니다: 경주로 120Hz 에 붙은 모니터의 모드는 60 이다 (F-39). 모르면 null
     */
    private String monitorId() {
        return monitorWho == null ? null : monitorWho + "@" + Math.round(monitorHz());
    }

    /**
     * 그 Surface 가 사라졌다. 연결은 {@link #MONITOR_WAIT_MS} 동안 둔다. 연결은 Surface 가 있어야 시작하므로, 모니터 없이 이어지는
     * 연결은 모두 여기를 지난다 (맺는 중에 빠진 것도)
     *
     * @param s 사라진 Surface (지금 것이 아니면 아무 일 없다)
     */
    public void surfaceGone(Object s) {
        if (s != surface) return;
        surface = null;
        engine.setSurface(null, 0);
        if (state == State.CONNECTING || state == State.STREAMING) waitForMonitor();
        changed();
    }

    /** 모니터가 다시 오기를 기다린다. 그동안 폰을 깨워 둔다: 잠들면 시계가 멈춰 5분이 지켜지지 않는다 */
    private void waitForMonitor() {
        int mine = ++monitorWait;
        monitorGoneAt = engine.elapsedMs();
        engine.stayAwake(MONITOR_WAIT_MS);
        engine.later(MONITOR_WAIT_MS, () -> {
            if (mine != monitorWait) return;
            monitorNeverCame();
            changed();
        });
    }

    /** 모니터가 왔거나 연결이 끝났다 */
    private void stopMonitorWait() {
        if (monitorGoneAt == 0) return;
        monitorGoneAt = 0;
        monitorWait++;
        engine.stayAwake(0);
    }

    /** 5분 동안 모니터가 오지 않았다: {@link #disconnect} 와 같은 길로 끊고 (PC 세션은 남는다) 까닭을 보인다 */
    private void monitorNeverCame() {
        engine.log("모니터 없이 " + MONITOR_WAIT_MS / 60_000 + "분이 지나 스트리밍을 끊는다");
        wanted = false;
        dropAfterClipboard(() -> Texts.get(R.string.moon_monitor_gone));
    }

    // ================= 명령 =================
    /**
     * {@link #pair} 를 시작할 수 없는 까닭. 화면의 글을 바꾸는 pair 와 따로 두어, 명령은 부른 쪽의 언어로 꺼낸다
     *
     * @param spec 주소 글
     * @param pin  숫자 4자리
     * @return 읽을 때의 언어로 꺼낼 까닭, 시작할 수 있으면 null
     */
    public Supplier<String> cannotPair(String spec, String pin) {
        if (StreamPc.Endpoint.parse(spec) == null) return () -> StreamFailure.Reason.ADDRESS.text() + ": " + spec;
        return pin == null || !pin.matches("\\d{4}") ? () -> Texts.get(R.string.moon_bad_pin) : null;
    }

    /**
     * 스트림 PC 와 페어링한다. spec 은 "주소" 나 "주소:포트", pin 은 PC 의 Apollo 웹 화면에 넣을 숫자 4자리. 답(로그에 남는다)에는 PIN 이 가려져 있다
     *
     * @param spec 주소 글
     * @param pin  숫자 4자리
     * @return 답 한 줄
     */
    public String pair(String spec, String pin) {
        Supplier<String> no = cannotPair(spec, pin);
        if (no != null) return no.get();
        StreamPc.Endpoint e = StreamPc.Endpoint.parse(spec);
        dropConnection(NO_MESSAGE);
        if (state == State.PAIRING) engine.cancelPair();   // 앞의 페어링은 새 것으로 바꾼다
        int mine = ++generation;
        state = State.PAIRING;
        pairingPin = pin;
        pairedOk = false;
        // PIN 은 화면(모니터·폰)에만 보이고 로그·디버그 답에는 가려서 남긴다
        // 페어링 전에는 서버를 모른다: Apollo·Sunshine 둘 다 웹 화면의 PIN 칸에 넣는다
        message = () -> Texts.get(R.string.moon_enter_pin, e.address, pin);
        loggedMessage = () -> Texts.get(R.string.moon_enter_pin, e.address, "****");
        engine.pair(e, pin, new PairResult() {
            @Override public void paired(StreamPc paired) {
                // 늦게 온 결과라도 PC 에서는 페어링이 끝났다: 인증서는 버리지 않는다.
                // 같은 PC 를 다시 페어링한 것이면 더해 둔 다른 주소들은 남긴다
                StreamPc was = StreamPc.find(store.pcs(), paired.uuid);
                StreamPc keep = paired;
                for (String spec : was == null ? java.util.Collections.<String>emptyList() : was.alt) {
                    StreamPc more = keep.withAlt(spec);
                    if (more != null) keep = more;
                }
                store.savePc(keep);
                if (mine != generation) return;
                state = State.IDLE;
                pairedOk = true;
                say(R.string.moon_paired, paired.name);
                wanted = true;
                tryConnect();
                changed();
            }
            @Override public void failed(Supplier<String> why) {
                if (mine != generation) return;
                state = State.IDLE;
                say(() -> Texts.get(R.string.moon_pair_failed, why.get()));
                changed();
            }
        });
        changed();
        return status();
    }

    // ================= PC 목록·화질 (폰 화면의 문라이트 페이지) =================
    /**
     * 페어링한 PC 들.
     *
     * @return 고칠 수 있는 새 목록
     */
    public java.util.List<StreamPc> pcs() { return store.pcs(); }

    /**
     * 고른 스트림 PC (다음 연결이 갈 곳). 없으면 null
     *
     * @return PC, 또는 null
     */
    public StreamPc selected() { return store.lastPc(); }

    /**
     * 다른 PC 를 고른다. 붙어 있던 연결은 끊고(PC 세션은 남는다) 모니터 앱이 문라이트면 새 PC 에 붙는다
     *
     * @param target 고를 PC
     * @return 상태 한 줄
     */
    public String select(StreamPc target) {
        StreamPc cur = store.lastPc();
        if (cur != null && cur.uuid.equals(target.uuid) && state != State.IDLE) return status();
        dropConnection(NO_MESSAGE);
        store.selectPc(target);
        if (active) { wanted = true; tryConnect(); }
        changed();
        return status();
    }

    /**
     * 다음에 붙을 PC 만 고른다 (명령 {@code stream pc select}). {@link #select} 와 달리 여기서 붙지 않는다: 다른 PC 와 맺는 중이거나
     * 붙어 있던 연결은 끊고(PC 세션은 남는다) 그대로 둔다. 이미 고른 PC 면 아무것도 바꾸지 않는다 (붙어 있던 것도 그대로)
     *
     * @param target 고를 PC (목록에 있는 것)
     * @return 붙어 있던 연결을 끊었으면 참
     */
    public boolean choose(StreamPc target) {
        StreamPc cur = store.lastPc();
        if (cur != null && cur.uuid.equals(target.uuid)) return false;
        boolean dropped = state == State.CONNECTING || state == State.STREAMING;
        if (dropped) disconnect();   // 고르기 전에: 떠날 때의 클립보드는 붙어 있던 PC 의 것이다
        store.selectPc(target);
        changed();
        return dropped;
    }

    /**
     * 목록에서 지운다 (페어링 기록만: PC 쪽 기기 목록은 PC 웹 화면에서 지운다). 붙어 있던 PC 면 끊는다
     *
     * @param target 지울 PC
     */
    public void forget(StreamPc target) {
        if (pc != null && pc.uuid.equals(target.uuid)) dropConnection(NO_MESSAGE);
        store.removePc(target.uuid);
        changed();
    }

    /**
     * 화질 설정 하나 (값이 null·빈 글이면 기본으로). 맞지 않는 값이면 false. 다음 연결부터
     *
     * @param key   설정 키
     * @param value 값 (null·빈 글이면 기본)
     * @return 저장했으면 참
     */
    public boolean setSetting(String key, String value) {
        String v = value == null ? "" : value.trim();
        if (!StreamSettings.valid(key, v)) return false;
        store.setSetting(key, v.isEmpty() ? null : v);
        changed();
        return true;
    }

    /**
     * 저장된 화질 값 (없으면 null = 기본)
     *
     * @param key 설정 키
     * @return 값, 또는 null
     */
    public String setting(String key) { return store.setting(key); }

    /**
     * 다음 연결의 화질 (모니터 크기를 합친 것)
     *
     * @return 화질
     */
    public StreamSettings nextSettings() { return StreamSettings.from(store, width, height, monitorId(), monitorHz()); }

    /**
     * 고른 스트림 PC 에 붙는다. spec 을 주면 그 PC 가 맞는지 확인한다
     *
     * @param spec 확인할 "주소" 나 "주소:포트", 없으면 null
     * @return 답 한 줄
     */
    public String connect(String spec) {
        StreamPc target = store.lastPc();
        if (target == null) return Texts.get(R.string.moon_no_pc_pair);
        if (spec != null && !target.matches(spec)) return Texts.get(R.string.moon_other_pc, spec, target);
        if (state != State.IDLE) return Texts.get(R.string.moon_already, status());
        if (!active) return Texts.get(R.string.moon_not_in_front);
        wanted = true;
        decision.userAsked();
        say("");
        tryConnect();
        changed();
        return status();
    }

    /**
     * 고른 스트림 PC 의 주소들. 같은 PC 에 닿는 길이 둘일 때 (같은 집의 사설 주소와 tailnet 주소) 둘 다 적어 두면, 붙을 때
     * 가까운 주소부터 두드려 보고 답하는 첫 주소로 간다 ({@link StreamPc#routes}). 페어링은 그대로다 — HTTPS 는 페어링 때 받은
     * PC 인증서만 믿으므로, 다른 기계의 주소를 넣으면 그 주소로는 붙지 못할 뿐이다.
     *
     * @param action {@code list} 지금 주소들(붙을 때 두드리는 차례로) · {@code add} 다른 주소를 더함 · {@code remove} 더한 주소를 뺌 ·
     *               {@code set} 처음 주소를 바꿈 (끊은 뒤에)
     * @param spec   "주소" 나 "주소:포트" ({@code list} 면 보지 않는다)
     * @return 됐는지와 보일 글
     */
    public StreamAnswer address(String action, String spec) {
        StreamPc target = store.lastPc();
        if (target == null) return StreamAnswer.notNow(() -> Texts.get(R.string.moon_no_pc_pair));
        StreamPc.Endpoint e = action.equals("add") || action.equals("set") ? StreamPc.Endpoint.parse(spec) : null;
        StreamPc next;
        switch (action) {
            case "list": return StreamAnswer.done(() -> Texts.get(R.string.moon_addresses_of, target.name, routesText(target)));
            case "add":
                if (e == null) return StreamAnswer.badAddress(() -> Texts.get(R.string.moon_address_unreadable, spec));
                next = target.withAlt(spec);
                if (next == null) return StreamAnswer.notNow(() -> Texts.get(R.string.moon_address_exists, routesText(target)));
                break;
            case "remove":
                next = target.withoutAlt(spec);
                if (next == null) return StreamAnswer.badAddress(() -> Texts.get(R.string.moon_address_not_added, spec, routesText(target)));
                break;
            case "set":
                if (state != State.IDLE) return StreamAnswer.notNow(() -> Texts.get(R.string.moon_address_busy, status()));
                if (e == null) return StreamAnswer.badAddress(() -> Texts.get(R.string.moon_address_unreadable, spec));
                next = target.at(e.address, e.port);
                break;
            default: throw new IllegalArgumentException(action);
        }
        store.savePc(next);
        changed();
        return StreamAnswer.done(() -> Texts.get(R.string.moon_addresses, routesText(next)));
    }

    /** 디버그 낱말 {@code address} 의 꼴을 {@link #address(String, String)} 로 읽는다. 맞지 않으면 null */
    private String address(String[] a) {
        boolean word = a.length > 1 && (a[1].equals("add") || a[1].equals("rm"));
        if (a.length == 1) return address("list", "").text().get();
        if (a.length == 3 && word) return address(a[1].equals("add") ? "add" : "remove", a[2]).text().get();
        if (a.length == 2 && !word) return address("set", a[1]).text().get();
        return null;
    }

    private static String routesText(StreamPc pc) {
        StringBuilder b = new StringBuilder();
        for (StreamPc.Endpoint e : pc.routes()) b.append(b.length() == 0 ? "" : " → ").append(e.near() ? Texts.get(R.string.moon_address_near, e.spec()) : e.spec());
        return b.toString();
    }

    /**
     * 연결(또는 페어링 기다리기)을 그만둔다. PC 세션은 남는다. 다시 붙으려면 connect 나 타일
     *
     * @return 상태 한 줄
     */
    public String disconnect() {
        wanted = false;
        if (state == State.PAIRING) {
            generation++;
            engine.cancelPair();
            state = State.IDLE;
            say(R.string.moon_pair_cancelled);
        } else if (state != State.IDLE) {
            dropAfterClipboard(() -> Texts.get(R.string.moon_disconnected));
        }
        changed();
        return status();
    }

    /**
     * PC 커서를 영상을 보지 않고 한 번 뒤집는다 (디버그 명령 pccursor, 시험용: 끈 PC 커서를 확인이 다시 켜는지 본다). 영상이 오는 동안에만
     *
     * @return 답 한 줄
     */
    public String flipPcCursor() { return input.flipPcCursor(); }

    /**
     * 연결을 끊고 PC 세션(실행 중인 앱·가상 디스플레이)도 끝낸다. 그 PC 가 못 낸 주사율을 간직한 것도 잊는다 ({@link RelaunchDecision#userQuit})
     *
     * @return 상태 한 줄, 끝낼 PC 가 없으면 그 글
     */
    public String quit() { return quit(true); }

    /**
     * {@link #quit()} 을 명령에서: 끝낼 PC 가 없는 것을 됐다고 답하지 않게 가른다. PC 의 답은 기다리지 않는다 (나중에 상태 글로 온다)
     *
     * @return 됐는지와 보일 글
     */
    public StreamAnswer endSession() {
        if (pc == null && store.lastPc() == null) return StreamAnswer.notNow(() -> Texts.get(R.string.moon_no_pc));
        quit();
        return StreamAnswer.done(this::status);
    }

    /**
     * {@link #quit()} 과 같되, pullClipboard 가 false 면 끊기 전에 PC 클립보드를 가져오지 않는다 (곧 다시 붙는 끝내기 — 주사율을
     * 맞추려 끝내고 다시 띄울 때 등 — 는 사용자가 문라이트를 떠나는 것이 아니다)
     */
    String quit(boolean pullClipboard) {
        String none = quit(pullClipboard, null);
        return none != null ? none : status();
    }

    /**
     * Pocketop 종료 (종료 타일): {@link #quit()} 과 같은 길로 끊고 PC 세션을 끝낸다. 곧 프로세스를 내리므로 PC 클립보드는 가져오지 않는다.
     * PC 의 답(길어야 엔진의 시간 제한)이 오면 done(결과 한 줄). 스트림 PC 가 없으면 바로
     *
     * @param done 결과 한 줄을 받을 곳 (한 번)
     */
    public void quitForExit(java.util.function.Consumer<String> done) {
        String none = quit(false, done);
        if (none != null) done.accept(none);
    }

    /** 끊고 PC 세션을 끝낸다. PC 의 답이 오면 done (null 이면 없음). 끝낼 스트림 PC 가 없으면 그 글 (아무것도 하지 않는다), 시작했으면 null */
    private String quit(boolean pullClipboard, java.util.function.Consumer<String> done) {
        StreamPc target = pc != null ? pc : store.lastPc();
        if (target == null) return Texts.get(R.string.moon_no_pc);
        decision.userQuit(target.uuid);
        endPcSession(target, () -> Texts.get(R.string.moon_ending_session, target.name), pullClipboard, (result, endedSession) -> {
            if (done != null) done.accept(result);
            if (state != State.IDLE) return;
            say(result);
            changed();
        });
        return null;
    }

    /**
     * 연결을 끊고 PC 세션을 끝낸다 ({@link #quit(boolean)} 과 주사율을 맞추려 다시 띄우기({@link #relaunch})가 함께 쓴다).
     * pullClipboard 가 false 면 끊기 전에 PC 클립보드를 가져오지 않는다. 끝나면 then (메인 스레드)
     */
    private void endPcSession(StreamPc target, Supplier<String> msg, boolean pullClipboard, QuitResult then) {
        wanted = false;
        if (pullClipboard) dropAfterClipboard(msg);
        else dropConnection(msg);
        engine.quit(target, (result, endedSession) -> {
            // 상태를 보기 전에 알린다: 결과를 기다리지 않고 다시 붙기 시작했어도 Pocketop 이 PC 세션을 끝낸 것은 사실이다
            if (endedSession) decision.pcSessionEnded(target.uuid);
            then.done(result, endedSession);
        });
        changed();
    }

    /**
     * 진단 낱말 {@code pocketop "debug moon <명령>"} 한 줄을 처리하고 답 한 줄을 준다 (docs/DEBUGGING.md).
     * 폰 화면의 문라이트 화면이 생기기 전의 임시 진입이다.
     *
     * @param command 명령 한 줄
     * @return 답 한 줄
     */
    @NotShown("디버그 인텐트의 답과 로그")
    public String debug(String command) {
        String[] a = command.trim().split("\\s+");
        switch (a[0]) {
            case "pair": return a.length == 3 ? pair(a[1], a[2]) : "쓰는 법: pair <주소> <PIN 4자리>";
            case "connect": return connect(a.length > 1 ? a[1] : null);
            case "address": {
                String said = address(a);
                return said != null ? said : "쓰는 법: address | address add <주소[:포트]> | address rm <주소[:포트]> | address <주소[:포트]> (처음 주소 바꾸기, 끊은 뒤에)";
            }
            case "disconnect": return disconnect();
            case "quit": return quit();
            case "status": return status();
            case "stats": return engine.stats();
            case "frames": return engine.frames();
            case "keytime": {
                if (a.length > 1 && (a[1].equals("on") || a[1].equals("off"))) keyTiming.setOn(a[1].equals("on"));
                else if (a.length > 1) return "쓰는 법: keytime [on|off]";
                return keyTiming.report() + " | " + engine.writeKeyTimes(keyTiming);
            }
            case "set": {
                if (a.length < 2) return "쓰는 법: set <fps|bitrate|codec|ull|app|pacing|margin|slack|res> [값] (값을 비우면 기본으로)";
                String value = a.length > 2 ? command.trim().split("\\s+", 3)[2] : "";
                if (!StreamSettings.valid(a[1], value)) return "쓸 수 없는 설정: " + a[1] + " " + value;
                store.setSetting(a[1], value.isEmpty() ? null : value);
                return "다음 연결부터: " + nextSettings();
            }
            case "monitor": {
                // 이 모니터에서 잰 주사율. forget 은 지운다: 다음 연결 때 다시 재어 적는다
                String id = monitorId();
                if (id == null) return "모니터를 몰라요 (문라이트 화면이 모니터에 뜬 적이 없어요)";
                String key = StreamSettings.monitorFpsKey(id);
                if (a.length > 1 && a[1].equals("forget")) store.setSetting(key, null);
                else rememberMonitorFps();
                String fps = store.setting(key);
                return "모니터 " + id + ": 간직한 주사율 " + (fps == null ? "없음" : fps + " Hz") + " | " + rate.describe()
                        + " | 다음 연결: " + nextSettings();
            }
            case "throttle": {
                if (a.length > 1 && !a[1].equals("on") && !a[1].equals("off")) return "쓰는 법: throttle [on|off]";
                return engine.producerThrottling(a.length > 1 ? (Boolean) a[1].equals("on") : null);
            }
            case "input": return input.status();
            case "pccursor": return flipPcCursor();
            // pccheck 의 영상 확인 결과는 1초쯤 뒤 로그 'PC 커서 확인: …' 줄 (StreamInput)
            case "pccheck": {
                input.checkPcCursor(null);
                return "PC 커서 확인 시작 (결과는 로그 'PC 커서 확인:' 줄)";
            }
            // 와이파이 쉼: 빈 값 = 머리줄 글이 떠 있는지와 모바일 데이터, seen = 본 것으로 친다 (머리줄 확인용:
            // 통계 스레드의 판정은 건너뛴다. 글은 지금 모바일 데이터가 켜졌는지에 따른다)
            case "wifinap": {
                if (a.length > 1 && a[1].equals("seen")) napSeen();
                else if (a.length > 1) return "쓰는 법: wifinap [seen]";
                Boolean data = engine.mobileDataOn();
                return "와이파이 쉼 머리줄 글: " + (wifiNapping() ? "떠 있음 (" + WifiNap.SHOW_MS / 60_000 + "분 안에 봄)" : "없음")
                        + " | 모바일 데이터 " + (data == null ? "모름" : data ? "켬" : "끔");
            }
            // VPN 탓 손실: 빈 값 = 머리줄 글이 떠 있는지, seen = 본 것으로 친다 (머리줄 확인용)
            case "vpnloss": {
                if (a.length > 1 && a[1].equals("seen")) vpnSeen();
                else if (a.length > 1) return "쓰는 법: vpnloss [seen]";
                return "VPN 탓 손실 머리줄 글: " + (vpnLosing() ? "떠 있음 (" + VpnLoss.SHOW_MS / 60_000 + "분 안에 봄)" : "없음");
            }
            default: return "모르는 명령: " + a[0] + " (pair·connect·address·disconnect·quit·status·stats·frames·set·monitor·throttle·input·pccursor·pccheck·wifinap·vpnloss)";
        }
    }

    /**
     * 그 디버그 명령이 모니터 앱을 문라이트로 바꿔야 하는지 (화면에 PIN 안내·영상이 보여야 하는 명령)
     *
     * @param command 디버그 명령 한 줄
     * @return pair·connect 면 참
     */
    public static boolean opensMonitorApp(String command) {
        String c = command.trim();
        return c.startsWith("pair ") || c.equals("connect") || c.startsWith("connect ");
    }

    // ================= 안 =================
    /**
     * 지금 잰 모니터 박자를 그 모니터의 주사율로 적어 둔다. 기준 화면이 모니터가 아닐 때(무선 디버깅이 꺼진 뒤 등)와
     * 다음에 Pocketop 이 막 떴을 때는 잴 수 없어 적어 둔 값으로 스트림을 요청한다
     */
    private void rememberMonitorFps() {
        String id = monitorId();
        if (id == null) return;
        String key = StreamSettings.monitorFpsKey(id), fps = rate.measuredFps();   // 박자와 이름 주사율을 한 잠금에서
        if (StreamSettings.monitorFpsChanged(store.setting(key), fps)) store.setSetting(key, fps);
    }

    /**
     * 연결 전에 모니터 박자를 기다리는 가장 긴 시간과 다시 보는 간격. Pocketop 이 막 떴을 때 기준 화면을 다시 걸기까지 2.6초
     * (12-02 실기: 프로세스 시작 → APPLIED, 걸기는 시작 1.5초 뒤), 걸린 뒤 박자 재기 0.25~0.5초가 든다. 1초로는 모자라다
     */
    static final long BEAT_WAIT_MS = 5_000, BEAT_POLL_MS = 200;
    /** 이번 연결 시도에서 박자를 기다리며 다시 본 수 (연결을 시작하면 0) */
    private int beatPolls;
    private boolean beatPollQueued;

    /**
     * 모니터 박자를 모르는데 곧 잴 수 있어 연결을 미룰 때 (F-39). 기준 화면이 걸리기 전에 붙으면 모니터 모드의 60
     * (DisplayManager 의 값)과 그 키에 적어 둔 59.951 로 요청해, 120Hz 모니터에 59.948 을 요청하고 PC 세션이 없으면 60Hz 세션을
     * 띄운다 (12-06 08:13·08:23 실기: Pocketop 이 뜨고 0.3초 만의 첫 자동 연결). {@value #BEAT_WAIT_MS}ms 가 지나면 아는 것으로 붙는다
     */
    private boolean monitorBeatComing() {
        return rate.beatNs() == 0 && rate.coming() && beatPolls * BEAT_POLL_MS < BEAT_WAIT_MS;
    }

    private void queueBeatPoll() {
        if (beatPollQueued) return;
        beatPollQueued = true;
        engine.later(BEAT_POLL_MS, () -> {
            beatPollQueued = false;
            beatPolls++;
            if (tryConnect()) changed();
        });
    }

    /** 붙을 조건이 다 맞으면 연결을 시작한다. 상태나 글을 바꿨으면 true */
    private boolean tryConnect() {
        if (!active || !wanted || state != State.IDLE) return false;
        StreamPc target = store.lastPc();
        if (target == null) {
            wanted = false;
            say(R.string.moon_no_pc_pair);
            return true;
        }
        if (surface == null) {
            say(R.string.moon_waiting_monitor);
            return true;
        }
        if (monitorBeatComing()) {
            boolean shown = measuring;
            say(R.string.moon_measuring);
            measuring = true;
            queueBeatPoll();
            return !shown;
        }
        pc = target;
        int mine = ++generation;
        state = State.CONNECTING;
        say(R.string.moon_connecting_to, target.name);
        rememberMonitorFps();
        StreamSettings settings = StreamSettings.from(store, width, height, monitorId(), monitorHz());
        if (beatPolls > 0) {
            long beat = rate.beatNs();
            engine.log("모니터 박자를 " + beatPolls * BEAT_POLL_MS + "ms 기다림: " + (beat > 0
                    ? String.format(java.util.Locale.US, "잰 박자 %.3fHz 로 붙는다", 1e9 / beat)
                    : "다 기다려도 몰라 모드의 " + Math.round(rate.modeHz()) + "Hz·적어 둔 값으로 붙는다 (기준 화면을 보세요)"));
        }
        beatPolls = 0;
        // set fps 로 정한 요청은 모니터를 따르지 않는다: 붙은 채 모니터 주사율이 바뀌어도 보지 않는다 (checkMonitorRate)
        boolean followsMonitor = StreamSettings.milliHzOr(store.setting(StreamSettings.KEY_FPS), 0) == 0;
        RelaunchDecision.Attempt attempt = decision.connecting(target.uuid, settings.refreshMilliHz, followsMonitor);
        engine.connect(target, settings, new Events() {
            @Override public void stage(String name) {
                if (mine != generation) return;
                say(R.string.moon_connecting_stage, target.name, name);
                changed();
            }
            @Override public void noPcSession() {
                // 번호(generation)를 보지 않는다: 버린 연결이 본 것이라도 PC 세션이 없던 것은 사실이고, 그 연결의 launch 가
                // 이미 PC 에 닿았으면 다음 연결은 resume 이라 다시 알 길이 없다
                attempt.launched();
            }
            @Override public void started() {
                if (mine != generation) return;
                state = State.STREAMING;
                say("");
                input.started(target);
                changed();
                if (onStarted != null) onStarted.run();
                // 이어 붙은 세션을 띄울 때의 요청과 견준다 (F-41)
                if (act(target, attempt.started())) return;
                // 맺는 동안 모니터 주사율이 바뀌었을 수 있다
                checkMonitorRate();
            }
            @Override public void ended(String why) {
                if (mine != generation) return;
                MoonlightStream.this.ended(why);
            }
            @Override public void rateMismatch(int askedMilliHz, int gotMilliHz) {
                if (mine != generation) return;
                act(target, attempt.rateSeen(askedMilliHz, gotMilliHz));
            }
            @Override public void wifiNap() {
                if (mine != generation) return;
                napSeen();
            }
            @Override public void vpnLoss() {
                if (mine != generation) return;
                vpnSeen();
            }
        });
        return true;
    }

    /**
     * 와이파이 쉼을 봤다: 머리줄 글을 켜고(이미 켜져 있으면 그대로), 마지막으로 본 지 {@value WifiNap#SHOW_MS}ms 뒤에 끄도록
     * 다시 본다 (그 사이 또 봤으면 그때 건 것이 끈다. 깊은 잠으로 늦게 돌아도 글은 {@link #wifiNapping} 이 깨어 있는 시계로 가린다).
     * 모바일 데이터가 꺼져 있어도 통화·문자(IMS)로 LTE 가 붙을 때 쉰다: 그때는 할 일이 달라 글이 다르다 ({@link #napMobileData}).
     * 켜졌는지 모르면 꺼진 때의 글을 쓴다: 공유기 채널 바꾸기는 어느 쪽이든 맞다
     */
    private void napSeen() {
        boolean data = Boolean.TRUE.equals(engine.mobileDataOn());
        boolean was = wifiNapping() && nap.mobileData() == data;
        nap.seen(engine.elapsedMs(), data);
        engine.later(WifiNap.SHOW_MS, () -> { if (!wifiNapping()) changed(); });
        if (!was) changed();
    }

    /** VPN 탓 손실을 머리줄에 띄우고 {@value VpnLoss#SHOW_MS}ms 뒤에 끈다 */
    private void vpnSeen() {
        vpn.seen(engine.elapsedMs());
        engine.later(VpnLoss.SHOW_MS, () -> { if (!vpnLosing()) changed(); });
        changed();
    }

    /** 판정의 답대로 한다: 로그 한 줄을 남기고, 다시 띄움이면 다시 띄운다. 다시 띄웠으면 true */
    private boolean act(StreamPc target, RelaunchDecision.Answer a) {
        if (a.log != null) engine.log(a.log);
        if (a.act != RelaunchDecision.Answer.Act.RELAUNCH) return false;
        relaunch(target, a.why);
        return true;
    }

    /**
     * 붙어 있는 동안 모니터 주사율이 다른 갈래로 바뀌었는지 본다 ({@link RelaunchDecision#monitorRate}). 도는 주사율의 바뀜 소식과
     * Surface 가 바뀐 때·붙은 때 부른다. 잰 박자가 모드나 SF 가 확인한 주사율과 맞을 때만 판정에 넘긴다 ({@link ActualRefresh#nominalHz}):
     * 아직 못 쟀으면 모드의 60 으로 읽혀(F-39) 120 스트림을 60 으로 다시 띄우게 된다. {@code set fps} 로 정한 요청은 보지 않는다
     */
    void checkMonitorRate() {
        if (state != State.STREAMING || pc == null || !decision.followsMonitor()) return;
        if (rate.beatNs() <= 0 || rate.nominalHz() == 0) return;
        // 다음 연결이 요청할 값 그대로 (그 모니터·주사율의 잰 값을 적어 두고 읽는다, tryConnect 와 같다)
        rememberMonitorFps();
        act(pc, decision.monitorRate(nextSettings().refreshMilliHz));
    }

    /**
     * PC 세션을 끝내고(quit) 새로 띄운다: 끝난 뒤 지금 모니터로 다시 붙는다 (그 PC 세션이 없으니 launch).
     * 사용자가 떠나는 것이 아니라 곧 다시 붙으므로 끊기 전 PC 클립보드 가져오기는 하지 않는다
     */
    private void relaunch(StreamPc target, String why) {
        // quit(false) 와 같은 끝내기 (클립보드 가져오기 없이). 다만 그 PC 가 못 낸 주사율(rate-cant)은 지우지 않고, 끝나면 다시 붙는다.
        // 끝내는 동안 Surface 가 바뀌어도 이어 붙지 않게 wanted 를 내린다 (그러면 다시 예전 세션이다)
        // 끝내는 동안 사용자가 붙거나 끊으면 번호가 바뀐다: 그때는 다시 붙지 않는다 (번호는 끊은 뒤에 매긴다, 결과는 그 뒤에 온다)
        int[] mine = {0};
        endPcSession(target, () -> why, false, (result, endedSession) -> {
            if (mine[0] != generation || !active || state != State.IDLE) return;
            engine.log("주사율을 맞추려 끝낸 PC 세션: " + result + " — 다시 붙는다");
            wanted = true;
            tryConnect();
            changed();
        });
        mine[0] = ++generation;
    }

    /**
     * 연결이 스스로 끝났다 (맺지 못함·망 끊김·PC 가 끝냄). 지금은 이유만 보이고 다시 붙지 않는다.
     * 다시 붙기("다시 연결 중"·30초 재시도·실패 알림)를 넣는다면 여기서 시작한다.
     */
    private void ended(String why) {
        generation++;
        input.ended();
        stopMonitorWait();
        wanted = false;
        state = State.IDLE;
        say(why);
        changed();
    }

    /** 맺는 중이거나 붙어 있는 연결을 버린다 (페어링은 건드리지 않는다) */
    /**
     * 사용자가 문라이트를 떠난다 (모니터 앱 바뀜·끊음·PC 세션 끝냄): PC 클립보드를 가져오기 시작한 뒤 연결을 끊는다.
     * Apollo 는 스트림이 붙어 있는 기기에만 클립보드를 주므로 끊기 전에 청하고, 엔진이 연결 멈추기를 그 요청 뒤에 세운다
     */
    private void dropAfterClipboard(Supplier<String> newMessage) {
        pullClipboard();
        dropConnection(newMessage);
    }

    /**
     * 연결을 끊는다. PC 클립보드는 가져오지 않는다: 사용자가 떠나는 것이 아닌 끊기(곧 다시 붙음·끊긴 뒤 정리)가 쓴다.
     * 떠날 때는 {@link #dropAfterClipboard}
     */
    private void dropConnection(Supplier<String> newMessage) {
        if (state == State.CONNECTING || state == State.STREAMING) {
            generation++;
            input.stopping();
            engine.disconnect();
            stopMonitorWait();
            state = State.IDLE;
        }
        if (state == State.IDLE) say(newMessage);
    }

    private void say(@StringRes int text, Object... args) { say(() -> Texts.get(text, args)); }

    /** 이미 글로 온 것 (엔진이 준 까닭·결과) */
    private void say(String text) { say(() -> text); }

    private void say(Supplier<String> text) {
        message = text;
        loggedMessage = null;
        measuring = false;
    }

    private void changed() {
        Runnable a = listener;
        if (a != null) a.run();
        for (Runnable r : listeners) r.run();
    }
}
