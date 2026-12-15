package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.util.List;

/** restoretest 가 메모리에 내보낸 파일이 없을 때 다운로드/Pocketop 의 가장 최근 Pocketop 백업을 고른다 (#231 실기) */
class BackupLatestTest {

    static Backup.Found f(long id, String name, long added) { return new Backup.Found(id, name, added); }

    @Test
    void 가장_늦게_더한_Pocketop_백업을_고른다() {
        Backup.Found pick = Backup.newestBackup(List.of(
                f(1, "pocketop-backup-20261130-1820.pocketopbak", 1_764_500_000),
                f(7, "pocketop-backup-20261201-0443.pocketopbak", 1_764_563_000),
                f(3, "pocketop-ubuntu-20261127-0900.tar.gz", 1_764_600_000),     // 예전 우분투 백업: 고르지 않는다
                f(5, "notes.pocketopbak", 1_764_700_000)));
        assertEquals(7, pick.id);
    }

    @Test
    void 같은_시각이면_나중_id_같은_이름이_겹쳐_붙은_번호도_받는다() {
        Backup.Found pick = Backup.newestBackup(List.of(
                f(10, "pocketop-backup-20261201-0443.pocketopbak", 1_764_563_000),
                f(11, "pocketop-backup-20261201-0443 (1).pocketopbak", 1_764_563_000)));
        assertEquals(11, pick.id);
    }

    @Test
    void 이름을_바꾸기_전에_만든_백업도_고른다() {
        Backup.Found pick = Backup.newestBackup(List.of(
                f(1, "pocketop-backup-20261130-1820.pocketopbak", 1_764_500_000),
                f(2, "deck-backup-20261201-0443.deckbak", 1_764_563_000)));
        assertEquals(2, pick.id);
    }

    @Test
    void 없으면_null() {
        assertNull(Backup.newestBackup(List.of(f(1, "pocketop-log-20261201-044300.txt", 1))));
    }
}
