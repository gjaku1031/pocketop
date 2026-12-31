package io.github.gjaku1031.pocketop.backup;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 지어낸 지금 판의 백업 (암호와 압축을 벗긴 tar). 이름은 우분투의 절대 경로로 준다 */
final class MadeBackup {
    static final String APP = "io.example.old";
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final TarOut out = new TarOut(bytes);

    MadeBackup() throws IOException { this(3); }

    MadeBackup(int format) throws IOException {
        plain(BackupEntries.MANIFEST, "{\"format\":" + format + ",\"package\":\"" + APP + "\"}");
        plain(BackupEntries.PREFS, "{\"pocketop\":{}}");
    }

    MadeBackup plain(String name, String text) throws IOException { return entry(name, '0', 0600, null, text.getBytes(StandardCharsets.UTF_8)); }
    MadeBackup file(String path, String text) throws IOException { return file(path, 0644, text); }
    MadeBackup file(String path, int mode, String text) throws IOException { return entry("linuxfs" + utf8(path), '0', mode, null, text.getBytes(StandardCharsets.UTF_8)); }
    MadeBackup dir(String path) throws IOException { return dir(path, 0755); }
    MadeBackup dir(String path, int mode) throws IOException { return entry("linuxfs" + utf8(path) + "/", '5', mode, null, new byte[0]); }
    MadeBackup link(String path, String target) throws IOException { return entry("linuxfs" + utf8(path), '2', 0777, utf8(target), new byte[0]); }
    MadeBackup hardLink(String path, String target) throws IOException { return entry("linuxfs" + utf8(path), '1', 0644, "linuxfs" + utf8(target), new byte[0]); }

    /** 이름과 링크는 바이트마다 한 글자 */
    MadeBackup entry(String name, char type, int mode, String link, byte[] data) throws IOException {
        out.head(name, type, data.length, mode, 1_700_000_000, link);
        bytes.write(data);
        out.pad(data.length);
        return this;
    }

    /** 사람이 읽는 글 → 바이트마다 한 글자 */
    static String utf8(String s) { return TarItems.text(s.getBytes(StandardCharsets.UTF_8)); }

    byte[] bytes() throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        bytes.writeTo(all);
        new TarOut(all).end();
        return all.toByteArray();
    }

    InputStream open() throws IOException { return new ByteArrayInputStream(bytes()); }

    ImportPlan read() throws IOException { return ImportReader.read(open(), null, (n, b) -> { }); }
}
