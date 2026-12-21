package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 물러난 모니터의 기억을 셸 폴더의 파일 둘에 둔다 (ADR-0075). 상주와 앱이 다시 떠도 남는다.
 * <ul>
 * <li>기억: 모니터 지문이 들어 셸만 읽는다 (0600).</li>
 * <li>앱이 읽는 것: 지금 모니터의 상태 한 줄 ({@link HeldBack}). 지문은 없다 (0644).</li>
 * </ul>
 * 읽지 못한 줄은 버린다: 잘못 물러나 있는 것보다 다시 세는 것이 낫다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
@NotShown("셸 프로세스의 로그")
final class BackoffFiles implements Backoff.Store {
    private static final String HEAD = "v1";

    private final File memory, shown;
    private final Consumer<IOException> failed;

    /**
     * 두 파일로 만든다.
     *
     * @param memory 기억 (셸만)
     * @param shown  앱이 읽는 한 줄
     * @param failed 쓰지 못했을 때 (로그). 경주는 그대로 돈다
     */
    BackoffFiles(File memory, File shown, Consumer<IOException> failed) {
        this.memory = memory;
        this.shown = shown;
        this.failed = failed;
    }

    @Override public List<Backoff.Entry> load() {
        List<Backoff.Entry> out = new ArrayList<>();
        String s = read(memory);
        if (s == null) return out;
        for (String line : s.split("\n")) {
            Backoff.Entry e = parse(line);
            if (e != null) out.add(e);
        }
        return out;
    }

    @Override public void save(List<Backoff.Entry> all, Backoff.Entry now) {
        StringBuilder b = new StringBuilder();
        for (Backoff.Entry e : all) b.append(line(e)).append('\n');
        int epoch = now != null ? now.epoch() : all.isEmpty() ? 0 : all.get(0).epoch();   // 한 세대의 것만 남아 있다
        HeldBack h = new HeldBack(epoch, all.size(), now == null ? 0 : now.goalHz(), now == null ? 0 : (int) Math.round(now.used().hz()), now == null ? 0 : now.at());
        try {
            write(memory, b.toString(), "rw-------");
            write(shown, h.text() + "\n", "rw-r--r--");
        } catch (IOException e) {
            failed.accept(e);
        }
    }

    /**
     * 앱이 읽는 한 줄.
     *
     * @param shown 상주가 적은 파일
     * @return 상태. 없거나 못 읽으면 {@link HeldBack#NONE}
     */
    static HeldBack shown(File shown) { return HeldBack.parse(read(shown)); }

    private static String line(Backoff.Entry e) {
        return String.join(" ", HEAD, String.valueOf(e.epoch()), String.valueOf(e.goalHz()), e.who(), e.step().name(), text(e.preferred()), text(e.used()), String.valueOf(e.at()));
    }

    private static Backoff.Entry parse(String line) {
        String[] f = line.trim().split(" ");
        if (f.length != 8 || !f[0].equals(HEAD)) return null;
        try {
            return new Backoff.Entry(Integer.parseInt(f[1]), Integer.parseInt(f[2]), f[3], Backoff.Step.valueOf(f[4]), mode(f[5]), mode(f[6]), Long.parseLong(f[7]));
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    /** "2560x1440x8333333xrgb" (주기는 ns) */
    static String text(HalMode m) { return m.width() + "x" + m.height() + "x" + m.vsyncNs() + "x" + (m.yuv() ? "yuv" : "rgb"); }

    private static HalMode mode(String s) {
        String[] f = s.split("x");
        return new HalMode(Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2]), f[3].equals("yuv"));
    }

    private static String read(File f) {
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException | RuntimeException e) {
            return null;   // 아직 물러난 적이 없다
        }
    }

    /** 옆 파일에 쓰고 이름을 바꾼다: 읽는 쪽이 반쪽을 읽지 않게. 권한은 내용을 쓰기 전에 건다 */
    private static void write(File f, String text, String mode) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        Files.write(tmp.toPath(), new byte[0]);
        try {
            Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString(mode));
        } catch (UnsupportedOperationException e) {
            // POSIX 권한이 없는 파일 시스템 (시험하는 PC): 그대로 둔다
        }
        Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
