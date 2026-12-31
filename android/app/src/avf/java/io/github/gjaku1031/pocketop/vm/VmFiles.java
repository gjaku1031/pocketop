package io.github.gjaku1031.pocketop.vm;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 가상 머신이 쓰는 파일. 커널과 initrd 는 앱에 들어 있고(assets {@code vm/}), 하이퍼바이저가 파일의 fd 를 받으므로 앱 폴더에 풀어 둔다.
 * 디스크는 설치가 만든다. 켜져 있다는 표시도 여기 남긴다: 다음에 떴을 때 남아 있으면 갑자기 꺼진 것이다.
 */
final class VmFiles {
    private static final String TAG = "PocketopVm";
    private static final String KERNEL = "Image", INITRD = "initrd", SYSTEM = "system.img", HOME = "home.img";
    /**
     * 설치가 덜 끝났다는 표시. 설치가 디스크를 만들기 전에 두고 데스크탑까지 다 깔면 지운다. 설치도 가상 머신을 켜서 하므로 켜기({@link #missing})는
     * 이것을 보지 않는다
     */
    static final String INSTALLING = "installing";
    /** ARM64 Image 의 56 번째 바이트에 있는 표시 */
    private static final byte[] ARM64_MAGIC = {'A', 'R', 'M', 0x64};
    private static final int ARM64_MAGIC_AT = 56;

    /** 앱에 든 파일을 여는 길 */
    interface Packed {
        /**
         * 연다.
         *
         * @param name assets {@code vm/} 아래의 이름
         * @return 내용
         * @throws IOException 없거나 읽지 못함
         */
        InputStream open(String name) throws IOException;
    }

    private final File dir;
    private final Packed packed;
    private final String build;

    /**
     * 아무것도 만들지 않는다.
     *
     * @param dir    {@code files/vm}
     * @param packed 앱에 든 파일
     * @param build  이 앱의 이름표. 바뀌면 커널을 다시 푼다
     */
    VmFiles(File dir, Packed packed, String build) {
        this.dir = dir;
        this.packed = packed;
        this.build = build;
    }

    File dir() { return dir; }

    /** @return 디스크. {@code /dev/vda} 부터의 차례 */
    List<File> disks() { return disks(dir); }

    private static List<File> disks(File dir) { return List.of(new File(dir, SYSTEM), new File(dir, HOME)); }

    File kernel() { return new File(dir, KERNEL); }

    File initrd() { return new File(dir, INITRD); }

    /** @return 켜는 데 없는 파일의 이름들. 다 있으면 빈 목록 */
    List<String> missing() {
        List<String> gone = new ArrayList<>();
        for (String name : new String[] {KERNEL, INITRD}) {
            try (InputStream in = packed.open(name)) {
                if (in.read() < 0) gone.add(name);
            } catch (IOException e) {
                gone.add(name);
            }
        }
        for (File disk : disks()) if (!holds(disk)) gone.add(disk.getName());
        return gone;
    }

    private static boolean holds(File disk) { return disk.isFile() && disk.length() > 0; }

    /**
     * 우분투가 다 깔렸는지. 디스크 폴더만 본다.
     *
     * @param dir {@code files/vm}
     * @return 디스크가 다 있고 설치가 덜 끝났다는 표시가 없으면 true
     */
    static boolean installed(File dir) { return disks(dir).stream().allMatch(VmFiles::holds) && !new File(dir, INSTALLING).exists(); }

    /**
     * 커널과 initrd 를 푼다. 이 앱의 것이 이미 풀려 있으면 그대로 둔다.
     *
     * @throws IOException 쓰지 못했거나, 커널이 ARM64 의 것이 아님({@link VmWhy.Refused})
     */
    void unpack() throws IOException {
        File stamp = new File(dir, "unpacked");
        if (kernel().isFile() && initrd().isFile() && stamp.isFile()
                && build.equals(new String(Files.readAllBytes(stamp.toPath()), StandardCharsets.UTF_8))) return;
        Files.deleteIfExists(stamp.toPath());
        for (File f : new File[] {kernel(), initrd()}) {
            File part = new File(dir, f.getName() + ".part");
            try (InputStream in = packed.open(f.getName())) {
                Files.copy(in, part.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        checkKernel();
        Files.write(stamp.toPath(), build.getBytes(StandardCharsets.UTF_8));
    }

    /** 압축된 커널이나 다른 기계의 커널이면 콘솔에 아무것도 없이 멎는다. 켜기 전에 말한다 */
    private void checkKernel() throws IOException {
        byte[] magic = new byte[ARM64_MAGIC.length];
        try (RandomAccessFile f = new RandomAccessFile(kernel(), "r")) {
            if (f.length() >= ARM64_MAGIC_AT + magic.length) {
                f.seek(ARM64_MAGIC_AT);
                f.readFully(magic);
            }
        }
        if (!java.util.Arrays.equals(magic, ARM64_MAGIC)) throw VmWhy.of(VmWhy.Kind.BROKEN, KERNEL).refused();
    }

    // ================= 켜져 있다는 표시 =================

    private File data() { return new File(dir, "data.json"); }

    private JSONObject read() {
        try {
            if (data().isFile()) return new JSONObject(new String(Files.readAllBytes(data().toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Log.w(TAG, "표시를 읽지 못해 새로 씀", e);
        }
        return new JSONObject();
    }

    /** @return 켰다는 표시가 남아 있는지. 가상 머신이 없는데 true 면 멈춘 것을 보지 못한 채 앱이 끝난 것이다 */
    boolean markedOn() { return read().optBoolean("on"); }

    /** @return 표시를 남길 때 폰이 켜진 횟수. 모르면 -1 */
    int markedBoot() { return read().optInt("boot", -1); }

    /** @return 표시를 남길 때 폰이 켜져 있던 시간 (ms). 모르면 0 */
    long markedUp() { return read().optLong("up_ms"); }

    /** @return 앞의 것이 제대로 꺼지지 못한 까닭. 제대로 꺼졌거나 모르면 null */
    VmWhy lastCut() {
        JSONObject o = read().optJSONObject("cut");
        if (o == null) return null;
        try {
            JSONArray a = o.getJSONArray("args");
            Object[] args = new Object[a.length()];
            for (int i = 0; i < args.length; i++) args[i] = a.getString(i);
            return VmWhy.of(VmWhy.Kind.valueOf(o.getString("kind")), args);
        } catch (JSONException | IllegalArgumentException e) {
            Log.w(TAG, "앞의 까닭을 읽지 못함", e);
            return null;
        }
    }

    /**
     * 켜져 있다는 표시를 남긴다. 다른 칸은 그대로 둔다.
     *
     * @param memMb 켠 메모리 (MB)
     * @param boots 폰이 켜진 횟수 ({@link VmPhone#boots})
     * @param upMs  폰이 켜진 뒤 흐른 시간 ({@link VmPhone#upMs})
     * @throws IOException 쓰지 못함
     */
    void markOn(int memMb, int boots, long upMs) throws IOException {
        try {
            JSONObject o = read().put("on", true).put("mem_mb", memMb).put("boot", boots).put("up_ms", upMs);
            o.remove("cut");
            write(o);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * 켜져 있다는 표시를 지운다. 다른 칸은 그대로 둔다.
     *
     * @param why 꺼진 까닭. 제대로 꺼지지 못한 것이면 남긴다. 없으면 null
     * @throws IOException 쓰지 못함
     */
    void markOff(VmWhy why) throws IOException {
        try {
            JSONObject o = read().put("on", false);
            if (why != null && why.kind().cut) o.put("cut", new JSONObject().put("kind", why.kind().name()).put("args", new JSONArray(List.of(why.args()))));
            write(o);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private void write(JSONObject o) throws IOException {
        File part = new File(dir, "data.json.part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();   // 폰이 갑자기 꺼져도 표시는 남아야 한다
        }
        Files.move(part.toPath(), data().toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }
}
