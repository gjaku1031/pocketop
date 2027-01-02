package io.github.gjaku1031.pocketop.gui;

import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/**
 * 렌더러가 쓸 GPU 드라이버. 이 시험 가지(avf-next)에서는 정하지 않으면 앱에 담은 RADV 다 (vm/radv/README.md).
 * 고른 것으로 데스크탑이 끝나면 그 까닭을 적고 폰의 것으로 돌아간다. 다시 고르면 까닭을 지우고 또 해 본다.
 * 고르는 것은 메인 프로세스이고 쓰고 돌아가는 것은 {@code :gpu} 라 파일에 둔다
 */
public final class GpuDriver {
    /** 고를 수 있는 것 */
    enum Choice {
        SYSTEM(""), RADV("libvulkan_radeon.so");

        /** 렌더러에 넘길 파일 이름. 빈 글이면 폰의 것 */
        final String library;

        Choice(String library) { this.library = library; }

        /** 명령에서 쓰는 이름 */
        String word() { return name().toLowerCase(Locale.ROOT); }
    }

    /** 폰의 것으로 돌아간 까닭 */
    enum Why {
        /** 그 드라이버로 시작하지 못했다: 열 수 없거나, 렌더러가 쓸 수 없거나, 게스트가 거절했다 */
        UNUSABLE,
        /** 데스크탑을 보이던 렌더러가 죽거나 멈췄다 */
        ENDED,
        /** 데스크탑을 보이던 채로 폰이 다시 켜졌다 */
        PHONE_RESTARTED
    }

    /** 고른 적이 없을 때 */
    private static final Choice DEFAULT = Choice.RADV;

    private final File file;
    /** 있으면 마지막 이음이 RADV 로 그렸다. 고른 것은 다음 이음부터라 {@link #file} 만으로는 무엇이 돌던 중이었는지 모른다 */
    private final File radvRan;

    /**
     * 적어 둔 것을 읽을 준비만 한다.
     *
     * @param dir 앱의 파일 폴더
     */
    public GpuDriver(File dir) {
        file = new File(dir, "gpu-driver");
        radvRan = new File(dir, "gpu-driver-radv-ran");
    }

    /** 셰이더를 둘 곳을 RADV 에 알린다: 스스로 찾는 곳은 앱이 쓸 수 없어 켤 때마다 다시 만든다. 드라이버를 열기 전에 */
    static void keepShaders(File cache) {
        try {
            Os.setenv("MESA_SHADER_CACHE_DIR", new File(cache, "radv").getPath(), true);
        } catch (ErrnoException e) {
            Log.w(DesktopCodes.TAG, "셰이더를 둘 곳을 정하지 못함", e);
        }
    }

    /** 적어 둔 것: 고른 것, 돌아갔으면 그 까닭 */
    private String[] read() {
        try {
            return file.exists() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII).split(" ") : new String[] {DEFAULT.word()};
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "고른 GPU 드라이버를 읽지 못함: 폰의 것을 씀", e);
            return new String[0];
        }
    }

    private void write(String s) throws IOException {
        File next = new File(file.getPath() + ".new");
        Files.write(next.toPath(), s.getBytes(StandardCharsets.US_ASCII));
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private static boolean radv(String[] s) { return s.length > 0 && s[0].equals(Choice.RADV.word()); }

    /** 지금 이으면 쓸 것 */
    Choice now() {
        String[] s = read();
        return radv(s) && s.length == 1 ? Choice.RADV : Choice.SYSTEM;
    }

    /**
     * 지금 잇는다: 쓸 것을 정하고, 탈이 나면 무엇이 돌던 중이었는지 알게 적어 둔다.
     *
     * @return 이 이음이 쓸 것. 적지 못하면 폰의 것이다: 적지 않고 RADV 를 쓰면 되풀이해 죽어도 돌아가지 못한다
     */
    Choice use() {
        Choice c = now();
        try {
            if (c == Choice.RADV) Files.write(radvRan.toPath(), new byte[0]);
            else Files.deleteIfExists(radvRan.toPath());
            return c;
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "쓸 GPU 드라이버를 적지 못함: 폰의 것을 씀", e);
            return Choice.SYSTEM;
        }
    }

    /** 데스크탑이 고른 드라이버 탓으로 끝났을 수 있다. 마지막 이음이 폰의 것을 썼으면 아무 일도 하지 않는다: 고르기만 한 것은 아직 탓할 수 없다 */
    void failed(Why why) {
        if (now() == Choice.SYSTEM || !radvRan.exists()) return;
        Log.w(DesktopCodes.TAG, "고른 GPU 드라이버를 그만 쓰고 폰의 것으로 돌아감: " + why);
        try {
            write(Choice.RADV.word() + " " + why);
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "폰의 GPU 드라이버로 돌아간 것을 적지 못함", e);
        }
    }

    /**
     * 고른다. 데스크탑을 다음에 이을 때부터 듣는다.
     *
     * @param word {@code system} 이나 {@code radv}. null 이면 그대로 둔다
     * @return 지금 모습
     * @throws IOException 적지 못함
     */
    public String choose(String word) throws IOException {
        if (word != null) {
            write(Choice.valueOf(word.toUpperCase(Locale.ROOT)).word());
            return Texts.get(R.string.vm_gpu_next, word);
        }
        String[] s = read();
        if (!radv(s)) return Texts.get(R.string.vm_gpu_system);
        if (s.length == 1) return Texts.get(R.string.vm_gpu_radv);
        return Texts.get(switch (s[1]) {
            case "UNUSABLE" -> R.string.vm_gpu_unusable;
            case "PHONE_RESTARTED" -> R.string.vm_gpu_restarted;
            default -> R.string.vm_gpu_ended;
        });
    }
}
