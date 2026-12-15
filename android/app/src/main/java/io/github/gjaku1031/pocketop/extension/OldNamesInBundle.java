package io.github.gjaku1031.pocketop.extension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 깔린 확장이 앱 0.5.4 에서 바꾼 이름을 쓰는지 (#201). 옛 이름의 링크나 별칭을 남기지 않았으므로, 옛 판의 확장은 그대로 두면 위젯이 사라지거나
 * 소켓·명령을 찾지 못해 조용히 깨진다. 그런 확장은 '업데이트 필요' 로 보이고 타일·위젯·서비스를 돌리지 않는다 (규격 7장).
 * 묶음의 manifest 와 글 파일을 읽는다 (작은 것만, 묶음은 깐 뒤 바뀌지 않으니 해시마다 한 번). 안드로이드 API 를 쓰지 않는다 (OldNamesInBundleTest).
 */
final class OldNamesInBundle {
    /**
     * 옛 이름: 위젯 자리 deck-side·deck-top, 테마와 설정의 "deck" 항목, 앱 위젯 deck/…, 게스트의 /run/deck·/var/lib/deck·/usr/local/…/deck,
     * 환경 변수 DECK_…, 명령 deck-… . 다른 컴퓨터의 ~/.config/deck 은 그 컴퓨터의 파일이라 이름을 바꾸지 않았다: 보지 않는다
     */
    static final Pattern OLD = Pattern.compile("\"deck-(side|top)\"|\"deck\"\\s*:|\"deck/[a-z]"
            + "|/run/deck\\b|/var/lib/deck\\b|/usr/local/(lib|share)/deck\\b|\\bDECK_[A-Z]"
            + "|(?<![\\w.-])deck-(mcp|bar-say|open|desktop|herdr|toggle|ime|session-env|session-bus)\\b");
    /** 이보다 큰 파일과 이보다 많은 파일은 보지 않는다 (그림·아이콘은 글이 아니다) */
    private static final long MAX_FILE = 512 << 10;
    private static final int MAX_FILES = 400;

    private static final Map<String, String> SEEN = new ConcurrentHashMap<>();
    private static final String NONE = "";

    private OldNamesInBundle() { }

    /** 처음 찾은 옛 이름 (로그에 남긴다). 없으면 null. digest 가 같으면 다시 읽지 않는다 */
    static String find(Path folder, String digest) {
        if (digest != null && !digest.isEmpty()) {
            String known = SEEN.get(digest);
            if (known != null) return known.equals(NONE) ? null : known;
        }
        String found = scan(folder);
        if (digest != null && !digest.isEmpty()) SEEN.put(digest, found == null ? NONE : found);
        return found;
    }

    static String scan(Path folder) {
        Deque<Path> dirs = new ArrayDeque<>();
        dirs.add(folder);
        int files = 0;
        while (!dirs.isEmpty() && files < MAX_FILES) {
            try (DirectoryStream<Path> all = Files.newDirectoryStream(dirs.poll())) {
                for (Path p : all) {
                    if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                        dirs.add(p);
                        continue;
                    }
                    if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) || Files.size(p) > MAX_FILE || ++files > MAX_FILES) continue;
                    byte[] b = Files.readAllBytes(p);
                    if (binary(b)) continue;
                    Matcher m = OLD.matcher(new String(b, StandardCharsets.ISO_8859_1));
                    if (m.find()) return folder.relativize(p) + ": " + m.group();
                }
            } catch (IOException | DirectoryIteratorException e) {
                // 읽지 못한 폴더: 본 데까지로 답한다 (확장이 깨진 것은 다른 곳이 알린다)
            }
        }
        return null;
    }

    private static boolean binary(byte[] b) {
        for (int i = 0; i < Math.min(b.length, 4096); i++) if (b[i] == 0) return true;
        return false;
    }
}
