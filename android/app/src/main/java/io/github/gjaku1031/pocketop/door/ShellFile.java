package io.github.gjaku1031.pocketop.door;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;

/**
 * 셸 폴더({@code /data/local/tmp})의 작은 글 파일. 상주(셸 uid)가 쓰고 앱이나 다음 상주가 읽는다: 포트, 공개 키, 상태 한 줄, 물러난 모니터의 기억.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class ShellFile {
    /** 앱도 읽는다 */
    public static final String ALL_READ = "rw-r--r--";
    /** 셸만 읽고 쓴다 */
    public static final String SHELL_ONLY = "rw-------";

    private ShellFile() { }

    /**
     * 파일을 갈아 쓴다. 옆의 {@code .tmp} 에 쓰고 이름을 바꾼다: 읽는 쪽이 반쪽을 보지 않게. 권한은 내용을 쓰기 전에 건다: 셸만 읽을 글이 잠깐도 열리지 않게.
     * 한 파일은 한 프로세스만 쓴다 (둘이 쓰면 {@code .tmp} 가 겹친다).
     *
     * @param file 쓸 파일
     * @param text 내용 전체
     * @param mode {@link #ALL_READ} 나 {@link #SHELL_ONLY}
     * @throws IOException 쓰기·권한 바꾸기·이름 바꾸기 가운데 하나가 안 됐다
     */
    public static void write(File file, String text, String mode) throws IOException {
        write(file, text, mode, false);
    }

    /**
     * {@link #write} 와 같되 디스크에 내려간 뒤에 돌아온다: 되돌릴 것의 기록처럼, 뒤이어 할 일보다 먼저 남아 있어야 하는 글.
     *
     * @param file 쓸 파일
     * @param text 내용 전체
     * @param mode {@link #ALL_READ} 나 {@link #SHELL_ONLY}
     * @throws IOException {@link #write} 의 까닭이나 디스크에 내리지 못함
     */
    public static void writeForGood(File file, String text, String mode) throws IOException { write(file, text, mode, true); }

    private static void write(File file, String text, String mode, boolean sync) throws IOException {
        Path tmp = new File(file.getPath() + ".tmp").toPath();
        Files.write(tmp, new byte[0]);
        try {
            Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString(mode));
        } catch (UnsupportedOperationException e) {
            // POSIX 권한이 없는 파일 시스템 (시험하는 PC): 그대로 둔다
        }
        Files.write(tmp, text.getBytes(StandardCharsets.UTF_8));
        if (sync) force(tmp, StandardOpenOption.WRITE);
        Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (sync) force(file.getAbsoluteFile().getParentFile().toPath(), StandardOpenOption.READ);   // 바꾼 이름까지
    }

    private static void force(Path p, StandardOpenOption how) throws IOException {
        try (FileChannel c = FileChannel.open(p, how)) { c.force(true); }
    }

    /**
     * 파일을 읽는다.
     *
     * @param file 읽을 파일
     * @return 앞뒤 빈칸을 뗀 내용 (빈 글일 수 있다), 없거나 읽지 못하면 null
     */
    public static String read(File file) {
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
