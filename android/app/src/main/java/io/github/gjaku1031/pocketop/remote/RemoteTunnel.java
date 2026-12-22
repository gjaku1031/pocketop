package io.github.gjaku1031.pocketop.remote;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * 원격 통로 하나 (docs/REMOTE.md): 폰의 우분투가 서버로 {@code ssh -R} 을 걸어, 서버에서 폰의 {@code pocketop} 명령을 부르게 한다.
 * 사람이 {@code pocketop remote open <Host>} 로 열 때만 열리고, 닫기·연결 끊김·앱이 내려감(폰을 다시 켬 포함)·시간 한도(준 때만) 가운데 먼저 오는 것에 닫힌다.
 * 기본은 시간 한도 없이 닫을 때까지다: 열려 있는 동안 폰 알림이 늘 보여({@link Display}) 사람이 잊지 않는다.
 * 다시 붙거나 앱이 다시 뜰 때 저절로 열지 않는다 (상태는 메모리에만 둔다).
 * <p>
 * 통로 토큰: 열 때마다 새로 짓고 서버에 건넨다. 앱의 명령 소켓은 첫 줄이 {@code pocketop-remote 1 <통로 토큰>} 이면 그 서버의 부름으로 받는다
 * ({@link #server}). 게스트의 토큰은 서버에 건네지 않는다. 닫으면 토큰을 버려, 서버에 남은 것이 있어도 쓰지 못한다.
 * 한 번에 통로 하나만 둔다.
 * <p>
 * 우분투의 프로그램을 띄우는 것은 {@link Port} 뒤에 있어 안드로이드 없이 돈다 (RemoteTunnelTest). 아무 스레드에서나.
 */
public final class RemoteTunnel {
    /** 원격 통로의 첫 줄 앞 (판 1) */
    public static final String HELLO = "pocketop-remote 1 ";
    /** 시간 한도 없음 (닫을 때까지): {@link #open} 의 분에 주면 */
    public static final int NO_LIMIT = 0;
    /** 시간 한도 (분): 주면 가장 짧게, 가장 길게. 주지 않으면 {@link #NO_LIMIT} */
    public static final int MIN_MINUTES = 1, MAX_MINUTES = 720;
    /** 셸에 그대로 쳐도 되고 ssh 의 옵션(-)·토큰(%)으로 읽히지 않는 Host 이름. 게스트의 pocketop-remote 와 같다 */
    static final Pattern HOST = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}");

    /** 우분투에서 도는 통로 프로그램 하나 */
    public interface Running {
        /** @return 아직 떠 있으면 true */
        boolean alive();
        /**
         * @return 서버와의 연결이 끊겨 스스로 끝났으면 true. 닫으라고 해서, 시간 한도로, 우분투가 꺼져서 끝난 것은 false.
         *         {@link #alive} 가 false 가 된 뒤에 묻는다
         */
        boolean lost();
        /** 닫고 끝날 때까지 잠깐 기다린다 (서버의 토큰 파일·소켓을 지우게) */
        void stop();
    }

    /** 우분투와 폰의 몫 */
    public interface Port {
        /**
         * 통로 프로그램을 띄워 열릴 때까지 기다린다.
         * @param host    ~/.ssh/config 의 Host 이름 ({@link #HOST} 를 지났다)
         * @param destination 허용 창에 보인 닿을 곳 ({@link #resolve}). 프로그램이 다시 풀어 다르면 열지 않는다
         * @param token   통로 토큰 (프로그램의 표준 입력으로 준다)
         * @param seconds 시간 한도. 프로그램도 이만큼 지나면 스스로 닫는다. 0 이면 한도 없음 (닫을 때까지)
         * @return 열린 통로
         * @throws IOException 열지 못함. 메시지는 사람이 읽을 한 줄 (앱의 언어)
         */
        Running start(String host, String destination, String token, long seconds) throws IOException;

        /**
         * ssh 설정에서 이 Host 가 실제로 닿을 곳을 읽는다 ({@code ssh -G}). 통로 밖의 것(다른 포워딩 등)이 설정된 Host 는 거절한다.
         * @param host ~/.ssh/config 의 Host 이름 ({@link #HOST} 를 지났다)
         * @return 닿을 곳 한 줄 ({@code user@hostname:port}, 거쳐 가면 {@code via …})
         * @throws IOException 읽지 못했거나 열 수 없는 Host. 메시지는 사람이 읽을 한 줄
         */
        String resolve(String host) throws IOException;

        /** @return 단조 시계 (ms) */
        long now();

        /** @return 벽시계 (ms, 폰에 '언제까지' 를 보일 때) */
        long wall();
    }

    /** 폰에 보이는 표시 (열려 있는 동안의 알림과 '닫기') */
    public interface Display {
        /** @return 열려 있음을 폰에 보일 수 있으면 true (알림이 꺼져 있으면 false: 그러면 열지 않는다) */
        boolean canShow();

        /**
         * 통로가 열려 있음을 폰에 보인다 (이미 보이면 고친다).
         *
         * @param host  서버 이름
         * @param until 닫히는 때 (벽시계 ms). 0 이면 시간 한도 없음 (닫을 때까지)
         */
        void shown(String host, long until);

        /** 표시를 걷는다 */
        void hidden();

        /**
         * 통로가 끊겨서 닫혔음을 폰에 알린다. 사람이 지울 때까지, 또는 다시 열 때({@link #shown})까지 남는다.
         *
         * @param host 서버 이름
         */
        void lost(String host);
    }

    private final Port port;
    private final Display display;
    private final SecureRandom random = new SecureRandom();
    // 아래는 이 객체의 잠금 아래에서만
    private String host, token;
    private long until, untilWall;
    /** 통로마다 늘리는 수: 닫힌 통로로 받아 둔 부름이 다음 통로에서 돌지 않게 ({@link #peer}) */
    private long generation;
    private Running running;
    private boolean opening, cancelled;

    /**
     * 닫힌 통로를 만든다.
     *
     * @param port    우분투의 통로 프로그램을 띄우는 길
     * @param display 폰의 표시
     */
    public RemoteTunnel(Port port, Display display) { this.port = port; this.display = display; }

    /**
     * @param host 사람이 준 이름
     * @return ~/.ssh/config 의 Host 이름으로 쓸 수 있으면 true (옵션처럼 보이는 {@code -…}, 빈칸·{@code %} 는 받지 않는다)
     */
    public static boolean validHost(String host) { return host != null && HOST.matcher(host).matches(); }

    /**
     * @param minutes 사람이 준 분, 또는 {@link #NO_LIMIT}
     * @return 시간 한도로 쓸 수 있으면 true
     */
    public static boolean validMinutes(int minutes) { return minutes == NO_LIMIT || minutes >= MIN_MINUTES && minutes <= MAX_MINUTES; }

    /**
     * 이 Host 가 닿을 곳을 읽는다 (허용 창에 보이려고). 그 값을 {@link #open} 에 주면 통로 프로그램이 다시 읽어 같을 때만 연다.
     * @param host ~/.ssh/config 의 Host 이름
     * @return 닿을 곳 한 줄 ({@code user@hostname:port [via …]})
     * @throws IOException 읽지 못했거나 열 수 없는 Host (사람이 읽을 까닭)
     */
    public String destination(String host) throws IOException {
        if (!validHost(host)) throw new ShownFailure(Texts.get(R.string.remote_bad_host, host));
        return port.resolve(host);
    }

    /**
     * 통로를 연다. 이미 다른 서버와 열려 있으면 열지 않는다. 열릴 때까지(서버에 붙고 소켓 넘기기가 될 때까지) 돌아오지 않는다.
     * @param host    ~/.ssh/config 의 Host 이름
     * @param minutes 시간 한도 (분, {@link #MIN_MINUTES}~{@link #MAX_MINUTES}). {@link #NO_LIMIT} 이면 닫을 때까지
     * @param destination 사람이 허용 창에서 본 닿을 곳 ({@link #destination}). 지금 풀린 곳이 다르면 열지 않는다
     * @return 한 일 한 줄 (앱의 언어)
     * @throws IOException 열지 못함 (사람이 읽을 까닭)
     */
    public String open(String host, int minutes, String destination) throws IOException {
        if (!validHost(host)) throw new ShownFailure(Texts.get(R.string.remote_bad_host, host));
        if (!validMinutes(minutes)) throw new ShownFailure(Texts.get(R.string.remote_bad_minutes, MIN_MINUTES, MAX_MINUTES));
        if (!display.canShow()) throw new ShownFailure(Texts.get(R.string.remote_cannot_show));
        if (destination == null || destination.isEmpty()) throw new ShownFailure(Texts.get(R.string.remote_open_failed));
        String t;
        synchronized (this) {
            check();
            if (opening) throw new ShownFailure(Texts.get(R.string.remote_busy));
            if (running != null) throw new ShownFailure(Texts.get(R.string.remote_already, this.host));
            opening = true;
            cancelled = false;
            t = newToken();
        }
        Running r = null;
        boolean drop;
        try {
            r = port.start(host, destination, t, minutes * 60L);
        } finally {
            synchronized (this) {
                opening = false;
                drop = cancelled;   // 여는 동안 닫으라고 했다
                if (r != null && !drop) {
                    this.host = host;
                    this.token = t;
                    this.running = r;
                    this.until = minutes == NO_LIMIT ? Long.MAX_VALUE : port.now() + minutes * 60_000L;
                    this.untilWall = minutes == NO_LIMIT ? 0 : port.wall() + minutes * 60_000L;
                    this.generation++;
                }
            }
        }
        if (drop) {
            r.stop();
            throw new ShownFailure(Texts.get(R.string.remote_closed, host));
        }
        display.shown(host, untilWall);
        return minutes == NO_LIMIT ? Texts.get(R.string.remote_opened_no_limit, host) : Texts.get(R.string.remote_opened, host, minutes);
    }

    /**
     * 통로를 닫는다. 열려 있지 않아도 된다.
     * @return 한 일 한 줄 (앱의 언어)
     */
    public String close() {
        String was = shut();
        return was == null ? Texts.get(R.string.remote_none) : Texts.get(R.string.remote_closed, was);
    }

    /** @return 지금 상태 한 줄 (앱의 언어) */
    public synchronized String status() {
        check();
        if (running == null) return Texts.get(R.string.remote_none);
        if (until == Long.MAX_VALUE) return Texts.get(R.string.remote_status_open_no_limit, host);
        return Texts.get(R.string.remote_status_open, host, Math.max(1, (until - port.now() + 59_999) / 60_000));
    }

    /**
     * 시간 한도가 지났거나 통로 프로그램이 끝났으면 닫는다. 앱이 몇 초마다 부른다.
     * 서버와의 연결이 끊긴 것이면 폰에 한 번 알린다 ({@link Display#lost}). 저절로 다시 열지는 않는다.
     * @return 이번에 닫았으면 true
     */
    public boolean check() {
        Running r;
        boolean late;
        synchronized (this) {
            r = running;
            if (r == null) return false;
            late = port.now() >= until;
            if (!late && r.alive()) return false;
        }
        String was = shut();   // 그사이 사람이 닫았으면 null: 알리지 않는다
        if (was != null && !late && r.lost()) display.lost(was);
        return true;
    }

    /**
     * 명령 소켓의 첫 줄이 열린 통로의 것인지. 걸린 시간으로 토큰을 알아내지 못하게 견준다.
     * @param first 붙은 쪽이 보낸 첫 줄
     * @return 맞으면 그 서버의 이름, 아니면 null (닫혔거나 시간이 지났으면 null)
     */
    public String server(String first) {
        String h, t;
        synchronized (this) {   // peer() 가 이 잠금을 쥔 채 부른다 (같은 스레드라 다시 쥘 수 있다)
            if (running == null || port.now() >= until) return null;
            h = host;
            t = token;
        }
        byte[] want = (HELLO + t).getBytes(StandardCharsets.UTF_8);
        return first != null && MessageDigest.isEqual(want, first.getBytes(StandardCharsets.UTF_8)) ? h : null;
    }

    /** 통로로 붙은 쪽: 서버 이름과, 그 통로가 아직 열려 있는지 */
    public interface Peer {
        /** @return 서버 이름 (폰이 연 Host) */
        String host();
        /** @return 붙을 때의 통로가 아직 열려 있고 시간이 남았으면 true (닫혔다 다시 열린 통로는 다른 통로다) */
        boolean open();
    }

    /**
     * {@link #server} 와 같되, 뒤에 그 통로가 아직 열려 있는지 물을 수 있다 (폰 허용을 기다리는 동안 닫혔으면 돌지 않게).
     * @param first 붙은 쪽이 보낸 첫 줄
     * @return 맞으면 그 통로의 붙은 쪽, 아니면 null
     */
    public Peer peer(String first) {
        long g;
        String h;
        synchronized (this) {
            g = generation;
            h = server(first);
            if (h == null) return null;
        }
        return new Peer() {
            @Override public String host() { return h; }
            @Override public boolean open() {
                synchronized (RemoteTunnel.this) { return running != null && generation == g && port.now() < until; }
            }
        };
    }

    /** @return 지금 열린 통로의 서버 이름. 없으면 null */
    public synchronized String host() { return running == null ? null : host; }

    /** 닫는다 → 닫은 서버의 이름 (열려 있지 않았으면 null) */
    private String shut() {
        Running r;
        String was;
        synchronized (this) {
            if (opening) cancelled = true;
            r = running;
            was = host;
            running = null;
            host = null;
            token = null;   // 이제 이 토큰으로는 들어오지 못한다
        }
        if (r == null) return null;
        r.stop();
        display.hidden();
        return was;
    }

    private String newToken() {
        byte[] b = new byte[32];
        random.nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }
}
