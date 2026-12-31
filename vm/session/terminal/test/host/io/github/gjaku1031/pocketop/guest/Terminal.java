package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.command.CommandSocket;
import io.github.gjaku1031.pocketop.command.Entrance;
import io.github.gjaku1031.pocketop.command.TestExchange;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.relay.TcpLink;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.vm.VmClient;
import io.github.gjaku1031.pocketop.vt.PtyProcess;
import io.github.gjaku1031.pocketop.web.GuestOpen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 앱의 터미널, 명령, 주소 열기를 진짜 relay 에 이어 본다. ../../../../../../../test.sh 가 부른다 */
public final class Terminal {
    private static final String URL = "https://example.com/?a=1&b=2";
    private static int failed;

    private static void check(String what, Object got, Object want) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ":\n  얻은 것 " + got + "\n  바란 것 " + want));
    }

    /** 늘 켜져 있는 가상 머신. die 는 앱의 프로세스가 죽은 것처럼 이어진 것을 모두 끊고 더 받지 않는다 */
    private static final class Machine implements GuestLine.Machine {
        private final RelayDialer to;
        private final Set<RelayLink> links = ConcurrentHashMap.newKeySet();
        private volatile boolean dead;

        Machine(RelayDialer to) { this.to = to; }

        @Override public void listen(VmClient.Listener l) { l.vm(VmClient.State.UP, null); }
        @Override public void listenUbuntu(java.util.function.Consumer<VmClient.Ubuntu> l) { l.accept(VmClient.Ubuntu.INSTALLED); }
        @Override public void turnOn() { throw new IllegalStateException("켜져 있다"); }

        @Override public RelayLink dial(int port) throws IOException {
            if (dead) throw new IOException("죽은 앱");
            RelayLink l = to.dial(port);
            links.add(l);
            return l;
        }

        void die() throws IOException {
            dead = true;
            for (RelayLink l : links) l.close();
        }
    }

    private static final class Ubuntu extends RelayGuest {
        Ubuntu(Machine m) { super(new GuestLine(m)); }
        @Override public GuestState state() { return new GuestState(true, null, 0, 0, null, true, false, false, null); }
    }

    /** 터미널 하나와 그것이 찍은 것 */
    private static final class Screen {
        final PtyProcess pty;
        private final StringBuilder seen = new StringBuilder();

        Screen(Guest g, GuestCommand c, int cols, int rows) throws IOException {
            pty = g.pty(c, cols, rows, 0, 0);
            Thread t = new Thread(() -> {
                char[] b = new char[65536];   // 글자의 가운데서 끊겨 올 수 있다
                try (java.io.Reader in = new java.io.InputStreamReader(pty.getInputStream(), StandardCharsets.UTF_8)) {
                    for (int n; (n = in.read(b)) >= 0; ) put(new String(b, 0, n));
                } catch (IOException e) {
                    put("<<" + e + ">>");
                }
                put("<<끝>>");
            });
            t.setDaemon(true);
            t.start();
        }

        private synchronized void put(String s) {
            seen.append(s);
            notifyAll();
        }

        void type(String s) throws IOException { pty.getOutputStream().write(s.getBytes(StandardCharsets.UTF_8)); }

        synchronized boolean shows(String part, int seconds) throws InterruptedException {
            long end = System.nanoTime() + seconds * 1_000_000_000L;
            for (long left; seen.indexOf(part) < 0; ) {
                if ((left = (end - System.nanoTime()) / 1_000_000) <= 0) return false;
                wait(left);
            }
            seen.delete(0, seen.indexOf(part) + part.length());
            return true;
        }

        void prompt() throws InterruptedException { if (!shows("%ready% ", 20)) check("셸이 다시 받는다", tail(), "%ready%"); }

        private synchronized String tail() { return seen.substring(Math.max(0, seen.length() - 300)).replace("\033", "ESC"); }
    }

    private static String run(Guest g, GuestCommand c) throws Exception {
        Process p = g.start(c.noInput());
        BlockingQueue<String> err = new LinkedBlockingQueue<>();
        Thread t = new Thread(() -> {
            try { err.add(new String(Guest.readAll(p.getErrorStream()), StandardCharsets.UTF_8)); } catch (IOException e) { err.add(e.toString()); }
        });
        t.start();
        String out = new String(Guest.readAll(p.getInputStream()), StandardCharsets.UTF_8);
        return out + "|" + err.take() + "|" + p.waitFor();
    }

    private static String sh(Guest g, String script) throws Exception { return run(g, new GuestCommand("/usr/bin/bash", "-c", script)); }

    /** 파일에 이 글이 적힐 때까지 */
    private static String file(String path, int seconds) throws Exception {
        for (int i = 0; i < seconds * 20; i++) {
            Path p = Path.of(path);
            if (Files.exists(p) && Files.size(p) > 0) return Files.readString(p).trim();
            Thread.sleep(50);
        }
        return "없음";
    }

    private static void terminal(Guest g) throws Exception {
        GuestCommand shell = new GuestCommand("/usr/bin/bash", "-i").named("-bash");
        Screen s = new Screen(g, shell, 120, 40);
        s.type("stty size; echo $0 $TERM $COLORTERM $LANG $(whoami) $PWD 한글\n");
        check("크기", s.shows("40 120\r\n", 10), true);
        check("로그인 셸과 환경", s.shows("-bash xterm-256color truecolor " + io.github.gjaku1031.pocketop.text.GuestLanguage.FIXED + " ubuntu /home/ubuntu 한글\r\n", 10), true);

        // nvim 과 tmux 는 나고 들 때 쌓인 입력을 버린다. 사람처럼 화면을 보고 친다
        s.type("PS1='%ready% '\n");
        s.prompt();
        s.type("nvim -u NONE /tmp/n.txt\n");
        check("nvim 이 뜬다", s.shows("\033[?1049h", 20) && s.shows("n.txt", 20), true);
        s.type("i안녕 nvim\033");
        s.type(":call writefile([&columns.'x'.&lines], '/tmp/size1')\r");
        check("nvim 의 크기", file("/tmp/size1", 10), "120x40");
        s.pty.resize(200, 55, 0, 0);
        Thread.sleep(500);
        s.type(":call writefile([&columns.'x'.&lines], '/tmp/size2')\r");
        check("크기를 바꾼 nvim", file("/tmp/size2", 10), "200x55");
        s.type(":wq\r");
        s.prompt();
        check("nvim 이 적은 글", file("/tmp/n.txt", 10), "안녕 nvim");

        s.type("tmux -f /dev/null new-session -s t\n");
        check("tmux 가 뜬다", s.shows("[t]", 20), true);
        s.type("tmux display -p '#{client_width}x#{client_height}' > /tmp/size3\n");
        check("tmux 의 크기", file("/tmp/size3", 20), "200x55");
        s.pty.resize(100, 30, 0, 0);
        Thread.sleep(500);
        s.type("tmux display -p '#{client_width}x#{client_height}' > /tmp/size4; stty size > /tmp/size5\n");
        check("크기를 바꾼 tmux", file("/tmp/size4", 10), "100x30");
        check("tmux 안의 셸", file("/tmp/size5", 10), "29 100");
        s.type("tmux detach\n");
        check("tmux 에서 나온다", s.shows("[detached", 10), true);
        s.prompt();

        s.type("sleep 1000\n");
        Thread.sleep(500);
        s.type("\003");
        s.prompt();
        s.type("echo int=$?\n");
        check("Ctrl+C", s.shows("int=130", 10), true);
        s.prompt();

        s.type("stty -echo\n");
        s.prompt();
        s.type("cat\n");
        Thread.sleep(500);
        long[] took = new long[300];
        for (int i = 0; i < took.length; i++) {
            long t = System.nanoTime();
            s.type("k" + i + "\n");
            if (!s.shows("k" + i + "\r\n", 5)) { check("되돌아온 글자", i, took.length); return; }
            took[i] = System.nanoTime() - t;
        }
        java.util.Arrays.sort(took);
        System.out.printf("     글자가 돌아오기까지: 가운데 %.2fms, 99%% %.2fms%n", took[took.length / 2] / 1e6, took[took.length * 99 / 100] / 1e6);
        s.type("\004");
        s.prompt();

        long t = System.nanoTime();
        s.type("seq 1 400000; echo 다됨\n");
        check("많은 출력", s.shows("400000\r\n다됨", 60), true);
        System.out.printf("     40만 줄: %.1f초%n", (System.nanoTime() - t) / 1e9);

        // 창을 닫으면
        s.type("sleep 1111 & disown -h; nohup sleep 2222 > /dev/null 2>&1 &\n");
        s.prompt();
        s.type("sleep 3333\n");
        for (int i = 0; i < 100 && !sh(g, "pgrep -xc sleep").startsWith("3"); i++) Thread.sleep(100);
        s.pty.destroy();
        s.pty.waitFor();
        Thread.sleep(1500);
        check("창을 닫으면 앞에서 돌던 것은 끝나고, 떼어 둔 것과 tmux 는 남는다",
                sh(g, "pgrep -ax sleep | cut -d' ' -f3 | sort | tr '\\n' ' '; tmux has-session -t t && echo tmux; pkill -x sleep; tmux kill-server"), "1111 2222 tmux\n||0");

        s = new Screen(g, shell, 80, 24);
        s.type("exit 7\n");
        check("끝 코드", s.pty.waitFor(), 7);
        check("끝난 출력", s.shows("<<끝>>", 5), true);
        s = new Screen(g, shell, 80, 24);
        s.type("kill -9 $$\n");
        check("신호로 끝남", s.pty.waitFor(), -9);
        s = new Screen(g, new GuestCommand("/usr/bin/no-such-program"), 80, 24);
        check("없는 프로그램은 까닭을 말하고 기다린다", s.shows("press any key", 10), true);
        s.pty.destroy();
        check("그 창을 닫으면 끝난다", s.pty.waitFor(), -1);
    }

    private static void commands(Guest g, Path direct) throws Exception {
        String now = "POCKETOP_RELAY=/none POCKETOP_SOCKET=" + direct + "/pocketop.sock ";
        List<String> all = new ArrayList<>(List.of("status", "help", "help settings", "", "nope", "settings", "settings get", "settings get phoneTextSize",
                "settings get phoneTextSize --json", "nope --json", "settings set phoneTextSize 28", "settings set phoneTextSize 999", "settings reset-all",
                "settings reset-all --json", "developer on", "notify 빌드 '끝났음 모두' --group ci", "log read app", "settings get '한글 이름'"));
        StringBuilder many = new StringBuilder("notify");
        for (int i = 0; i < 70; i++) many.append(" w").append(i);
        all.add(many.toString());
        Set<String> codes = new java.util.TreeSet<>();
        int same = 0;
        for (String words : all) {
            String want = sh(g, now + "pocketop " + words), got = sh(g, "pocketop " + words);
            codes.add(want.substring(want.lastIndexOf('|') + 1));
            if (want.equals(got)) same++;
            else check("pocketop " + words, got, want);
        }
        check("명령의 답, 오류, 끝 코드가 지금 판과 같다 (코드 " + codes + ")", same, all.size());
        check("토큰이 틀리면", sh(g, "echo bad > /tmp/bad; POCKETOP_TOKEN=/tmp/bad pocketop status"), sh(g, "echo bad > /tmp/bad; " + now + "POCKETOP_TOKEN=/tmp/bad pocketop status"));
        check("토큰의 권한", sh(g, "stat -c '%a %U' /run/pocketop/pocketop.token"), "600 ubuntu\n||0");
        check("한꺼번에 60개", sh(g, "for i in $(seq 60); do pocketop status > /dev/null & done; r=0; for j in $(jobs -p); do wait $j || r=$?; done; exit $r"), "||0");
    }

    /** 앱의 프로세스가 죽었다 다시 뜨는 동안 부른 명령은 기다렸다가 된다 */
    private static void restart(Machine old, Guest g, Machine next, java.util.function.Supplier<Guest> again) throws Exception {
        old.die();
        Thread.sleep(500);
        List<String> got = new java.util.concurrent.CopyOnWriteArrayList<>();
        Guest watcher = new Ubuntu(next);
        Thread t = new Thread(() -> {
            try { got.add(sh(watcher, "pocketop settings get phoneTextSize")); } catch (Exception e) { got.add(e.toString()); }
        });
        t.start();
        Thread.sleep(3000);
        again.get();
        t.join();
        check("앱이 다시 뜨는 동안 부른 명령", got.get(0).endsWith("||0"), true);
        next.die();
        Thread.sleep(300);
        Machine last = new Machine(next.to);
        long at = System.nanoTime();
        String none = sh(new Ubuntu(last), "POCKETOP_WAIT=2 pocketop status");
        check("앱이 없으면", none, "|pocketop: Couldn’t reach Pocketop (the app closed the connection): check that Pocketop is running on the phone\n|5");
        System.out.printf("     그 답까지 %.1f초%n", (System.nanoTime() - at) / 1e9);
        last.die();
    }

    private static void open(Guest g, BlockingQueue<String> opened, Path direct) throws Exception {
        check("주소 열기", sh(g, "$BROWSER '" + URL + "'"), sh(g, "POCKETOP_OPEN_SOCKET=" + direct + "/open.sock $BROWSER '" + URL + "'"));
        check("받은 주소", List.of(String.valueOf(opened.poll(5, TimeUnit.SECONDS)), String.valueOf(opened.poll(5, TimeUnit.SECONDS))), List.of(URL, URL));
        for (String bad : new String[] {"file:///etc/passwd", "", "https://example.com/" + "a".repeat(9000)})
            check("열 수 없는 주소", sh(g, "$BROWSER '" + bad + "'"), sh(g, "POCKETOP_OPEN_SOCKET=" + direct + "/open.sock $BROWSER '" + bad + "'"));
        check("열지 않았다", opened.size(), 0);
    }

    /** 원격 통로: 우분투의 프로그램이 서버(이 컨테이너의 sshd)에 붙고, 서버에서 부른 명령이 통로를 거꾸로 타고 앱에 닿는다 */
    private static void remote(Guest g, CommandSocket commands) throws Exception {
        String token = "ab".repeat(32);
        commands.remote(first -> first.equals("pocketop-remote 1 " + token) ? TestExchange.of(Entrance.REMOTE, false) : null);
        sh0("mkdir -p /run/sshd && ssh-keygen -q -t ed25519 -N '' -f /tmp/hostkey && /usr/sbin/sshd -f /dev/null -h /tmp/hostkey -p 2222 -o UsePAM=yes -o ListenAddress=127.0.0.1 -o PidFile=/tmp/sshd.pid");
        sh(g, "mkdir -m 700 ~/.ssh && cd ~/.ssh && ssh-keygen -q -t ed25519 -N '' -f id_ed25519 && cp id_ed25519.pub authorized_keys"
                + " && ssh-keyscan -p 2222 127.0.0.1 > known_hosts 2> /dev/null && printf 'Host box\\n Hostname 127.0.0.1\\n Port 2222\\n' > config");
        String program = g.script("pocketop-remote"), to = "ubuntu@127.0.0.1:2222";
        check("통로가 닿을 곳", run(g, new GuestCommand("/usr/bin/python3", program, "--resolve", "box")), "@dest " + to + "\n||0");
        Process p = g.start(new GuestCommand("/usr/bin/python3", program, "box", "0", to).mergeError());
        try (java.io.OutputStream in = p.getOutputStream()) {
            in.write((token + "\n").getBytes(StandardCharsets.US_ASCII));
        }
        java.io.BufferedReader out = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        check("통로가 열린다", out.readLine(), "@ready");
        check("서버에서 부른 명령", sh(g, "~/.pocketop/pocketop status").endsWith("||0"), true);
        check("서버에 막은 명령", sh(g, "~/.pocketop/pocketop settings reset-all").endsWith("||0"), false);
        p.destroy();
        check("닫으면 끝난다", p.waitFor(10, TimeUnit.SECONDS), true);
        check("닫은 뒤", sh(g, "ls ~/.pocketop; pgrep -x ssh"), "pocketop\n||1");
        sh0("kill $(cat /tmp/sshd.pid)");
    }

    private static void rest(Guest g) throws Exception {
        g.write("/home/ubuntu/new/folder/a.txt", "가나다".getBytes(StandardCharsets.UTF_8));
        check("쓴 파일", sh(g, "cat ~/new/folder/a.txt; stat -c ' %U' ~/new/folder/a.txt"), "가나다 ubuntu\n||0");
        check("읽은 파일", new String(g.read("/home/ubuntu/new/folder/a.txt", 100, true), StandardCharsets.UTF_8), "가나다");
        check("없는 파일", g.read("/home/ubuntu/none", 100, true) == null, true);
        check("폴더", g.read("/home/ubuntu", 100, true) == null, true);
        try {
            g.read("/home/ubuntu/new/folder/a.txt", 3, true);
            check("큰 파일", "읽음", "거절");
        } catch (IOException e) {
            check("큰 파일", e.getMessage(), "너무 큼: 9");
        }
        check("데스크탑이 없으면", g.desktopUp(), false);

        Process p = g.start(new GuestCommand("/usr/bin/bash", "-c", "trap '' TERM; (trap '' TERM; setsid sleep 4444) & while :; do sleep 0.2; done").env("MARK", "m1").noInput());
        Process other = g.start(new GuestCommand("/usr/bin/sleep", "5555").env("MARK", "m2").noInput());
        Thread.sleep(700);
        long at = System.nanoTime();
        g.endMarked("MARK", "m1");
        System.out.printf("     TERM 을 듣지 않는 것 끝내기: %.1f초%n", (System.nanoTime() - at) / 1e9);
        check("표시한 것만 끝난다", p.waitFor() + " " + other.isAlive() + " " + sh(g, "pgrep -ax sleep | cut -d' ' -f3 | tr '\\n' ' '"), "137 true 5555 ||0");
        other.destroy();
    }

    public static void main(String[] a) throws Exception {
        TestTexts.use("ko");
        RelayDialer to = TcpLink.dialer("127.0.0.1", Integer.parseInt(a[0]));
        Path direct = Files.createDirectory(Path.of("/tmp/direct"));
        BlockingQueue<String> opened = new LinkedBlockingQueue<>();

        Guest.use(new DirectGuest(direct));
        new CommandSocket(TestExchange.guest(false)).start();
        new GuestOpen(opened::add).start();
        sh0("chown -R ubuntu:ubuntu /tmp/direct");

        Machine machine = new Machine(to);
        Guest g = new Ubuntu(machine);
        Guest.use(g);
        CommandSocket commands = new CommandSocket(TestExchange.guest(false));
        commands.start();
        new GuestOpen(opened::add).start();
        for (int i = 0; i < 100 && !Files.exists(Path.of("/run/pocketop/open.sock")); i++) Thread.sleep(100);

        terminal(g);
        commands(g, direct);
        open(g, opened, direct);
        remote(g, commands);
        rest(g);
        Machine next = new Machine(to);
        restart(machine, g, next, () -> {
            Guest n = new Ubuntu(next);
            Guest.use(n);
            new CommandSocket(TestExchange.guest(false)).start();
            return n;
        });
        System.out.println(failed == 0 ? "모두 통과" : "어긋난 것 " + failed);
        System.exit(failed == 0 ? 0 : 1);
    }

    private static void sh0(String script) throws Exception { new ProcessBuilder("sh", "-c", script).inheritIO().start().waitFor(); }
}
