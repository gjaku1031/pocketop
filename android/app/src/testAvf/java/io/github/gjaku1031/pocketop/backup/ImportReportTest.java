package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        assertTrue(todo.contains("0.7.2") && todo.contains("sudo apt install ffmpeg") && todo.contains("git") && todo.contains("Windows"), todo);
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

    @Test void 갓_깐_우분투에는_담을_것이_없다() {
        // 진짜 가상 머신에서 다 깐 우분투의 pocketop-home candidates (vm/session/import/desktop-test.sh). apt 의 것은 옮기는 쪽이 읽고 고른다
        String made = "gshadow- hostname shells fstab machine-id locale.conf gshadow environment subuid group .pwd.lock group- nsswitch.conf modules shadow shadow- subgid passwd subgid- "
                + "locale.gen hosts ld.so.cache .updated subuid- ca-certificates.conf passwd- python3/debian_config xml/xml-core.xml.old xml/xml-core.xml xml/catalog xml/polkitd.xml "
                + "pam.d/common-auth pam.d/common-session ssl/certs/ca-certificates.crt dpkg/dpkg.cfg.d/pocketop-lang dpkg/dpkg.cfg.d/excludes dpkg/dpkg.cfg.d/pocketop security/opasswd "
                + "sudoers.d/90-pocketop apparmor.d/local/usr.libexec.geoclue cloud/build.info update-motd.d/60-unminimize pipewire/pipewire.conf.d/50-pocketop.conf xdg/kwinrc apt/apt.conf.d/50pocketop";
        for (String p : made.split(" ")) assertFalse(OldUbuntu.backsUp("/etc/" + p), p);
        for (String p : List.of("man", "bin/pocketop", "share/kwin/scripts/pocketop-menu/metadata.json", "share/applications/pocketop-ime.desktop")) assertFalse(OldUbuntu.backsUp("/usr/local/" + p), p);
        assertTrue(OldUbuntu.backsUp("/etc/profile"), "고친 것만 후보에 온다");
    }

    @Test void 새_백업에_담을_것() {
        for (String p : List.of("/etc/apt/sources.list.d/a.list", "/usr/share/keyrings/a.gpg", "/etc/systemd/system/mine.service", "/usr/local/bin/x", "/opt/x/y")) assertTrue(OldUbuntu.backsUp(p), p);
        for (String p : List.of("/etc/passwd", "/etc/sudoers.d/90-pocketop", "/etc/apt/apt.conf.d/50pocketop", "/usr/share/doc/x", "/etc/ssl/certs/x.pem")) assertFalse(OldUbuntu.backsUp(p), p);
    }
}
