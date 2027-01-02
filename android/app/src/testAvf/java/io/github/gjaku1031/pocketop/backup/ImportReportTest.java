package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

/** 옮긴 뒤의 글: 옮긴 것, 옮기지 않은 것, 할 일 */
class ImportReportTest {
    private static MadeBackup made() throws IOException {
        return new MadeBackup().dir("/home/ubuntu").file("/home/ubuntu/a", "x").file("/home/ubuntu/.wine/x", "x").file("/etc/my.conf", "x")
                .file("/etc/apt/keyrings/a.asc", "-----BEGIN PGP PUBLIC KEY BLOCK-----\n")
                .file("/etc/apt/sources.list.d/a.list", "deb [signed-by=/etc/apt/keyrings/a.asc] https://a.example.com/x s main\ndeb [signed-by=/etc/apt/keyrings/a.asc] https://b.example.com/y s main\n"
                        + "deb [signed-by=/gone] https://c.example.com/z s main\n")
                .file("/var/lib/dpkg/status", "Package: git\nStatus: install ok installed\n\nPackage: ffmpeg\nStatus: install ok installed\n");
    }

    private static Backup.Archive archive(MadeBackup b, boolean sealed) {
        return new Backup.Archive() {
            @Override public boolean sealed() { return sealed; }
            @Override public String id() { return "x"; }
            @Override public void read(Backup.Unzipped to) throws IOException { to.read(b.open()); }
        };
    }

    private static ImportPlan look(MadeBackup b, boolean sealed) throws IOException { return HomeImport.look(archive(b, sealed), null, () -> 0, t -> { }); }

    @Test void 할_일과_옮기지_않은_것을_빠짐없이_말한다() throws Exception {
        ImportReport r = ImportReport.of(look(made(), true), "recovered-home", List.of("pocketop/x"));
        List<ImportReport.Section> all = r.sections();
        assertEquals(List.of("옮긴 것", "옮기지 않은 것", "할 일"), all.stream().map(ImportReport.Section::title).toList());
        String moved = String.join("\n", all.get(0).lines()), not = String.join("\n", all.get(1).lines()), todo = String.join("\n", all.get(2).lines());
        assertTrue(moved.contains("~/recovered-home") && moved.contains("~/from-old-ubuntu에") && moved.contains("/etc/my.conf"), moved);
        assertTrue(not.contains("https://c.example.com/z") && not.contains("pocketop/x"), not);
        assertTrue(todo.contains("새 우분투에서 직접 설치") && !todo.contains("0.7.2") && todo.contains("sudo apt install ffmpeg") && todo.contains("git") && todo.contains("Windows"), todo);
        assertEquals(r.text(true), new ImportReport(new JSONObject(r.json())).text(true), "앱이 다시 뜬 뒤에도 같다");
    }

    @Test void 뺀_저장소는_들어가지_않고_다시_할_수_있다() throws Exception {
        ImportReport r = ImportReport.of(look(made(), true), null, List.of());
        assertEquals(List.of("https://a.example.com/x", "https://b.example.com/y"), r.addresses());
        JSONArray s = r.want(List.of("https://a.example.com/x")).getJSONArray("sources");
        assertEquals(1, s.length());
        assertEquals("https://b.example.com/y", s.getJSONObject(0).getString("address"));
        JSONObject done = new JSONObject("{\"installed\":[\"git\"],\"missing\":[],\"conflict\":[],\"badSources\":[]}");
        assertTrue(r.installed(done, List.of("https://a.example.com/x")).waiting());
        assertFalse(r.installed(done, List.of()).waiting());
    }

    @Test void 비밀번호_없는_백업의_키는_믿지_않는다() throws Exception {
        ImportPlan p = look(made(), false);
        assertEquals(List.of(), p.sources);
        assertEquals(3, p.keyless.size());
    }

    @Test void 홈만_바뀌고_앱의_설정을_못_넣었으면_그렇게_말한다() throws Exception {
        ImportReport r = ImportReport.of(look(made(), true), "recovered-home", List.of(), false);
        String moved = String.join("\n", r.sections().get(0).lines()), not = String.join("\n", r.sections().get(1).lines());
        assertTrue(moved.contains("~/recovered-home") && !moved.contains("Pocketop 설정"), moved);
        assertTrue(not.contains("Pocketop 설정과 앱 파일"), not);
        ShownFailure e = assertThrows(ShownFailure.class, () -> HomeImport.after("recovered-home-2", () -> { throw new ShownFailure("폰이 꽉 참"); }));
        assertTrue(e.text().contains("~/recovered-home-2") && e.text().contains("폰이 꽉 참"), e.text());
        assertTrue(assertThrows(ShownFailure.class, () -> HomeImport.after(null, () -> { throw new IllegalStateException(); })).text().contains("홈은 백업의 것으로"));
    }

    @Test void 갓_깐_우분투에는_담을_것이_없다() {
        // 진짜 가상 머신에서 다 깐 우분투의 pocketop-home candidates (vm/session/import/desktop-test.sh). apt 의 것은 옮기는 쪽이 읽고 고른다
        String made = "gshadow- hostname shells machine-id locale.conf gshadow subuid group .pwd.lock group- nsswitch.conf shadow shadow- subgid passwd subgid- "
                + "locale.gen ld.so.cache .updated subuid- ca-certificates.conf passwd- python3/debian_config xml/xml-core.xml.old xml/xml-core.xml xml/catalog xml/polkitd.xml "
                + "pam.d/common-auth pam.d/common-session ssl/certs/ca-certificates.crt dpkg/dpkg.cfg.d/pocketop-lang dpkg/dpkg.cfg.d/excludes security/opasswd "
                + "cloud/build.info update-motd.d/60-unminimize";
        for (String p : made.split(" ")) assertFalse(OldUbuntu.backsUp("/etc/" + p), p);
        assertFalse(OldUbuntu.backsUp("/usr/local/man"));
        for (String p : List.of("fstab", "environment", "modules", "hosts", "apparmor.d/local/usr.libexec.geoclue")) assertTrue(OldUbuntu.hasLines("/etc/" + p), p);
    }

    @Test void 까는_쪽이_만든_그대로인_파일을_내용으로_안다() {
        assertTrue(OldUbuntu.asMade("/etc/hosts", "127.0.0.1 localhost pocketop\n::1 localhost ip6-localhost ip6-loopback\n"));
        assertTrue(OldUbuntu.asMade("/etc/hosts", "127.0.0.1\tlocalhost\n::1\tlocalhost ip6-localhost ip6-loopback\n" + "192.0.2.1\tpocketop\n"), "지금 판의 guest/GuestHosts 가 채운 꼴. 주소는 보지 않는다");
        assertTrue(OldUbuntu.asMade("/etc/hosts", "127.0.0.1\tlocalhost\nff02::1\tip6-allnodes # 모두\n\n"));
        assertFalse(OldUbuntu.asMade("/etc/hosts", "127.0.0.1 localhost\n" + "192.0.2.7 nas\n"));
        assertFalse(OldUbuntu.asMade("/etc/hosts", "127.0.0.1 localhost ads.example.com\n"));
        String path = "PATH=\"/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/usr/games:/usr/local/games:/snap/bin\"\n";
        assertTrue(OldUbuntu.asMade("/etc/environment", path));
        assertFalse(OldUbuntu.asMade("/etc/environment", path + "EDITOR=nvim\n"));
        assertTrue(OldUbuntu.asMade("/etc/fstab", "# initrd 가 / 와 /home 을 붙인다 (vm/system/init)\n"));
        assertFalse(OldUbuntu.asMade("/etc/fstab", "//192.0.2.7/a /mnt/a cifs noauto 0 0\n"));
        assertTrue(OldUbuntu.asMade("/etc/modules", ""));
        assertFalse(OldUbuntu.asMade("/etc/apparmor.d/local/usr.bin.x", "# 덧붙임\n/opt/x r,\n"));
    }

    @Test void 새_백업에_담을_것() {
        for (String p : List.of("/etc/apt/sources.list.d/a.list", "/etc/apt/preferences.d/a", "/usr/share/keyrings/a.gpg", "/etc/systemd/system/mine.service", "/usr/local/bin/x", "/opt/x/y",
                "/etc/profile", "/etc/ld.so.conf.d/mine.conf", "/etc/vim/vimrc.local", "/etc/pipewire/pipewire.conf.d/99-mine.conf", "/etc/dconf/db/local.d/a", "/etc/apparmor.d/local/x",
                "/usr/local/bin/my-pocketop-helper", "/usr/local/lib/pocketop/mine", "/etc/sudoers.d/90-pocketop")) assertTrue(OldUbuntu.backsUp(p), p + ": 고친 것만 후보에 온다");
        for (String p : List.of("/etc/passwd", "/usr/share/doc/x", "/etc/ssl/certs/x.pem", "/root/.cache/x", "/home/ubuntu/x", "/var/lib/x")) assertFalse(OldUbuntu.backsUp(p), p);
    }

    /** 같은 목록이 두 언어에 있다 */
    @Test void 베껴_놓는_본의_목록이_우분투_쪽과_같다() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("").toAbsolutePath();
        while (!java.nio.file.Files.isDirectory(root.resolve("vm/session"))) root = root.getParent();
        String tool = java.nio.file.Files.readString(root.resolve("vm/session/import/payload/bin/pocketop-home"));
        for (String t : OldUbuntu.TEMPLATES) assertTrue(tool.contains('"' + (t.endsWith("/") ? t.substring(0, t.length() - 1) : t) + '"'), t);
        assertEquals(OldUbuntu.TEMPLATES.size(), tool.split("\"/usr/share/(?!keyrings)", -1).length - 1);
    }
}
