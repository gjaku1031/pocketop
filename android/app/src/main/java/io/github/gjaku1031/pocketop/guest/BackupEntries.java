package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.extension.PhoneRecords;
import io.github.gjaku1031.pocketop.settings.TileIcons;

/**
 * Pocketop 백업(tar) 안의 이름 규칙 (#231). 내보낼 때와 가져올 때 같은 규칙을 쓴다.
 * <ul>
 * <li>{@code linuxfs/…}: 게스트 우분투 (filesDir/linuxfs, 홈의 ~/.ssh 키 포함)</li>
 * <li>{@code files/…}: 앱 파일 중 {@link #APP_KEEP} 에 적은 것만 (filesDir 기준, 문라이트 페어링 키 moonlight/client.*, 글꼴, 확장의 장부와 묶음, 폰 화면의 배경 그림과 고른 사진, 홈 타일의 아이콘 이미지)</li>
 * <li>{@link #PREFS}: 앱 설정 전부 ({@link BackupPrefs}), {@link #MANIFEST}: 형식 판·만든 앱</li>
 * </ul>
 * 백업 파일은 남이 만든 것일 수 있으므로, 거슬러 올라가는 이름이나 정해진 자리 밖 이름은 null (건너뜀).
 * 앱 파일은 '담는 목록'이다: filesDir 에는 우분투 복사본(linuxfs.backup-*, 시험 우분투 linuxfs.test.*)·받는 중인 rootfs·진단 기록처럼
 * 수 GB 짜리가 생겨, 빼는 목록이면 그것까지 담아 내보내기가 끝나지 않았다 (#231 실기 11-30). 옮겨야 할 앱 데이터를 filesDir 에 새로 두면 여기 더한다.
 */
public final class BackupEntries {
    public static final String GUEST_DIR = "linuxfs", APP_FILES = "files/";
    public static final String PREFS = "pocketop/prefs.json", MANIFEST = "pocketop/manifest.json";
    /** 이름을 바꾸기 전(앱 0.5.4 전)에 만든 백업의 같은 것 (#201). 읽기만 한다 */
    static final String OLD_PREFS = "deck/prefs.json", OLD_MANIFEST = "deck/manifest.json";

    /** 설정에서 고른 배경 사진의 원본 ({@code extension.ExtensionSettings}). 확장의 장부와 함께 두지 않는다: 확장이 없는 백업을 복원하면 그 폴더는 비운다 ({@link PhoneRecords#markRestored}) */
    public static final String BACKGROUND = "background";

    /** filesDir 바로 아래에서 앱 파일로 담는 것 (폴더면 그 아래 전부) */
    static final String[] APP_KEEP = {"moonlight", "font.ttf", PhoneRecords.DIR, "wallpaper", BackupEntries.BACKGROUND, TileIcons.DIR};
    /** 그 안에서도 담지 않는 것 (filesDir 기준, / 로 끝나면 폴더째): 문라이트 프레임 기록(디버그)과 날짜별 기록 (#65) */
    static final String[] RUNTIME_FILES = {"moonlight/frames.csv", "moonlight/log/", PhoneRecords.DIR + "/" + PhoneRecords.RESTORED};

    public enum Kind { GUEST, APP_FILE, PREFS, MANIFEST }

    public static final class Entry {
        public final Kind kind;
        /** GUEST: tar 이름 그대로 (linuxfs/…), APP_FILE: filesDir 기준, 나머지: tar 이름 */
        public final String path;
        Entry(Kind kind, String path) { this.kind = kind; this.path = path; }
    }

    private BackupEntries() { }

    /** tar 이름 하나를 가른다. 담지 않는 이름이면 null */
    public static Entry of(String name) {
        if (name.equals(PREFS) || name.equals(OLD_PREFS)) return new Entry(Kind.PREFS, name);
        if (name.equals(MANIFEST) || name.equals(OLD_MANIFEST)) return new Entry(Kind.MANIFEST, name);
        if (!safe(name)) return null;
        if (name.startsWith(GUEST_DIR + "/")) return new Entry(Kind.GUEST, name);
        if (name.startsWith(APP_FILES)) {
            String rel = name.substring(APP_FILES.length());
            return !rel.isEmpty() && appFile(rel) ? new Entry(Kind.APP_FILE, rel) : null;
        }
        return null;
    }

    /** filesDir 기준 경로 rel 을 앱 파일로 담는지 (폴더면 끝 / 가 있어도 된다) */
    public static boolean appFile(String rel) {
        String top = rel.split("/", 2)[0];
        boolean keep = false;
        for (String k : APP_KEEP) if (top.equals(k)) keep = true;
        if (!keep) return false;
        for (String r : RUNTIME_FILES) if (rel.equals(r) || r.endsWith("/") && (rel + "/").startsWith(r)) return false;
        return safe(rel);
    }

    /** 절대 경로·역슬래시·빈 칸·"."·".." 이 없는 상대 경로 */
    private static boolean safe(String name) {
        if (name.isEmpty() || name.startsWith("/") || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0) return false;
        String body = name.endsWith("/") ? name.substring(0, name.length() - 1) : name;
        for (String part : body.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) return false;
        }
        return true;
    }
}
