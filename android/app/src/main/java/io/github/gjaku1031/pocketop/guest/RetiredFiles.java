package io.github.gjaku1031.pocketop.guest;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 앱이 놓았다가 이제 놓지 않는 게스트 파일을 치운다 (#191). APK 에서 파일을 빼도 깔린 우분투에는 남기 때문이다.
 * 목록은 저장소 guest/assets/retired-files.list (APK 의 assets/{@value #LIST}): 경로마다 우리가 낸 적 있는 내용의 sha256.
 * 내용이 그 가운데 하나와 같을 때만 지운다. 사람이 고친 것, 확장이 기록에 가진 것, 링크를 지나는 경로는 남긴다.
 * 안드로이드 API 를 쓰지 않는다 (RetiredFilesTest).
 */
public final class RetiredFiles {
    static final String LIST = "retired-files.list";
    private static final String HOME = "~/";
    /** 확장 엔진의 기록 (게스트 홈에서, ext_engine.py 의 ENG/records). 열쇠 files 에 확장이 가진 경로가 있다 */
    private static final String RECORDS = ".local/state/pocketop/engine/records";
    /** 우리가 놓던 것은 모두 작다. 이보다 크면 읽어 보지 않고 남긴다 */
    private static final long MAX = 1 << 20;

    private RetiredFiles() { }

    /** @param removed 지운 경로 (폴더는 '/' 로 끝난다) @param kept 있지만 우리가 놓은 그대로가 아니라 둔 경로 */
    public record Outcome(List<String> removed, List<String> kept) { }

    /** 목록 하나: 파일마다 우리 것의 해시, 그리고 비면 지울 폴더 */
    record Retired(Map<String, Set<String>> files, List<String> dirs) { }

    static Retired read(GuestFiles.Source src) throws IOException {
        String text;
        try (InputStream in = src.open(LIST)) {
            text = new String(GuestFiles.readAll(in), StandardCharsets.UTF_8);
        }
        Map<String, Set<String>> files = new LinkedHashMap<>();
        List<String> dirs = new ArrayList<>();
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int sp = line.indexOf(' ');
            if (sp < 0 && line.endsWith("/")) {
                dirs.add(path(line));
                continue;
            }
            String hash = sp == 64 ? line.substring(0, sp) : "";
            if (!hash.matches("[0-9a-f]{64}") || line.endsWith("/")) throw new IOException(LIST + " 의 줄이 틀림: " + line);
            files.computeIfAbsent(path(line.substring(sp + 1).trim()), k -> new HashSet<>()).add(hash);
        }
        return new Retired(files, dirs);
    }

    /** 목록의 경로를 rootfs 에서의 경로로. ".." 와 빈 경로는 받지 않는다 */
    private static String path(String listed) throws IOException {
        String p = listed.startsWith(HOME) ? "home/" + LinuxRuntime.USER + "/" + listed.substring(HOME.length()) : listed;
        String clean = TarExtract.clean(p);
        if (clean.isEmpty()) throw new IOException(LIST + " 의 경로가 비었음: " + listed);
        return clean;
    }

    /** 목록대로 치운다. 목록을 읽지 못하면 아무것도 지우지 않고 던진다 */
    public static Outcome sweep(GuestFiles.Source src, File root) throws IOException {
        Retired list = read(src);
        List<String> removed = new ArrayList<>(), kept = new ArrayList<>();
        Set<String> extensions = null;
        for (Map.Entry<String, Set<String>> e : list.files().entrySet()) {
            String path = e.getKey();
            File f;
            try {
                f = GuestFiles.unlinked(root, path);
            } catch (IOException link) {
                if (Files.exists(new File(root, path).toPath(), LinkOption.NOFOLLOW_LINKS)) kept.add(path);
                continue;
            }
            if (!Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            if (!f.isFile() || f.length() > MAX || !e.getValue().contains(sha256(f))) {
                kept.add(path);
                continue;
            }
            if (extensions == null) extensions = extensionFiles(root);
            if (extensions.contains(UNKNOWN) || extensions.contains("/" + path)) {
                kept.add(path);
                continue;
            }
            if (f.delete()) removed.add(path);
            else kept.add(path);
        }
        List<String> dirs = new ArrayList<>(list.dirs());
        dirs.sort(Comparator.comparingInt((String d) -> d.split("/").length).reversed());
        for (String dir : dirs) {
            File d;
            try {
                d = GuestFiles.unlinked(root, dir);
            } catch (IOException link) {
                continue;
            }
            if (!Files.isDirectory(d.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            try {
                Files.delete(d.toPath());   // rmdir: 비지 않았으면 던진다
                removed.add(dir + "/");
            } catch (IOException notEmpty) { }
        }
        return new Outcome(removed, kept);
    }

    /** 앱이 놓은 그 내용일 때만 지운다. 같은 자리에 사람이나 확장이 둔 것은 남긴다. @return 지웠나 */
    static boolean dropIfSame(File root, String path, byte[] ours) throws IOException {
        File f = GuestFiles.unlinked(root, path);
        if (!f.isFile() || f.length() != ours.length || !java.util.Arrays.equals(Files.readAllBytes(f.toPath()), ours)) return false;
        if (!f.delete()) throw new IOException("지우지 못함: " + path);
        return true;
    }

    /** {@link #extensionFiles} 가 기록을 다 읽지 못했다는 표시: 이때는 아무것도 지우지 않는다 */
    private static final String UNKNOWN = "";

    /**
     * 깔린 확장이 기록에 가진 경로 (게스트 경로, 링크를 푼 것). 읽지 못한 기록이 있으면 {@link #UNKNOWN} 이 든다.
     * 우분투 안의 폴더라 java.nio 로 나열하고 Path 그대로 읽는다: File 의 나열은 UTF-8 이 아닌 이름에서 프로세스가 죽는다 (F-30)
     */
    private static Set<String> extensionFiles(File root) {
        Set<String> out = new HashSet<>();
        Path dir = new File(root, "home/" + LinuxRuntime.USER + "/" + RECORDS).toPath();
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) return out;
        try (DirectoryStream<Path> records = Files.newDirectoryStream(dir, "*.json")) {
            for (Path r : records) {
                try {
                    JSONObject files = new JSONObject(new String(Files.readAllBytes(r), StandardCharsets.UTF_8)).optJSONObject("files");
                    if (files != null) for (java.util.Iterator<String> k = files.keys(); k.hasNext(); ) out.add(k.next());
                } catch (IOException | JSONException e) {
                    out.add(UNKNOWN);
                }
            }
        } catch (IOException | DirectoryIteratorException e) {
            out.add(UNKNOWN);
        }
        return out;
    }

    private static String sha256(File f) throws IOException { return sha256(Files.readAllBytes(f.toPath())); }

    static String sha256(byte[] data) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(data)) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
