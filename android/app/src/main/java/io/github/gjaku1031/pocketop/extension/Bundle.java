package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.map;
import static io.github.gjaku1031.pocketop.extension.Manifest.maps;
import static io.github.gjaku1031.pocketop.extension.Manifest.strings;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 풀어 놓은 묶음 폴더 하나 (규격 2장): 무엇이 들었는지, manifest 가 가리키는 파일이 있는지, 묶음 해시.
 * 검사 도구(tools/ci/ext-manifest-check.py)의 check_bundle 과 같은 답을 낸다. jpg·webp 의 크기는 앱만 본다.
 */
@NotShown("틀린 곳: 로그와 만든 확장을 고치는 Claude 가 읽는다 (ADR-0064)")
final class Bundle {
    static final String MANIFEST = "extension.json";
    static final long MAX_BYTES = 8 * 1024 * 1024;
    static final int MAX_FILES = 2000;
    /** 그림의 가로세로 상한 (px, 규격 3.0). 작게 압축된 큰 그림 하나로 홈이 죽으면 지울 화면에도 못 간다 */
    static final int MAX_ICON = 512, MAX_IMAGE = 8192;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]+");

    /** 그림의 머리만 읽어 크기를 아는 길 (진짜는 안드로이드의 BitmapFactory) */
    interface Images {
        /** {가로, 세로}. 그림이 아니면 null */
        int[] size(File f);
    }

    final File dir;
    /** 묶음 기준 경로 → 실행 파일인가. 이름이 모두 ASCII 라 이 차례가 UTF-8 바이트 차례다 */
    private final TreeMap<String, Boolean> files;
    /** 한 번만 읽는다: 사람에게 보이는 manifest 와 해시에 든 manifest 가 같은 바이트여야, 해시로 허용한 것이 곧 보인 것이다 */
    private final byte[] manifest;

    private Bundle(File dir, TreeMap<String, Boolean> files) throws IOException {
        this.dir = dir;
        this.files = files;
        this.manifest = Files.readAllBytes(new File(dir, MANIFEST).toPath());
    }

    /** 폴더를 훑는다. 링크·장치, 못 쓰는 이름, 상한을 넘은 것이 있으면 거절한다 */
    static Bundle open(File dir) throws IOException { return open(dir, false); }

    /** 폰에 남겨 둔 묶음. 우분투 없이 깐 것이면 받은 자산이 곁({@code assets/})에 있다: 묶음의 것이 아니라 해시에 들지 않는다 ({@link PhoneRecords#keep}) */
    static Bundle kept(File dir) throws IOException { return open(dir, true); }

    private static Bundle open(File dir, boolean assets) throws IOException {
        Path root = dir.toPath();
        TreeMap<String, Boolean> files = new TreeMap<>();
        long[] total = {0};
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                if (assets && root.relativize(d).toString().equals(ManifestRules.ASSETS)) return FileVisitResult.SKIP_SUBTREE;
                if (!d.equals(root)) checkName(root.relativize(d).toString());
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                String rel = checkName(root.relativize(f).toString());
                if (!a.isRegularFile()) throw notFile(rel);
                total[0] += a.size();
                files.put(rel, Files.getPosixFilePermissions(f).contains(PosixFilePermission.OWNER_EXECUTE));
                if (files.size() > MAX_FILES) throw tooMany();
                if (total[0] > MAX_BYTES) throw tooBig();
                return FileVisitResult.CONTINUE;
            }
        });
        if (!files.containsKey(MANIFEST)) throw bad(MANIFEST + " 이 없음");
        return new Bundle(dir, files);
    }

    /** 묶음 기준 경로로 쓸 수 있나. 압축 파일에 적힌 글도 이것을 지난 뒤에만 경로가 된다: "..", 빈 이름, "/" 로 시작하는 것이 여기서 걸린다. 준 것을 그대로 돌려준다 */
    static String checkName(String rel) throws BadManifestException {
        String[] parts = rel.split("/", -1);
        for (String p : parts) checkFileName(p);
        if (parts[0].equals(ManifestRules.ASSETS)) throw bad("assets 는 받은 자산이 놓이는 자리라 묶음에 둘 수 없음");
        return rel;
    }

    /** 경로의 한 칸으로 쓸 수 있는 이름인가 */
    static void checkFileName(String p) throws BadManifestException {
        if (!NAME.matcher(p).matches() || p.equals(".") || p.equals("..")) throw bad(p + ": 이름에 쓸 수 있는 글자는 영문·숫자·_ . -");
    }

    static BadManifestException notFile(String rel) { return bad(rel + ": 보통 파일이 아님 (링크·장치는 넣을 수 없다)"); }
    static BadManifestException tooMany() { return new BadManifestException.TooBig("파일은 " + MAX_FILES + " 개까지"); }
    static BadManifestException tooBig() { return new BadManifestException.TooBig("묶음은 " + MAX_BYTES + " 바이트까지 (큰 파일은 assets 로)"); }
    private static BadManifestException bad(String text) { return new BadManifestException("bundle", text); }

    byte[] manifest() { return manifest; }

    /** 묶음 해시: 파일마다 {@code <sha256> <x|-> <경로>\n} 을 경로의 바이트 차례로 이은 글의 sha256 */
    String digest() throws IOException {
        StringBuilder all = new StringBuilder();
        contents().forEach((path, content) -> all.append(content).append(' ').append(path).append('\n'));
        return sha256(all.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** 경로 → {@code <sha256> <x|->}. 두 묶음에서 무엇이 바뀌었는지도 이것으로 안다 ({@link Consent#changed}) */
    TreeMap<String, String> contents() throws IOException {
        TreeMap<String, String> out = new TreeMap<>();
        for (Map.Entry<String, Boolean> f : files.entrySet()) {
            byte[] content = f.getKey().equals(MANIFEST) ? manifest : Files.readAllBytes(new File(dir, f.getKey()).toPath());
            out.put(f.getKey(), sha256(content) + (f.getValue() ? " x" : " -"));
        }
        return out;
    }

    static String sha256(byte[] b) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static String hex(byte[] b) {
        StringBuilder hex = new StringBuilder();
        for (byte x : b) hex.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16));
        return hex.toString();
    }

    // ================= manifest 가 가리키는 파일 =================
    /** 비어 있으면 맞다 */
    List<Problem> check(Manifest m, Images images) throws IOException { return check(m, null, images); }

    /** @param received 자산을 받아 둔 폴더. 아직 받지 않았으면 null: 그림으로 쓰는 자산이 정말 그릴 수 있는 그림인지는 받은 뒤에 한 번 더 본다 */
    List<Problem> check(Manifest m, File received, Images images) throws IOException {
        List<Problem> out = new ArrayList<>();
        Map<String, File> assets = new HashMap<>();
        for (Map<String, Object> a : m.items("assets")) assets.put((String) a.get("name"), received == null ? null : new File(received, (String) a.get("name")));
        for (String k : List.of("install", "uninstall", "reload")) script(out, "/" + k, m.json().get(k));
        List<String> commands = strings(m.json(), "commands");
        for (int i = 0; i < commands.size(); i++) script(out, "/commands/" + i, "bin/" + commands.get(i));
        icon(out, "/icon", m.json().get("icon"), images);
        List<Map<String, Object>> tiles = m.items("tiles"), themes = m.items("themes"), settings = m.items("settings");
        for (int i = 0; i < tiles.size(); i++) icon(out, "/tiles/" + i + "/icon", tiles.get(i).get("icon"), images);
        for (int t = 0; t < themes.size(); t++) {
            for (String k : List.of("apply", "revert")) script(out, "/themes/" + t + "/desktop/" + k, map(themes.get(t).get("desktop")).get(k));
            image(out, "/themes/" + t + "/pocketop/wallpaper", map(themes.get(t).get("pocketop")).get("wallpaper"), assets, MAX_IMAGE, images);
            String desktop = (String) map(themes.get(t).get("desktop")).get("wallpaper");
            if (desktop != null && !desktop.startsWith("#")) image(out, "/themes/" + t + "/desktop/wallpaper", desktop, assets, MAX_IMAGE, images);
        }
        for (int s = 0; s < settings.size(); s++) {
            List<Map<String, Object>> choices = maps(settings.get(s), "choices");
            for (int i = 0; i < choices.size(); i++) image(out, "/settings/" + s + "/choices/" + i + "/image", choices.get(i).get("image"), assets, MAX_IMAGE, images);
        }
        return out;
    }

    /** {@code bin/} 에 든, 실행할 수 없는 파일 */
    List<Problem> notExecutable() {
        List<Problem> out = new ArrayList<>();
        files.forEach((path, executable) -> { if (path.startsWith("bin/") && !executable) out.add(new Problem("/", "bundle", path + ": 실행 권한이 없음 (chmod +x)")); });
        return out;
    }

    private boolean has(List<Problem> out, String at, String rel) {
        if (files.containsKey(rel)) return true;
        out.add(new Problem(at, "bundle", rel + ": 묶음에 없음"));
        return false;
    }

    private void script(List<Problem> out, String at, Object path) {
        if (path != null && has(out, at, (String) path) && !files.get((String) path)) out.add(new Problem(at, "bundle", path + ": 실행 권한이 없음"));
    }

    private void icon(List<Problem> out, String at, Object icon, Images images) throws IOException {
        if (icon != null && !((String) icon).startsWith("nf:")) image(out, at, icon, Map.of(), MAX_ICON, images);
    }

    private void image(List<Problem> out, String at, Object path, Map<String, File> assets, int limit, Images images) throws IOException {
        if (path == null) return;
        String rel = (String) path;
        File f = new File(dir, rel);
        if (ManifestRules.isAsset(rel)) {
            String name = rel.substring(ManifestRules.ASSETS.length() + 1);
            if (!assets.containsKey(name)) out.add(new Problem(at, "bundle", rel + ": assets 에 그 이름이 없음"));
            f = assets.get(name);
            if (f == null) return;
        } else if (!has(out, at, rel)) return;
        int[] size = rel.endsWith(".png") ? pngSize(f) : images.size(f);
        if (size == null) out.add(new Problem(at, "bundle", rel + ": 그림이 아님"));
        else if (size[0] <= 0 || size[1] <= 0 || size[0] > limit || size[1] > limit)
            out.add(new Problem(at, "bundle", rel + ": " + size[0] + "x" + size[1] + " px, " + limit + " px 까지"));
    }

    /** PNG 머리의 {가로, 세로}. PNG 가 아니면 null */
    private static int[] pngSize(File f) throws IOException {
        try (InputStream raw = Files.newInputStream(f.toPath()); DataInputStream in = new DataInputStream(raw)) {
            if (in.readLong() != 0x89504E470D0A1A0AL) return null;
            in.readInt();   // 첫 토막의 길이
            if (in.readInt() != 0x49484452) return null;   // "IHDR"
            return new int[] {in.readInt(), in.readInt()};
        } catch (EOFException e) { return null; }
    }
}
