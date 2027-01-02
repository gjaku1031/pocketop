package io.github.gjaku1031.pocketop.backup;

import android.content.Context;

import java.io.IOException;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 백업의 우분투 쪽: 홈과 목록을 담고 가져온다 ({@code EngineParts} 가 꽂는다). 백업 파일의 형식, 앱 파일, 설정은 {@link Backup} 이 한다.
 */
public interface GuestBackup {
    /**
     * 이 판의 것을 꽂는다. 앱의 프로세스가 뜰 때 한 번.
     *
     * @param parts Context 를 받아 만드는 것
     */
    static void use(Function<Context, GuestBackup> parts) { GuestBackupParts.parts = parts; }

    /**
     * 이 판의 것을 만든다.
     *
     * @param c 아무 Context
     * @return 백업의 우분투 쪽
     */
    static GuestBackup of(Context c) { return GuestBackupParts.parts.apply(c); }

    /**
     * 가져온다. 안 됐으면 던진다. 바꾸기 전이면 쓰던 것은 그대로고, 우분투의 홈을 바꾼 뒤면 그 글이 무엇이 바뀌었고 쓰던 것이 어디 있는지 말한다.
     *
     * @param from       백업 파일. 여러 번 읽을 수 있다
     * @param p          진행 글을 받을 곳
     * @param swap       거짓이면 읽어 보기만 하고 아무것도 바꾸지 않는다
     * @param keepLocked 명령으로 바뀌지 않는 설정 열쇠(settings.CommandLocked)는 지금 값을 둔다
     * @return 사용자가 볼 남은 일을 읽는 쪽의 언어로 꺼내는 것. 없으면 null
     * @throws IOException 읽거나 옮기지 못했다
     */
    Supplier<String> bringIn(Backup.Archive from, Backup.Progress p, boolean swap, boolean keepLocked) throws IOException;

    /**
     * 우분투를 담는다. 백업의 마지막 차례라 tar 의 끝까지 써도 된다. 깔린 우분투가 없으면 아무것도 하지 않는다.
     *
     * @param w   받을 백업
     * @param now 새로 만드는 항목의 시각 (초)
     * @param p   진행 글을 받을 곳
     * @throws IOException 담지 못했다
     */
    void write(Backup.Writer w, long now, Backup.Progress p) throws IOException;
}
