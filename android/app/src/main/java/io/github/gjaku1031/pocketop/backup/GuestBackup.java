package io.github.gjaku1031.pocketop.backup;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.Function;

/**
 * 백업의 우분투 쪽: 담고, 풀고, 지금 우분투와 바꾼다. 판마다 다르다 ({@code EngineParts} 가 꽂는다). 백업 파일의 형식, 앱 파일, 설정은 {@link Backup} 이 한다.
 * 가져오기의 차례: {@link #sink} 로 풀고, {@link #check}, 다른 앱의 것이면 {@link #adopt}, {@link #swap}, 설정까지 되면 {@link #commit}, 안 됐으면 {@link #back},
 * 끝으로 {@link #clear}.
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

    /** 백업을 제 차례로 가져오는 판의 일 ({@link #importer}) */
    interface Importer {
        /**
         * 가져온다. 안 됐으면 던진다. 바꾸기 전이면 쓰던 것은 그대로고, 우분투를 바꾼 뒤면 그 글이 무엇이 바뀌었고 쓰던 것이 어디 있는지 말한다.
         *
         * @param from       백업 파일. 여러 번 읽을 수 있다
         * @param p          진행 글을 받을 곳
         * @param swap       거짓이면 읽어 보기만 하고 아무것도 바꾸지 않는다
         * @param keepLocked 명령으로 바뀌지 않는 설정 열쇠(settings.CommandLocked)는 지금 값을 둔다
         * @return 사용자가 볼 남은 일을 읽는 쪽의 언어로 꺼내는 것. 없으면 null
         * @throws IOException 읽거나 옮기지 못했다
         */
        java.util.function.Supplier<String> run(Backup.Archive from, Backup.Progress p, boolean swap, boolean keepLocked) throws IOException;
    }

    /**
     * 이 판이 만드는 백업의 형식.
     *
     * @return 머리표에 적는 수
     */
    default int format() { return Backup.FORMAT; }

    /**
     * 우분투를 통째로 바꾸지 않는 판의 가져오기. 있으면 {@link #sink} 부터 {@link #trash} 까지는 불리지 않는다.
     *
     * @return 가져오는 일. 통째로 바꾸는 판이면 null
     */
    default Importer importer() { return null; }

    /**
     * 우분투를 담는다. 백업의 마지막 차례라 tar 의 끝까지 써도 된다. 깔린 우분투가 없으면 아무것도 하지 않는다.
     *
     * @param w   받을 백업
     * @param now 새로 만드는 항목의 시각 (초)
     * @param p   진행 글을 받을 곳
     * @throws IOException 담지 못했다
     */
    void write(Backup.Writer w, long now, Backup.Progress p) throws IOException;

    /**
     * 가져온 우분투를 풀 수 있는 빈자리.
     *
     * @return 바이트
     */
    long freeBytes();

    /**
     * 앞 가져오기가 남긴 것이 아직 있는지: 있으면 지금 빈자리는 곧 늘어날 값이다.
     *
     * @return 있으면 true
     */
    boolean leftovers();

    /**
     * 백업의 우분투 항목을 받아 푸는 쪽.
     *
     * @param stage 풀어 둘 폴더
     * @return 받는 쪽. 아직 열지 않았다
     */
    Backup.GuestSink sink(File stage);

    /**
     * 다 푼 우분투가 쓸 수 있는 것인지 보고, 백업에 담지 않는 것을 채운다.
     *
     * @param stage 풀어 둔 폴더
     * @throws IOException 덜 풀렸다
     */
    void check(File stage) throws IOException;

    /**
     * 다른 앱의 우분투를 이 앱의 것으로 만든다 (바꿔 넣기 전, 풀어 놓은 자리에서). 옮기지 못한 것을 우분투 안에 적어 둔다.
     *
     * @param stage 풀어 둔 폴더
     * @param move  이전 앱에서 이 앱으로 옮기는 규칙 (다 풀며 본 것이 들어 있다)
     * @param left  옮기지 못한 설정
     * @return 적어 둔 파일의 게스트 경로
     * @throws IOException 쓰지 못했다
     */
    String adopt(File stage, Relocation move, List<String> left) throws IOException;

    /**
     * 우분투의 프로그램을 끝내고, 푼 우분투를 제자리에 넣는다. 예전 것은 {@link #commit} 까지 남긴다.
     *
     * @param stage 풀어 둔 폴더
     * @throws IOException 끝나지 않은 프로그램이 있거나 바꾸지 못했다
     */
    void swap(File stage) throws IOException;

    /**
     * 가져오기가 다 됐다: 새 우분투를 쓴다.
     *
     * @throws IOException 디스크에 적지 못했다
     */
    void commit() throws IOException;

    /**
     * 바꾸다 실패했다: 예전 우분투를 제자리로 돌리고, 멈춘 것을 다시 띄운다.
     *
     * @throws IOException 돌리지 못했다
     */
    void back() throws IOException;

    /** {@link #commit} 뒤에 예전 우분투를 지운다. 못 지우면 로그만 */
    void clear();

    /**
     * 되돌리며 치워 둔 것들. 실패한 가져오기가 지운다. 예전 우분투는 넣지 않는다: 되돌리지 못한 때면 그것이 하나뿐인 사용자의 우분투다.
     *
     * @return 지울 것들
     */
    List<File> trash();
}
