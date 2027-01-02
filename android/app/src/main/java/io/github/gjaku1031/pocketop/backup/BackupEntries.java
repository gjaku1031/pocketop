package io.github.gjaku1031.pocketop.backup;

import io.github.gjaku1031.pocketop.settings.TileIcons;

/**
 * Pocketop 백업(tar) 안의 이름 규칙. 내보낼 때와 가져올 때 같은 규칙을 쓴다.
 * <ul>
 * <li>{@code linuxfs/…}: 게스트 우분투 (filesDir/linuxfs, 홈의 ~/.ssh 키 포함)</li>
 * <li>{@code files/…}: 앱 파일 중 {@link #APP_KEEP} 에 적은 것만 (filesDir 기준, 문라이트 페어링 키 moonlight/client.*, 글꼴, 폰 화면의 배경 사진, 홈 타일의 아이콘 이미지)</li>
 * <li>{@link #PREFS}: 앱 설정 전부 ({@link BackupPrefs}), {@link #MANIFEST}: 형식 판·만든 앱</li>
 * <li>{@link #GUEST_ABOUT}: 우분투의 판과 크기, {@link #GUEST_PACKAGES}: 사람이 직접 깐 패키지 ({@code guest.GuestNotes}). 새 우분투로 옮길 때 볼 쪽지라
 * 이 앱의 가져오기는 읽지 않고, 0.7.1 까지의 앱처럼 모르는 이름으로 건너뛴다. 만들지 못했으면 없다</li>
 * </ul>
 * 백업 파일은 남이 만든 것일 수 있으므로, 거슬러 올라가는 이름이나 정해진 자리 밖 이름은 null (건너뜀).
 * 앱 파일은 '담는 목록'이다: filesDir 에는 우분투 복사본(linuxfs.backup-*, 시험 우분투 linuxfs.test.*)·받는 중인 rootfs·진단 기록처럼
 * 수 GB 짜리가 생겨, 빼는 목록이면 그것까지 담아 내보내기가 끝나지 않았다 (실기 11-30). 옮겨야 할 앱 데이터를 filesDir 에 새로 두면 여기 더한다.
 */
public final class BackupEntries {
    /** GUEST_DIR: 우분투의 항목이 시작되는 이름. 기존 방식의 rootfs 폴더 이름과 같다 */
    public static final String GUEST_DIR = "linuxfs", APP_FILES = "files/";
    public static final String PREFS = "pocketop/prefs.json", MANIFEST = "pocketop/manifest.json";
    public static final String GUEST_ABOUT = "pocketop/guest.json", GUEST_PACKAGES = "pocketop/packages.txt";

    /**
     * filesDir 바로 아래에서 앱 파일로 담는 것 (폴더면 그 아래 전부). 확장을 없앤 뒤(ADR-0069) 옛 백업에 든 확장의 장부({@code extensions/})와
     * 고른 사진의 원본({@code background/}), 배경 사진을 없앤 뒤(0.6.0) 옛 백업에 든 배경 사진의 사본({@code wallpaper/}), 폰 터미널에 가져온 글꼴({@code font.ttf}, 결정 114)은 여기 없어 가져오지 않는다
     */
    static final String[] APP_KEEP = {"moonlight", TileIcons.DIR};
    /** 그 안에서도 담지 않는 것 (filesDir 기준, / 로 끝나면 폴더째): 문라이트 프레임 기록(디버그)과 날짜별 기록 (다시 만들어지는 진단 기록이라 옮길 까닭이 없다) */
    static final String[] RUNTIME_FILES = {"moonlight/frames.csv", "moonlight/log/"};

    /** tar 이름의 갈래: 우분투·앱 파일·앱 설정·머리표 */
    public enum Kind { GUEST, APP_FILE, PREFS, MANIFEST }

    /** 가른 tar 이름 하나: 갈래와 풀 자리 */
    public static final class Entry {
        public final Kind kind;
        /** GUEST: tar 이름 그대로 (linuxfs/…), APP_FILE: filesDir 기준, 나머지: tar 이름 */
        public final String path;
        Entry(Kind kind, String path) { this.kind = kind; this.path = path; }
    }

    private BackupEntries() { }

    /**
     * tar 이름 하나를 가른다.
     *
     * @param name tar 안의 이름 (남이 만든 값일 수 있다)
     * @return 갈래와 자리. 담지 않는 이름이거나 거슬러 올라가는 이름이면 null (건너뜀)
     */
    public static Entry of(String name) {
        if (name.equals(PREFS)) return new Entry(Kind.PREFS, name);
        if (name.equals(MANIFEST)) return new Entry(Kind.MANIFEST, name);
        if (!safe(name)) return null;
        if (name.startsWith(GUEST_DIR + "/")) return new Entry(Kind.GUEST, name);
        if (name.startsWith(APP_FILES)) {
            String rel = name.substring(APP_FILES.length());
            return !rel.isEmpty() && appFile(rel) ? new Entry(Kind.APP_FILE, rel) : null;
        }
        return null;
    }

    /**
     * filesDir 기준 경로를 앱 파일로 담는지.
     *
     * @param rel filesDir 기준 경로 (폴더면 끝 / 가 있어도 된다)
     * @return {@link #APP_KEEP} 아래이고 {@link #RUNTIME_FILES} 가 아니며 안전한 이름이면 true
     */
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
