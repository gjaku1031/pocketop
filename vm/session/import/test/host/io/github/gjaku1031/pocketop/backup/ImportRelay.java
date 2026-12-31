package io.github.gjaku1031.pocketop.backup;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayFiles;
import io.github.gjaku1031.pocketop.relay.TcpLink;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 옮기고 뜨고 되돌리는 앱의 코드를 진짜 relay 와 진짜 pocketop-home 에 이어 본다. ../../../../../../../test.sh 가 부른다 */
public final class ImportRelay {
    private static final String OLD = "$(ls -d /home/ubuntu/recovered-home)";
    private static int failed;
    private static Relay relay;
    /** 도막마다 띄운 프로그램의 낱말 */
    private static final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    /** 이 낱말을 이만큼 부르면 끊긴다 */
    private static String cutAt;
    private static int cutAfter;

    private static void check(String what, Object got, Object want) {
        boolean ok = want.equals(got);
        if (!ok) failed++;
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ":\n  얻은 것 " + got + "\n  바란 것 " + want));
    }

    private static String sh(String script) throws Exception {
        Process p = new ProcessBuilder("bash", "-c", script).redirectErrorStream(true).start();
        p.getOutputStream().close();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        p.waitFor();
        return out;
    }

    private static Process start(List<String> argv) throws IOException {
        String word = argv.size() > 1 ? argv.get(1) : "";
        if (word.equals(cutAt) && cutAfter-- == 0) throw new IOException("끊김: " + word);
        calls.add(word);
        return relay.start(new RelayCommand(argv).user("root"));
    }

    private static HomeTool tool() { return new HomeTool(ImportRelay::start, "/run/pocketop/bin/pocketop-home"); }

    private interface Stream { InputStream open() throws IOException; }

    private static Backup.Archive archive(String id, Stream s) {
        return new Backup.Archive() {
            @Override public boolean sealed() { return true; }
            @Override public String id() { return id; }
            @Override public void read(Backup.Unzipped to) throws IOException { to.read(s.open()); }
        };
    }

    /** 항목마다 도막이 끊기게 30초씩 가는 시계 */
    private static long now;

    private static String bringIn(Backup.Archive a, long phoneFree, boolean small) throws IOException {
        ImportPlan plan = HomeImport.look(a, null, () -> 0, t -> { });
        return new HomeImport(tool(), () -> phoneFree, () -> small ? now += HomeSender.PIECE_MS : 0, t -> { }).run(a, plan);
    }

    private interface Try { void run() throws Exception; }

    private static String why(Try t) {
        try {
            t.run();
            return "됨";
        } catch (Exception e) {
            return e.getMessage();
        }
    }

    private static MadeBackup old() throws Exception {
        String theirs = sh("cat /var/repo/theirs.asc") + "\n";
        return new MadeBackup().dir("/home").dir("/home/ubuntu", 0700).file("/home/ubuntu/문서/긴 이름 " + "가나다".repeat(20) + "/글.txt", "옛 글")
                .dir("/home/ubuntu/ro", 0555).file("/home/ubuntu/ro/a", 0444, "a").file("/home/ubuntu/one", "하나").hardLink("/home/ubuntu/two", "/home/ubuntu/one")
                .file("/home/ubuntu/suid", 06755, "x").link("/home/ubuntu/etc", "/etc").dir("/home/ubuntu/.ssh", 0700).file("/home/ubuntu/.ssh/id_ed25519", 0600, "열쇠")
                .entry("linuxfs/home/ubuntu/\u00ff", '0', 0644, null, new byte[] {1})
                .file("/etc/my.conf", "내 것")
                .file("/etc/apt/keyrings/theirs.asc", theirs)
                .file("/etc/apt/sources.list.d/theirs.list", "deb [signed-by=/etc/apt/keyrings/theirs.asc] http://127.0.0.1:8000/theirs ./\n")
                .file("/etc/apt/sources.list.d/forged.list", "deb [signed-by=/etc/apt/keyrings/theirs.asc] http://127.0.0.1:8000/forged ./\n")
                .file("/var/lib/dpkg/status", "Package: git\nStatus: install ok installed\n\nPackage: rsync\nStatus: install ok installed\n")
                .plain(BackupEntries.GUEST_PACKAGES, "clash 1\neditor 1\nforgedapp 1\nnowhere 1\nvendorapp 1\n");
    }

    private static void oldBackup() throws Exception {
        MadeBackup made = old();
        Backup.Archive a = archive("a1", made::open);
        sh("cd /home/ubuntu && setpriv --reuid=1000 --regid=1000 --clear-groups bash -c 'echo 새 글 > mine.txt; setsid sleep 1000 > /dev/null 2>&1 &'");
        String before = tree("");
        check("우분투의 자리가 모자라면 시작하지 않는다", why(() -> tool().start("big", 99_999_999_999_999L)).startsWith("import_home_full"), true);
        check("폰의 자리가 모자라면 시작하지 않는다", why(() -> bringIn(a, 1 << 20, true)).startsWith("backup_no_room"), true);

        cutAt = "take"; cutAfter = 4;
        check("도막 사이에서 끊김", why(() -> bringIn(a, 1L << 40, true)), "끊김: take");
        cutAt = "mark"; cutAfter = 2;
        check("디스크에 닿았는지 모른 채 끊김", why(() -> bringIn(a, 1L << 40, true)), "끊김: mark");
        cutAt = null;
        byte[] all = made.bytes();
        check("보내던 가운데 끊김", why(() -> bringIn(archive("a1", new Stream() {
            private int opened;
            @Override public InputStream open() { return new ByteArrayInputStream(opened++ == 0 ? all : Arrays.copyOf(all, all.length / 2 / 512 * 512 + 100)); }
        }), 1L << 40, true)).startsWith("backup_cut"), true);
        check("끊긴 동안 쓰던 홈은 그대로다", tree(""), before);
        check("끊긴 동안 아무 프로그램도 닫지 않는다", sh("pgrep -u 1000 -x sleep | wc -l"), "1");

        calls.clear();
        check("이어서 끝난다", bringIn(a, 1L << 40, true), "recovered-home");
        long takes = calls.stream().filter("take"::equals).count(), items = ImportReader.read(made.open(), null, (n, b) -> { }).items;
        check("앞의 것은 다시 보내지 않는다 (" + takes + "/" + (items + 1) + ")", takes < items, true);
        check("홈을 쓰던 프로그램은 닫혔다", sh("pgrep -u 1000 -x sleep | wc -l"), "0");
        check("쓰던 홈이 남았다", sh("cat " + OLD + "/mine.txt; stat -c %U " + OLD), "새 글\nubuntu");
        check("글과 링크와 권한", sh("cd /home/ubuntu; cat 문서/*/글.txt ro/a; stat -c '%a %U' . ro suid .ssh .ssh/id_ed25519; readlink etc; [ one -ef two ] && echo 하드; ls | grep -c $'\\xff'"),
                "옛 글a700 ubuntu\n555 ubuntu\n755 ubuntu\n700 ubuntu\n600 ubuntu\n/etc\n하드\n1");
        check("홈 밖의 것은 모아 두고 제자리에는 없다", sh("cat /home/ubuntu/from-old-ubuntu/etc/my.conf; ls /etc/my.conf 2>&1 | grep -c 'No such'"), "내 것1");
        check("만들던 자리는 치웠다", sh("ls -A /home"), "ubuntu");
        // 앱은 Guest.write 로 쓴다 (guest/RelayGuest)
        try (RelayFiles.Upload out = relay.files().write("/home/ubuntu/from-old-ubuntu/README.txt", null, null, true)) {
            out.write("글".getBytes(StandardCharsets.UTF_8));
            out.commit();
        }
        check("결과를 ubuntu 로 적는다", sh("cat /home/ubuntu/from-old-ubuntu/README.txt; stat -c %U /home/ubuntu/from-old-ubuntu/README.txt"), "글ubuntu");
        sh("rm /home/ubuntu/etc");   // 뒤에서 홈을 견줄 때 헷갈리지 않게
    }

    /** 링크를 지나 밖에 쓰는 백업: 앱이 거르지 못했다고 치고 우분투 쪽만 본다 */
    private static void wayOut() throws Exception {
        sh("mkdir -m 777 /home/.open /tmp/open; mkdir -m 777 -p /run/open");
        HomeTool t = tool();
        t.start("evil", 1000);
        for (String d : List.of("/home/.open", "/tmp/open", "/run/open")) {
            String n = d.replace('/', '_');
            piece(t, o -> o.head("./" + n, '2', 0, 0777, 0, d));
            why(() -> piece(t, o -> { o.head("./" + n + "/x", '0', 0, 0644, 0, null); }));
            t.stop();
            why(() -> piece(t, o -> o.head(d + "/y", '0', 0, 0644, 0, null)));
            t.stop();
            why(() -> piece(t, o -> { o.head("./h" + n, '1', 0, 0644, 0, "/etc/passwd"); }));
            t.stop();
        }
        check("링크를 지나 밖에 쓰지 못한다", sh("find /home/.open /tmp/open /run/open -type f"), "");
        // 이 tar 는 링크 너머를 스스로도 막는다. 가두는 것만 따로 본다: tar 대신 아무 프로그램
        check("가둔 안에서는 새 홈에만 쓴다", sh("cat > /tmp/try.py << 'E'\nimport importlib.machinery, importlib.util, os\n"
                + "l = importlib.machinery.SourceFileLoader('h', '/run/pocketop/bin/pocketop-home'); h = importlib.util.module_from_spec(importlib.util.spec_from_loader('h', l)); l.exec_module(h)\n"
                + "h.confine()\nfor d in ('/home/.open', '/tmp/open', '/run/open', '/dev/shm', '.'):\n    try: open(d + '/z', 'w'); print(d, os.getuid())\n    except OSError as e: print(d, e.errno)\nE\n"
                + "python3 -B /tmp/try.py"), "/home/.open 30\n/tmp/open 30\n/run/open 30\n/dev/shm 30\n. 1000");
        tool().ask("forget");
        check("그만두면 치운다", sh("rmdir /home/.open /tmp/open /run/open; ls -A /home"), "ubuntu");
    }

    private interface Put { void to(TarOut o) throws IOException; }

    private static void piece(HomeTool t, Put p) throws IOException {
        TarOut o = new TarOut(t.open());
        p.to(o);
        o.end();
        t.saved(1);
    }

    private static void packages() throws Exception {
        ImportPlan plan = ImportReader.read(old().open(), null, (n, b) -> { });
        plan.packages.add("keepme");
        new HomeImport(tool(), () -> 0, () -> 0, t -> { }).trim(plan);
        check("이미 깔린 것은 깔 것에 없다", plan.packages.contains("editor") + " " + plan.packages.contains("keepme") + " " + plan.basics, "true false [git, rsync]");
        ImportReport r = ImportReport.of(plan, "recovered-home", List.of());
        check("더할 저장소", r.addresses(), List.of("http://127.0.0.1:8000/forged", "http://127.0.0.1:8000/theirs"));
        ImportReport none = r.installed(tool().install(r.want(r.addresses()), null), r.addresses());
        check("저장소를 모두 빼도 우분투의 것은 깔린다", sh("dpkg-query -W -f '${Package} ' git rsync editor; ls /etc/apt/sources.list.d; ls /etc/apt/keyrings"), "editor git rsync base.sources\nbase.asc");
        check("뺀 것이 있으면 다시 할 수 있다", none.waiting(), true);
        JSONObject done = tool().install(r.want(List.of()), null);
        check("서명이 맞는 저장소의 것만 깔린다", done.getJSONArray("installed") + " " + done.getJSONArray("missing") + " " + done.getJSONArray("conflict") + " " + done.getJSONArray("badSources"),
                "[\"vendorapp\"] [\"forgedapp\",\"nowhere\"] [\"clash\"] [\"http://127.0.0.1:8000/forged\"]");
        check("우분투의 것을 지우며 깔지 않는다", sh("dpkg-query -W -f '${db:Status-Status}' keepme"), "installed");
        check("저장소는 제 키로만 믿는다", sh("cat /etc/apt/sources.list.d/theirs.sources; ls /etc/apt/sources.list.d /etc/apt/keyrings | tr '\\n' ' '"),
                "Types: deb\nURIs: http://127.0.0.1:8000/theirs\nSuites: ./\nSigned-By: /etc/apt/keyrings/theirs.asc\n"
                        + "/etc/apt/keyrings: base.asc theirs.asc  /etc/apt/sources.list.d: base.sources theirs.sources");
        calls.clear();
    }

    /** 홈의 모든 이름, 권한, 때, 크기, 링크, 내용 */
    private static String tree(String skip) throws Exception {
        return sh("cd /home/ubuntu; find . " + skip + " -printf '%P %y %m %u %T@ %l %n\\n' | sed 's/\\.[0-9]* / /' | sort | cat -v; find . " + skip + " -type f -print0 | sort -z | xargs -0 sha256sum | cat -v");
    }

    private static byte[] export() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Backup.Writer w = new Backup.Writer(out, null);
        w.bytes(BackupEntries.MANIFEST, "{\"format\":4,\"package\":\"io.example.app\"}".getBytes(StandardCharsets.UTF_8), 0);
        new HomeExport(tool()).write(w, 0);
        w.close();
        return out.toByteArray();
    }

    private static void newBackup() throws Exception {
        sh("echo 바꿈 > /etc/editor/conf; echo 'echo 안녕' > /usr/local/bin/tool; chmod 755 /usr/local/bin/tool; mkdir -p /etc/systemd/system/multi-user.target.wants"
                + "; echo '[Service]' > /etc/systemd/system/mine.service; ln -s /etc/systemd/system/mine.service /etc/systemd/system/multi-user.target.wants/");
        // 이름에 우리 이름이 든 사람의 파일, 우리가 놓은 그대로인 것과 사람이 고친 것, 까는 쪽이 만들지만 사람이 줄을 더하는 것
        sh("echo x > /usr/local/bin/my-pocketop-helper; for f in ours changed; do install -D /dev/null /var/lib/pocketop/placed/etc/x/$f; install -D /dev/null /etc/x/$f; done; echo 고침 > /etc/x/changed"
                + "; echo '192.0.2.7 nas' >> /etc/hosts; printf '# 주석뿐\n' > /etc/fstab; mkdir -p /etc/ld.so.conf.d /etc/site; echo /opt/x > /etc/ld.so.conf.d/mine.conf"
                + "; echo 'Package: *' > /etc/apt/preferences.d/mine; echo s > /etc/site/a; ln -s a /etc/site/b; ln -s /bin/sh /etc/site/theirs");
        sh("cd /home/ubuntu && setpriv --reuid=1000 --regid=1000 --clear-groups bash -c 'mkdir -p .cache/x; echo c > .cache/x/c; ln one three; ln -s 문서 docs; "
                + "(while :; do date >> log; done) > /dev/null 2>&1 & sleep 0.5'");
        check("root 가 홈에 쓰고 있으면 뜨지 않는다", sh("sleep 1000 > /home/.held 2> /dev/null & echo -n") + why(ImportRelay::export).startsWith("import_busy"), "true");
        check("그때도 홈은 다시 쓸 수 있다", sh("pkill -x sleep; rm /home/.held; touch /home/ubuntu/w && rm /home/ubuntu/w && echo 씀"), "씀");
        check("받는 쪽이 끊기면 홈이 돌아온다", why(() -> tool().write(new byte[0], tar -> { throw new IOException("폰이 꽉 참"); })), "폰이 꽉 참");
        check("끊긴 뒤 홈에 쓸 수 있다", sh("for i in $(seq 50); do touch /home/ubuntu/w 2> /dev/null && break; sleep 0.1; done; rm /home/ubuntu/w && echo 씀"), "씀");
        sh("cd /home/ubuntu && setpriv --reuid=1000 --regid=1000 --clear-groups bash -c '(while :; do date >> log; done) > /dev/null 2>&1 & sleep 0.3'");
        byte[] made = export();
        String before = tree("-path ./.cache -prune -o");
        check("뜬 뒤 홈에 쓸 수 있고 쓰던 프로그램은 닫혔다", sh("pgrep -u 1000 . | wc -l; touch /home/ubuntu/w && rm /home/ubuntu/w && echo 씀"), "0\n씀");
        ImportPlan p = ImportReader.read(new ByteArrayInputStream(made), null, (n, b) -> { });
        check("직접 깐 것만 적힌다", p.packages, List.of("editor", "git", "rsync", "vendorapp"));
        check("저장소가 담긴다", p.sources.stream().map(AptSource::address).toList(), List.of("http://127.0.0.1:8000/ubuntu", "http://127.0.0.1:8000/theirs"));
        check("홈 밖에서 두거나 고친 것", new java.util.TreeSet<>(p.keep), new java.util.TreeSet<>(List.of("/etc/editor/conf", "/usr/local/bin/tool", "/etc/systemd/system/mine.service",
                "/etc/systemd/system/multi-user.target.wants/mine.service", "/usr/local/bin/my-pocketop-helper", "/etc/x/changed", "/etc/hosts", "/etc/ld.so.conf.d/mine.conf",
                "/etc/apt/preferences.d/mine", "/etc/site/a", "/etc/site/b")));
        sh("rm -rf /home/ubuntu/문서; echo 뒤에 쓴 것 > /home/ubuntu/later; chown 1000:1000 /home/ubuntu/later");
        check("되돌린다", bringIn(archive("n1", () -> new ByteArrayInputStream(made)), 1L << 40, false), "recovered-home-2");
        check("되돌린 홈이 뜰 때와 같다", noTop(tree("-path ./.cache -prune -o -path ./recovered-home-2 -prune -o -path ./from-old-ubuntu-2 -prune -o")), noTop(before));
        check("쓰던 홈은 옆에 있다", sh("cat /home/ubuntu/recovered-home-2/later; cat /home/ubuntu/from-old-ubuntu-2/usr/local/bin/tool"), "뒤에 쓴 것\necho 안녕");
    }

    /** 맨 위 폴더의 때와 수는 옆에 둔 폴더 때문에 다르다 */
    private static String noTop(String tree) { return tree.replaceAll("(?m)^ ?d .*\n", ""); }

    private static final String TOOL = "/run/pocketop/bin/pocketop-home";
    /** 이름을 바꾼 바로 뒤에 전원이 끊긴 꼴. 우분투의 디스크에는 아무것도 적지 않으므로 다시 깐 뒤에도 같다 */
    private static final String CUT = "cd /home && mv ubuntu t && mv .pocketop-import/new ubuntu && mv t .pocketop-import/new; ";

    private static void precious(String id) throws Exception {
        tool().start(id, 1000);
        sh("rm -rf /home/ubuntu/recovered-home*; echo 쓰던 것 > /home/ubuntu/precious; " + CUT);
    }

    /** 바꾼 바로 뒤에 끊겼다. 다음에 무엇을 부르든 쓰던 홈이 남는다 */
    private static void cutAfterSwap() throws Exception {
        String kept = "cat /home/ubuntu/recovered-home/precious; ls -A /home";
        precious("z");
        tool().start("z2", 1000);
        check("바꾼 뒤 끊기고 다른 백업을 가져와도 쓰던 홈을 잃지 않는다", sh(kept), "쓰던 것\n.pocketop-import\nubuntu");
        tool().ask("forget");
        precious("z");
        tool().start("z", 1000);
        check("바꾼 뒤 끊기고 같은 백업을 가져와도", sh(kept), "쓰던 것\n.pocketop-import\nubuntu");
        tool().ask("forget");
        precious("z");
        tool().ask("forget");
        check("바꾼 뒤 끊기고 그만둬도", sh(kept), "쓰던 것\nubuntu");
        precious("z");
        tool().ask("settle");
        check("바꾼 뒤 끊기면 켤 때 마저 한다", sh(kept), "쓰던 것\nubuntu");
        precious("z");
        sh("rm /home/.pocketop-import/state.json");
        tool().start("z2", 1000);
        check("적어 둔 것이 없어도 쓰던 홈을 지우지 않는다", sh(kept), "쓰던 것\n.pocketop-import\nubuntu");
        // 진짜로 끊는다: 맞바꾸기가 끝나는 순간 죽는 swap
        sh("rm -rf /home/ubuntu/recovered-home; echo 쓰던 것 > /home/ubuntu/precious; sed 's/^        kept = put_away()/        os.kill(os.getpid(), 9)/' " + TOOL + " > /tmp/dies; python3 /tmp/dies swap z2; rm -rf /var/lib/pocketop/import");
        check("(맞바꾼 바로 뒤에 죽었다)", sh("ls /home/ubuntu | wc -l; cat /home/.pocketop-import/new/precious"), "0\n쓰던 것");
        tool().start("z3", 1000);
        check("맞바꾼 뒤 SIGKILL, 그 뒤 다른 백업", sh(kept), "쓰던 것\n.pocketop-import\nubuntu");
        sh("echo 반 > /home/.pocketop-import/new/half");
        tool().ask("settle");
        check("만들던 것은 켤 때 그대로 둔다", sh("cat /home/.pocketop-import/new/half"), "반");
        sh("touch -d '8 days ago' /home/.pocketop-import/state.json");
        tool().ask("settle");
        check("오래 잇지 않은 것은 켤 때 치운다", sh(kept), "쓰던 것\nubuntu");
    }

    /** 앱이 죽어도 하던 것은 끝까지 간다. 다시 뜬 앱이 그 위에 겹쳐 부른다 */
    private static void overlap() throws Exception {
        // 신호를 받지 않는 프로그램이 swap 을 기다리게 한다
        String stubborn = "cd /; setpriv --reuid=1000 --regid=1000 --clear-groups bash -c 'trap \"\" HUP TERM; while :; do sleep 0.2; done' > /dev/null 2>&1 & sleep 0.3; ";
        tool().start("a", 1000);
        sh("rm -rf /home/ubuntu/recovered-home*; echo 옮긴 것 > /home/.pocketop-import/new/moved; echo 쓰던 것 > /home/ubuntu/precious; chown 1000:1000 /home/.pocketop-import/new/moved /home/ubuntu/precious");
        sh(stubborn + "(" + TOOL + " swap a > /tmp/first 2>&1; echo $? >> /tmp/first) > /dev/null 2>&1 & sleep 1");
        check("바꾸는 동안 다른 백업을 시작하지 못한다", why(() -> tool().start("b", 1000)), "import_running");
        check("앞의 것은 제대로 끝난다", sh("while ! grep -qx '[0-9]*' /tmp/first; do sleep 0.2; done; cat /tmp/first"), "{\"kept\": \"recovered-home\"}\n0");
        check("홈은 옮긴 것이고 쓰던 것도 있다", sh("cat /home/ubuntu/moved /home/ubuntu/recovered-home/precious; ls -A /home"), "옮긴 것\n쓰던 것\nubuntu");

        // 늦게 돈 앞의 앱의 것
        tool().start("b", 1000);
        for (String[] late : new String[][] {{"swap", "a"}, {"mark", "a", "7"}, {"take", "a"}}) check("다른 백업의 " + late[0] + " 은 듣지 않는다", why(() -> tool().ask(late)), "import_ubuntu_failed");
        check("홈은 그대로다", sh("cat /home/ubuntu/moved") + tool().start("b", 1000).optLong("done"), "옮긴 것0");

        sh("cp -a /home/.pocketop-import/new /tmp/spare; for i in 1 2 3 4; do (" + TOOL + " swap b > /tmp/s$i 2>&1) & done; wait");
        check("넷이 함께 바꿔도 한 번만 바뀐다", sh("grep -l recovered-home /tmp/s? | wc -l; ls -A /home/ubuntu; cat /home/ubuntu/recovered-home/moved; ls -A /home"), "1\nrecovered-home\n옮긴 것\nubuntu");

        // 맞바꾸기 바로 앞에서 다시 본다: 잠금을 모르는 무엇이 new 를 바꿨다고 치고
        tool().start("c", 1000);
        sh(stubborn + TOOL + " swap c > /tmp/first 2>&1 & p=$!; sleep 1; cd /home/.pocketop-import && mv new other && mkdir new; wait $p");
        check("닫는 사이에 새 홈이 달라졌으면 바꾸지 않는다", sh("grep -c nothing /tmp/first; ls /home/ubuntu; cd /home/.pocketop-import && rmdir new && mv other new"), "1\nrecovered-home");
        tool().ask("forget");
    }

    /** 뜨는 가운데와 옮기는 가운데의 자잘한 것 */
    private static void edges() throws Exception {
        // 읽기 전용으로 돌리는 mount 가 도는 사이에 끊긴다. mount 를 늦춰 틈을 넓힌다
        sh("mv /usr/bin/mount /usr/bin/mount.real; printf '#!/bin/sh\\n/usr/bin/mount.real \"$@\"; r=$?; case $* in *,ro*) sleep 1.5;; esac; exit $r\\n' > /usr/bin/mount; chmod 755 /usr/bin/mount");
        for (String sig : List.of("HUP", "TERM"))
            check("읽기 전용으로 돌리는 순간 끊겨도 홈에 쓸 수 있다 (" + sig + ")", sh(TOOL + " write < /dev/null > /dev/null 2>&1 & p=$!; for i in $(seq 100); do findmnt -no OPTIONS /home | grep -q '^ro' && break; sleep 0.05; done; "
                    + "findmnt -no OPTIONS /home | cut -c1-2; kill -" + sig + " $p; sleep 0.2; kill -" + sig + " $p 2> /dev/null; wait $p; findmnt -no OPTIONS /home | cut -c1-2"), "ro\nrw");
        sh("mv /usr/bin/mount.real /usr/bin/mount");

        // 끝 도막이 권한을 맞춘 뒤 바꾸지 못했다
        MadeBackup shut = new MadeBackup().dir("/home/ubuntu", 0700).dir("/home/ubuntu/shut", 0000).dir("/home/ubuntu/shut/in", 0500).file("/home/ubuntu/shut/in/f", "안");
        Backup.Archive a = archive("shut", shut::open);
        cutAt = "swap"; cutAfter = 0;
        check("끝 도막 뒤에 끊김", why(() -> bringIn(a, 1L << 40, false)), "import_swap_cut");
        cutAt = null;
        check("닫힌 폴더가 있어도 이어서 끝난다", why(() -> bringIn(a, 1L << 40, false)), "됨");
        check("폴더의 권한은 백업의 것이다", sh("cd /home/ubuntu; stat -c %a shut shut/in; cat shut/in/f"), "0\n500\n안");
    }

    private static void big() throws Exception {
        long size = (8L << 30) + 12_345;
        Stream s = () -> {
            ByteArrayOutputStream head = new ByteArrayOutputStream(), tail = new ByteArrayOutputStream();
            head.writeBytes(new MadeBackup().dir("/home/ubuntu").bytes());
            byte[] h = Arrays.copyOf(head.toByteArray(), head.size() - 1024);
            head.reset();
            head.writeBytes(h);
            new TarOut(head).head("linuxfs/home/ubuntu/big", '0', size, 0644, 0, null);
            new TarOut(tail).pad(size);
            tail.writeBytes("".getBytes());
            new TarOut(tail).end();
            return new SequenceInputStream(Collections.enumeration(List.of(new ByteArrayInputStream(head.toByteArray()), new Zeros(size), new ByteArrayInputStream(tail.toByteArray()))));
        };
        bringIn(archive("big", s), 1L << 40, false);
        check("8GB 를 넘는 파일", sh("stat -c %s /home/ubuntu/big; rm /home/ubuntu/big"), Long.toString(size));
    }

    private static final class Zeros extends InputStream {
        private long left;
        Zeros(long n) { left = n; }
        @Override public int read() { return left-- > 0 ? 0 : -1; }
        @Override public int read(byte[] b, int off, int len) {
            if (left <= 0) return -1;
            int n = (int) Math.min(len, left);
            left -= n;
            Arrays.fill(b, off, off + n, (byte) 0);
            return n;
        }
    }

    public static void main(String[] args) throws Exception {
        Map<Integer, String> names = new HashMap<>();
        for (java.lang.reflect.Field f : R.string.class.getFields()) names.put(f.getInt(null), f.getName());
        Texts.use((id, a) -> names.get(id) + (a.length == 0 ? "" : " " + Arrays.toString(a)));
        relay = new Relay(TcpLink.dialer("127.0.0.1", Integer.parseInt(args[0])));
        oldBackup();
        wayOut();
        packages();
        newBackup();
        cutAfterSwap();
        overlap();
        edges();
        if (System.getenv("BIG") != null && !System.getenv("BIG").isEmpty()) big();
        System.out.println(failed == 0 ? "모두 맞음" : failed + "개 틀림");
        System.exit(failed == 0 ? 0 : 1);
    }
}
