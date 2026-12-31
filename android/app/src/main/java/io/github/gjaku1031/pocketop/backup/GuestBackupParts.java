package io.github.gjaku1031.pocketop.backup;

import android.content.Context;

import java.util.function.Function;

/** 꽂아 둔 {@link GuestBackup}. 인터페이스에는 바뀌는 값을 둘 수 없어 여기 둔다 */
final class GuestBackupParts {
    static volatile Function<Context, GuestBackup> parts;

    private GuestBackupParts() { }
}
