package io.github.gjaku1031.pocketop.backup;

import java.util.Map;

/** 다른 패키지의 시험이 {@link BackupPrefs#replaced} 를 부르는 길 (시험 전용) */
public final class BackupPrefsAccess {
    private BackupPrefsAccess() { }

    /**
     * @param file       저장소 이름
     * @param backup     백업의 값
     * @param now        지금 값
     * @param keepLocked 명령으로 시작한 복원
     * @return 넣을 값
     */
    public static Map<String, Object> replaced(String file, Map<String, Object> backup, Map<String, ?> now, boolean keepLocked) {
        return BackupPrefs.replaced(file, backup, now, keepLocked);
    }
}
