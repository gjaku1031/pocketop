package io.github.gjaku1031.pocketop.net;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 우분투가 듣는 포트를 폰에서 연다. 안드로이드를 부르지 않는다: 알림과 저장은 {@link Phone} 뒤에 있다.
 * <ul>
 * <li><b>폰 안</b>: 우분투의 {@code localhost} 에 닿는 포트를 저절로 폰의 {@code 127.0.0.1} 의 같은 번호로 연다. 폰의 브라우저에서
 *     {@code localhost:3000} 이 그대로 되게. 1024 아래는 안드로이드의 앱이 열 수 없다.</li>
 * <li><b>바깥</b>: 사람이 폰에서 허용한 것만, SSH 로 인사하는 서버만 연다. 로그인 없이 들이는 서버도, 어떻게 로그인하는지 알아내지 못한 서버도 열지
 *     않는다. 밖에서 연결이 올 때마다 다시 본다: 우분투의 {@code ssh.socket} 은 sshd 가 다른 설정으로 다시 떠도 포트를 쥐고 있어, 바뀐 것이 여기서는
 *     보이지 않는다. 허용한 것보다 약해졌으면 닫고 폰에 말한다.</li>
 * </ul>
 * 칸은 모두 이 객체의 잠금으로 지킨다. 오래 걸리는 것(우분투에 묻기, 연결을 넘기기)은 잠금 밖에서 한다.
 */
public final class PhonePorts implements Closeable {
    static final String TAG = "PocketopPorts";
    /** 안드로이드의 앱이 열 수 있는 가장 작은 번호 */
    public static final int LOWEST = 1024;
    /** 1024 아래의 포트를 바깥에 열 때 더하는 수: 22 는 8022 */
    private static final int LIFT = 8000;
    /** 폰 안에 저절로 여는 수의 한도. 문마다 스레드가 하나다 */
    static final int MAX_DOORS = 128;
    /** 한꺼번에 넘기는 연결의 한도. 연결마다 스레드가 둘이다 */
    private static final int MAX_LINKS = 512;
    /** 그 가운데 바깥에서 온 것의 한도 */
    private static final int MAX_OUTSIDE = 64;
    /** 바깥의 기계 하나가 쥘 수 있는 것의 한도 */
    static final int MAX_MACHINE = 16;
    /** 열 수 없는 서버를 다시 보는 틈이 길어지는 끝 (retryMs 의 배수) */
    private static final int MAX_REST = 32;
    private static final int BUFFER = 64 << 10;

    /** 이 폰에서 하는 일. 잠금을 쥔 채 부르므로 바로 돌아와야 한다 */
    interface Phone {
        /** @return 바깥에 열려 있다고 알림으로 보일 수 있는지. 보일 수 없으면 바깥에 열지 않는다 */
        boolean canShow();

        /**
         * 폰에 보일 것이 바뀌었다.
         *
         * @param now 지금 열린 것들과, 허용한 뒤 위험해져 닫은 것들. 비었으면 없다
         */
        void shown(List<Outside> now);

        /**
         * 밖에서 온 연결을 받을지. 잠금 밖에서 부른다.
         *
         * @param mine 연결이 닿은 폰의 주소
         * @return 받으면 true
         */
        boolean lets(InetAddress mine);

        /** @return 바깥에서 붙을 수 있는 폰의 주소들 */
        List<String> addresses();

        /**
         * 허용한 것을 적어 둔다.
         *
         * @param chosen 우분투의 포트마다 허용한 것
         */
        void keep(Map<Integer, Allowed> chosen);
    }

    /**
     * 사람이 허용한 것.
     *
     * @param phone    폰의 포트
     * @param password 비밀번호 로그인을 받아도 된다
     */
    record Allowed(int phone, boolean password) { }

    /** 바깥에 열기로 한 포트의 지금 */
    public enum State {
        /** 열려 있다 */
        OPEN,
        /** 우분투의 서버를 기다린다 */
        WAITING,
        /** 서버에 물어보는 중 */
        CHECKING,
        /** 폰의 그 번호를 다른 앱이 쓴다 */
        TAKEN,
        /** 열어도 되는 서버인지 확인되지 않았다 */
        REFUSED,
        /** 키만 받는 서버로 허용했는데 비밀번호도 받는다. 다시 허용해야 연다 */
        CHANGED,
        /** 묻지 않고 들이는 계정이 있다 */
        ANYONE,
        /** 우분투의 방화벽이 없다 */
        NO_FIREWALL,
        /** 알림이 꺼져 있다 */
        HIDDEN;

        /** @return 폰에 보여야 하는지 */
        boolean isTold() { return this == OPEN || this == CHANGED || this == ANYONE || this == NO_FIREWALL; }
    }

    /**
     * 바깥에 열기로 한 포트.
     *
     * @param guest    우분투의 포트
     * @param phone    폰의 포트
     * @param state    지금
     * @param password 비밀번호 로그인을 받는다
     */
    public record Outside(int guest, int phone, State state, boolean password) { }

    /** 바깥에 열기로 한 포트 하나 */
    private static final class Choice {
        final int guest, phone;
        final Fresh<SshCheck.Look> look;
        /** 비밀번호 로그인을 받아도 된다고 허용했다 */
        boolean password;
        /** 마지막으로 본 것. 아직 묻지 않았으면 null */
        SshCheck.Login login;
        boolean checking;
        /** 열 수 없어 다시 볼 때까지 남은 차례와, 그 다음에 쉴 차례 */
        int rest, nextRest = 1;
        /** 이 문으로 들어온 연결들 */
        final Set<Socket> links = ConcurrentHashMap.newKeySet();

        Choice(int guest, Allowed to, Fresh<SshCheck.Look> look) {
            this.guest = guest;
            phone = to.phone;
            password = to.password;
            this.look = look;
        }

        /** 열어도 되는가 */
        boolean sound() { return login == SshCheck.Login.KEY || login == SshCheck.Login.PASSWORD && password; }

        /** 허용했을 때보다 위험해졌는가: 들어와 있던 연결도 끊는다 */
        boolean worse() {
            return login == SshCheck.Login.PASSWORD && !password || login == SshCheck.Login.NONE || login == SshCheck.Login.NO_FIREWALL;
        }
    }

    private final Relay relay;
    private final Phone phone;
    /** 닫힌 포트와 확인되지 않은 서버를 다시 해 보는 틈 (ms) */
    private final long retryMs;
    private final ExecutorService links = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "pocketop-port-link");
        t.setDaemon(true);
        return t;
    });
    private final ScheduledExecutorService clock = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "pocketop-port-retry");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger linked = new AtomicInteger(), outsiders = new AtomicInteger();
    /** 바깥의 기계마다 쥔 연결의 수 */
    private final Map<InetAddress, Integer> machines = new ConcurrentHashMap<>();

    /** 우분투의 {@code localhost} 에서 듣는 포트들 */
    private Set<Integer> listening = Set.of();
    /** 바깥에 열기로 한 것. 열쇠는 우분투의 포트 */
    private final Map<Integer, Choice> chosen = new TreeMap<>();
    /** 열린 문. 열쇠는 폰의 포트 */
    private final Map<Integer, Door> doors = new TreeMap<>();
    /** 폰의 다른 앱이 쓰고 있어 열지 못한 번호 */
    private final Set<Integer> taken = new TreeSet<>();
    private boolean retrying, closed;
    private List<Outside> told = List.of();

    /**
     * 아직 아무것도 열지 않는다.
     *
     * @param guest   우분투에 닿는 길
     * @param phone   이 폰
     * @param kept    전에 바깥에 열기로 한 것. 열쇠는 우분투의 포트
     * @param retryMs 열지 못한 것을 다시 해 보는 틈 (ms)
     */
    PhonePorts(RelayDialer guest, Phone phone, Map<Integer, Allowed> kept, long retryMs) {
        relay = new Relay(guest);
        this.phone = phone;
        this.retryMs = retryMs;
        kept.forEach((g, to) -> chosen.put(g, choice(g, to)));
    }

    private Choice choice(int guest, Allowed to) { return new Choice(guest, to, new Fresh<>(() -> ask(guest))); }

    /**
     * 우분투가 듣는 포트가 바뀌었다.
     *
     * @param event 사건 {@code ports} (docs/avf/PROTOCOL.md). 우분투가 꺼졌으면 null
     */
    synchronized void heard(String event) {
        listening = reachable(event);
        settle();
    }

    /** @return {@code localhost} 로 닿는 포트들. 다른 주소에만 듣는 것은 그 주소로만 닿으므로 뺀다 */
    static Set<Integer> reachable(String event) {
        Set<Integer> s = new TreeSet<>();
        if (event == null) return s;
        try {
            JSONArray all = new JSONObject(event).getJSONArray("ports");
            for (int i = 0; i < all.length(); i++) {
                JSONObject p = all.getJSONObject(i);
                if (Set.of("0.0.0.0", "::", "127.0.0.1", "::1").contains(p.getString("addr"))) s.add(p.getInt("port"));
            }
        } catch (JSONException e) {
            Log.w(TAG, "포트 목록을 읽지 못함", e);
        }
        return s;
    }

    /** 있어야 할 문과 열린 문을 맞춘다. this 를 쥐고 부른다 */
    private void settle() {
        if (closed) return;
        for (Choice c : chosen.values()) {
            if (!listening.contains(c.guest)) {
                c.login = null;   // 다시 뜨면 설정이 바뀌었을 수 있다
                c.nextRest = 1;
            } else if (c.login == null && !c.checking) check(c);
        }
        boolean shows = phone.canShow();
        Map<Integer, Choice> outside = new HashMap<>();
        if (shows) for (Choice c : chosen.values()) if (c.sound()) outside.put(c.phone, c);
        Map<Integer, Integer> want = new TreeMap<>();
        for (int p : listening) if (p >= LOWEST && want.size() < MAX_DOORS) want.put(p, p);
        outside.forEach((p, c) -> want.put(p, c.guest));

        doors.entrySet().removeIf(e -> {
            Integer guest = want.get(e.getKey());
            if (guest != null && guest == e.getValue().guest && outside.containsKey(e.getKey()) == e.getValue().outside) return false;
            e.getValue().close();
            return true;
        });
        taken.clear();
        want.forEach((p, guest) -> {
            if (doors.containsKey(p)) return;
            Choice c = outside.get(p);
            try {
                doors.put(p, new Door(p, guest, c != null, c == null ? s -> pass(s, guest) : s -> passOutside(s, c)));
            } catch (IOException e) {
                taken.add(p);
            }
        });
        if (!taken.isEmpty() || chosen.values().stream().anyMatch(c -> c.login != null && !c.sound())) retryLater();
        for (Choice c : chosen.values()) if (!shows || c.worse()) cut(c);
        List<Outside> now = outside().stream().filter(o -> o.state.isTold()).collect(Collectors.toList());
        if (now.equals(told)) return;
        told = now;
        phone.shown(now);
    }

    private void retryLater() {
        if (retrying) return;
        retrying = true;
        clock.schedule(() -> {
            synchronized (this) {
                retrying = false;
                for (Choice c : chosen.values()) if (c.login != null && !c.sound() && !c.checking && --c.rest <= 0) check(c);
                settle();
            }
        }, retryMs, TimeUnit.MILLISECONDS);
    }

    private void check(Choice c) {
        c.checking = true;
        links.execute(() -> {
            SshCheck.Login l = c.look.get().login();
            synchronized (this) {
                c.checking = false;
                if (chosen.get(c.guest) != c || !listening.contains(c.guest)) return;
                looked(c, l);
            }
        });
    }

    /** 서버를 새로 봤다. this 를 쥐고 부른다 */
    private void looked(Choice c, SshCheck.Login l) {
        if (c.login != l) Log.i(TAG, "우분투의 " + c.guest + ": " + l + (c.password ? " (비밀번호까지 허용)" : " (키만 허용)"));
        c.login = l;
        if (c.sound()) c.nextRest = 1;
        else {
            c.rest = c.nextRest;
            c.nextRest = Math.min(MAX_REST, c.nextRest * 2);
        }
        settle();
    }

    private SshCheck.Look ask(int port) {
        try {
            return SshCheck.look(relay, port);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "우분투의 " + port + " 에 물어보지 못함", e);
            return new SshCheck.Look(SshCheck.Login.UNKNOWN, null);
        }
    }

    // ================= 명령이 부르는 것 =================

    /** @return 폰의 {@code localhost} 에 열린 포트들. 바깥에도 연 것은 뺀다 */
    public synchronized List<Integer> inside() {
        List<Integer> l = new ArrayList<>();
        doors.forEach((p, d) -> { if (!d.outside) l.add(p); });
        return l;
    }

    /** @return 폰의 다른 앱이 쓰고 있어 열지 못한 번호들 */
    public synchronized List<Integer> taken() { return List.copyOf(taken); }

    /** @return 바깥에 열기로 한 것들 */
    public synchronized List<Outside> outside() {
        List<Outside> l = new ArrayList<>();
        for (Choice c : chosen.values()) {
            Door d = doors.get(c.phone);
            State s = d != null && d.outside ? State.OPEN : !listening.contains(c.guest) ? State.WAITING : c.login == null ? State.CHECKING : closed(c);
            l.add(new Outside(c.guest, c.phone, s, c.login == SshCheck.Login.PASSWORD));
        }
        return l;
    }

    /** 서버를 봤는데도 닫혀 있는 까닭 */
    private State closed(Choice c) {
        return switch (c.login) {
            case NONE -> State.ANYONE;
            case NO_FIREWALL -> State.NO_FIREWALL;
            case NOT_SSH, UNKNOWN -> State.REFUSED;
            case KEY, PASSWORD -> !c.sound() ? State.CHANGED : !phone.canShow() ? State.HIDDEN : State.TAKEN;
        };
    }

    /**
     * 바깥에 열 때 쓸 폰의 번호.
     *
     * @param guest 우분투의 포트
     * @return 같은 번호. 앱이 열 수 없는 번호면 8000 을 더한 것
     */
    public static int numberFor(int guest) { return guest < LOWEST ? guest + LIFT : guest; }

    /**
     * 바깥에 열어도 되는지 본다. 열지는 않는다. 우분투에 물어보므로 몇 초 걸릴 수 있다.
     *
     * @param guest 우분투의 포트
     * @param port  폰의 포트
     * @return 비밀번호 로그인을 받으면 true
     * @throws ShownFailure 열 수 없다. 글은 그 이유
     */
    public boolean look(int guest, int port) throws ShownFailure {
        synchronized (this) {
            if (!listening.contains(guest)) throw new ShownFailure(() -> Texts.get(R.string.port_nothing, guest));
            Door d = doors.get(port);
            boolean promised = chosen.values().stream().anyMatch(c -> c.phone == port && c.guest != guest);
            if (promised || d != null && d.guest != guest || d == null && taken.contains(port)) throw new ShownFailure(() -> Texts.get(R.string.port_number_taken, port));
        }
        if (!phone.canShow()) throw new ShownFailure(() -> Texts.get(R.string.port_cannot_show));
        return switch (ask(guest).login()) {
            case KEY -> false;
            case PASSWORD -> true;
            case NOT_SSH -> throw new ShownFailure(() -> Texts.get(R.string.port_not_ssh, guest));
            case NONE -> throw new ShownFailure(() -> Texts.get(R.string.port_no_login, guest));
            case NO_FIREWALL -> throw new ShownFailure(() -> Texts.get(R.string.port_no_firewall));
            case UNKNOWN -> throw new ShownFailure(() -> Texts.get(R.string.port_unknown_login, guest));
        };
    }

    /**
     * 바깥에 연다. 닫을 때까지 남고, 우분투나 폰을 다시 켜도 다시 연다.
     *
     * @param guest    우분투의 포트
     * @param port     폰의 포트
     * @param allowed  비밀번호 로그인을 받아도 연다고 허용했다
     * @throws ShownFailure 열지 못했다. 전에 열어 둔 것은 그대로다
     */
    public void open(int guest, int port, boolean allowed) throws ShownFailure {
        boolean password = look(guest, port);   // 허용을 기다리는 사이 서버가 바뀌었을 수 있다
        if (password && !allowed) throw new ShownFailure(() -> Texts.get(R.string.port_now_password, guest));
        synchronized (this) {
            Choice was = chosen.get(guest), c = was != null && was.phone == port ? was : choice(guest, new Allowed(port, password));
            boolean before = c.password;
            c.password = password;   // 지금 받는 것까지만 허용한 것이다
            c.login = password ? SshCheck.Login.PASSWORD : SshCheck.Login.KEY;
            chosen.put(guest, c);
            settle();
            Door d = doors.get(port);
            if (d == null || !d.outside || d.guest != guest) {
                c.password = before;
                if (was == null) chosen.remove(guest); else chosen.put(guest, was);
                settle();
                throw new ShownFailure(() -> Texts.get(R.string.port_number_taken, port));
            }
            if (was != null && was != c) cut(was);
            keep();
        }
    }

    /**
     * 바깥에 연 것을 닫고, 그리로 들어와 있던 연결을 끊는다.
     *
     * @param guest 우분투의 포트. 0 이면 모두
     * @return 닫은 것들의 우분투 포트
     */
    public synchronized List<Integer> shut(int guest) {
        List<Choice> gone = chosen.values().stream().filter(c -> guest == 0 || c.guest == guest).collect(Collectors.toList());
        for (Choice c : gone) chosen.remove(c.guest);
        settle();
        for (Choice c : gone) cut(c);
        if (!gone.isEmpty()) keep();
        return gone.stream().map(c -> c.guest).collect(Collectors.toList());
    }

    private void keep() {
        Map<Integer, Allowed> m = new TreeMap<>();
        for (Choice c : chosen.values()) m.put(c.guest, new Allowed(c.phone, c.password));
        phone.keep(m);
    }

    private static void cut(Choice c) { for (Socket s : c.links) shutQuietly(s); }

    /** 알림이 지워졌거나 켜졌을 때 다시 맞춘다. 바로 돌아온다 */
    void showAgain() {
        clock.execute(() -> {
            synchronized (this) {
                told = List.of();
                settle();
            }
        });
    }

    /** @return 바깥에서 붙을 수 있는 폰의 주소들 */
    public List<String> addresses() { return phone.addresses(); }

    /** 모든 문을 닫는다. 허용한 것은 남는다 */
    @Override public synchronized void close() {
        closed = true;
        for (Door d : doors.values()) d.close();
        doors.clear();
        for (Choice c : chosen.values()) cut(c);
        clock.shutdownNow();
        links.shutdown();
    }

    // ================= 연결 =================

    /** 폰 안에서 온 연결 */
    private void pass(Socket s, int guest) { pass(s, linked, MAX_LINKS, () -> { }, () -> join(s, relay.tcpFramed(guest), new byte[0])); }

    /** 바깥에도 연 문으로 온 연결 */
    private void passOutside(Socket s, Choice c) {
        InetAddress machine = s.getInetAddress();
        if (machines.merge(machine, 1, Integer::sum) > MAX_MACHINE) {
            leave(machine);
            shutQuietly(s);
            return;
        }
        pass(s, outsiders, MAX_OUTSIDE, () -> leave(machine), () -> {
            if (!phone.lets(s.getLocalAddress())) return;
            c.links.add(s);
            try {
                synchronized (this) {
                    if (chosen.get(c.guest) != c || !c.sound()) return;   // 그사이 닫았다
                }
                s.setKeepAlive(true);   // 말없이 사라진 기계의 연결을 언젠가는 놓는다
                SshCheck.Greeted g = SshCheck.greet(relay, c.guest, stand(machine));
                if (g == null) {
                    Log.w(TAG, "바깥에서 온 연결을 끊음: 우분투의 " + c.guest + " 가 SSH 로 인사하지 않음");
                    return;
                }
                try (RelayLink guest = g.link()) {
                    if (stillSound(c, g.host())) join(s, guest, g.read());
                }
            } finally {
                c.links.remove(s);
            }
        });
    }

    private void leave(InetAddress machine) { machines.computeIfPresent(machine, (m, n) -> n == 1 ? null : n - 1); }

    /** 서버에 이은 뒤에, 그 서버가 지금도 허용한 대로인지 다시 본다. 약해졌으면 문을 닫는다. 알아내지 못했으면 이 연결만 잇지 않는다 */
    private boolean stillSound(Choice c, String host) {
        SshCheck.Look l = c.look.get();
        synchronized (this) {
            if (closed || chosen.get(c.guest) != c || !listening.contains(c.guest)) return false;
            if (l.login() == SshCheck.Login.UNKNOWN || l.login() == SshCheck.Login.NOT_SSH) {
                Log.w(TAG, "바깥에서 온 연결을 끊음: 우분투의 " + c.guest + " 가 로그인을 어떻게 받는지 알아내지 못함 (" + l.login() + ")");
                return false;
            }
            if (c.login != l.login()) looked(c, l.login());
            return c.sound() && host.equals(l.host());
        }
    }

    /** 연결 하나의 일 */
    private interface Job {
        void run() throws IOException;
    }

    private void pass(Socket s, AtomicInteger count, int max, Runnable end, Job job) {
        if (count.incrementAndGet() > max) {
            count.decrementAndGet();
            end.run();
            shutQuietly(s);
            return;
        }
        try {
            links.execute(() -> {
                try {
                    s.setTcpNoDelay(true);
                    job.run();
                } catch (IOException e) {
                    Log.i(TAG, "연결을 넘기지 못함: " + e);
                } finally {
                    count.decrementAndGet();
                    end.run();
                    shutQuietly(s);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {   // 닫는 중
            count.decrementAndGet();
            end.run();
            shutQuietly(s);
        }
    }

    /**
     * 밖의 기계를 대신할 주소. sshd 는 비밀번호를 거듭 틀린 주소를 한동안 막는데, 모두 {@code 127.0.0.1} 이면 아무나 모두를 막을 수 있다.
     *
     * @return {@code 127.1.0.1} 부터 {@code 127.254.255.254} 사이의 주소. 같은 기계면 늘 같다. 폰 안에서 온 것이면 null
     */
    static String stand(InetAddress from) {
        if (from.isLoopbackAddress()) return null;
        int h = java.util.Arrays.hashCode(from.getAddress()) * 0x9E3779B1;
        return "127." + (1 + (h >>> 24) % 254) + "." + (h >>> 16 & 255) + "." + (1 + (h >>> 8 & 255) % 254);
    }

    /** 두 연결을 끝까지 잇고 둘 다 닫는다. 한쪽이 "다 보냈다" 고 해도 다른 쪽은 이어진다 */
    private void join(Socket s, RelayLink guest, byte[] first) throws IOException {
        try (s; guest) {
            Thread up = new Thread(() -> {
                try {
                    copy(s.getInputStream(), guest.output());
                    guest.output().close();
                } catch (IOException e) {
                    shutQuietly(guest);
                    shutQuietly(s);
                }
            }, "pocketop-port-up");
            up.setDaemon(true);
            up.start();
            s.getOutputStream().write(first);
            copy(guest.input(), s.getOutputStream());
            s.shutdownOutput();
            up.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void copy(InputStream from, OutputStream to) throws IOException {
        byte[] b = new byte[BUFFER];
        for (int n; (n = from.read(b)) >= 0; ) to.write(b, 0, n);
    }

    private static void shutQuietly(Closeable c) {
        try {
            c.close();
        } catch (IOException e) {
            Log.i(TAG, "닫다가: " + e);
        }
    }

    /**
     * 적어 둔 꼴로.
     *
     * @param chosen 우분투의 포트마다 허용한 것
     * @return {@code 22:8022,2222:2222:password}
     */
    static String write(Map<Integer, Allowed> chosen) {
        List<String> l = new ArrayList<>();
        chosen.forEach((g, to) -> l.add(g + ":" + to.phone + (to.password ? ":password" : "")));
        return String.join(",", l);
    }

    /** {@link #write} 의 거꾸로. 읽을 수 없는 것은 넘긴다 */
    static Map<Integer, Allowed> read(String kept) {
        Map<Integer, Allowed> m = new TreeMap<>();
        for (String one : kept.split(",")) {
            String[] w = one.split(":");
            try {
                int guest = Integer.parseInt(w[0]), port = Integer.parseInt(w[1]);
                if (valid(guest, port)) m.put(guest, new Allowed(port, w.length > 2 && w[2].equals("password")));
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
                if (!one.isEmpty()) Log.w(TAG, "적어 둔 포트를 읽지 못함: " + one);
            }
        }
        return m;
    }

    /**
     * 열 수 있는 번호들인지.
     *
     * @param guest 우분투의 포트
     * @param port  폰의 포트
     * @return 맞으면 true
     */
    public static boolean valid(int guest, int port) { return guest > 0 && guest < 65536 && port >= LOWEST && port < 65536; }
}
