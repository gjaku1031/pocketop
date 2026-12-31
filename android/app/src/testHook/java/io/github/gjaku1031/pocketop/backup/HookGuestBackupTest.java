package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.guest.ImportSwap;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import org.junit.jupiter.api.Test;

/** 백업 파일 안의 이름과 지금 판의 폴더 이름: 저마다 적혀 있어 같은지 본다 */
class HookGuestBackupTest {
    @Test void 백업_안의_우분투_이름은_rootfs_폴더의_이름이다() {
        assertEquals(LinuxRuntime.DIR, BackupEntries.GUEST_DIR);
    }

    @Test void 풀어_두는_폴더를_치우는_쪽도_안다() {
        assertEquals(Backup.STAGE, ImportSwap.STAGE);
    }
}
