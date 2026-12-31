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
 * 디스크는 {@link VmDisks} 다. 켜져 있다는 표시도 여기 남긴다: 다음에 떴을 때 남아 있으면 갑자기 꺼진 것이다. 그렇게 꺼진 것이 잇따르는지도
 * 여기서 센다: 앱의 프로세스가 모두 함께 죽어도 이어서 세야 해서다.
 */
final class VmFiles {
    private static final String TAG = "PocketopVm";
    private static final String KERNEL = "Image", INITRD = "initrd";
    /** ARM64 Image 의 56 번째 바이트에 있는 표시 */
    private static final byte[] ARM64_MAGIC = {'A', 'R', 'M', 0x64};
    private static final int ARM64_MAGIC_AT = 56;
    /** 갑자기 꺼진 뒤 다시 켠 것이 {@link #AGAIN_WINDOW_MS} 안에 이만큼이면 잇따라 꺼지는 것이다 */
    static final int AGAIN_MAX = 2;
    /** 우분투가 {@link #AGAIN_WINDOW_MS} 안에 이만큼 다시 시작했으면 그다음에는 다시 켜지 않는다: 켜지자마자 다시 시작하는 우분투다 */
    static final int RESTARTS_MAX = 2;
    static final long AGAIN_WINDOW_MS = 10 * 60_000;
    /** 우분투가 도는 중에 폰이 이만큼 다시 켜지면 메모리를 줄인다 */
    static final int REBOOTS_MAX = 2;
    /** 한 번에 줄이는 메모리 (MB) */
    static final int LESS_STEP_MB = 512;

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
    private final VmDisks disks;
    private final Packed packed;
    private final String build;

    /**
     * 아무것도 만들지 않는다.
     *
     * @param dir    {@code files/vm}
     * @param disks  그 안의 디스크
     * @param packed 앱에 든 파일
     * @param build  이 앱의 이름표. 바뀌면 커널을 다시 푼다
     */
    VmFiles(File dir, VmDisks disks, Packed packed, String build) {
        this.dir = dir;
        this.disks = disks;
        this.packed = packed;
        this.build = build;
    }

    File dir() { return dir; }

    /** @return 디스크. {@code /dev/vda} 부터의 차례 */
    List<File> disks() { return disks.all(); }

    /** 설치가 허락받은 디스크를 만든다 ({@link VmDisks#renew}) */
    void renewDisks(VmDisks.Permit p) throws IOException { disks.renew(p); }

    /** @return 우분투가 다 깔려 있으면 true ({@link VmDisks#installed}) */
    boolean installed() { return disks.installed(); }

    /** 새로 만들지 않을 디스크를 이 앱이 쓸 수 있는지 ({@link VmDisks#fits}) */
    void fits() throws VmWhy.Refused { disks.fits(null); }

    /** @return 까는 중이고, 데이터가 드는 네트워크로 받아도 된다는 답이 적혀 있지 않으면 true. 읽지 못한 것은 답이 없는 것이다 */
    boolean mustNotPay() {
        VmDisks.Setup s = disks.setup();
        return s != null && !s.metered();
    }

    File kernel() { return new File(dir, KERNEL); }

    File initrd() { return new File(dir, INITRD); }

    /** @return 켜는 데 없는 파일의 이름들. 다 있으면 빈 목록. 디스크는 {@link #installed} 가 본다 */
    List<String> missing() {
        List<String> gone = new ArrayList<>();
        for (String name : new String[] {KERNEL, INITRD}) {
            try (InputStream in = packed.open(name)) {
                if (in.read() < 0) gone.add(name);
            } catch (IOException e) {
                gone.add(name);
            }
        }
        return gone;
    }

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

    private synchronized JSONObject read() {
        try {
            if (data().isFile()) return new JSONObject(new String(Files.readAllBytes(data().toPath()), StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            Log.w(TAG, "표시를 읽지 못해 새로 씀", e);
        }
        return new JSONObject();
    }

    /** @return 켰다는 표시가 남아 있는지. 가상 머신이 없는데 true 면 멈춘 것을 보지 못한 채 앱이 끝난 것이다 */
    boolean markedOn() { return read().optBoolean("on"); }

    /**
     * 표시를 남긴 뒤로 폰이 다시 켜졌는지. 그러면 앞의 가상 머신은 남아 있을 수 없다.
     *
     * @param boots 폰이 켜진 횟수 ({@link VmPhone#boots})
     * @param upMs  폰이 켜진 뒤 흐른 시간 ({@link VmPhone#upMs}). 횟수를 읽지 못하는 폰이면 이것이 줄어든 것으로 안다
     * @return 다시 켜졌으면 true. 모르면 false
     */
    boolean rebooted(int boots, long upMs) {
        JSONObject o = read();
        int then = o.optInt("boot", -1);
        return then >= 0 && boots >= 0 && then != boots || upMs < o.optLong("up_ms");
    }

    /** @return 앞의 것이 제대로 꺼지지 못한 까닭. 제대로 꺼졌거나 모르면 null */
    VmWhy lastCut() { return cut(read()); }

    private static VmWhy cut(JSONObject data) {
        JSONObject o = data.optJSONObject("cut");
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
     * 켜져 있다는 표시를 남긴다.
     *
     * @param memMb  켠 메모리 (MB)
     * @param chosen 사람이 고른 크기다: 폰이 다시 켜져 줄여 둔 것({@link #lessMb})을 잊는다
     * @param first  켜라는 말 한 번에 처음 켜는 것이다. 네트워크 없이 또 켜는 것이면 false: 앞의 것이 갑자기 꺼진 것을 두 번 세지 않는다. 우분투가 다시
     *               시작해 켜는 것도 false: 켜라고 한 이가 없으니 세던 것을 그대로 둔다
     * @param boots  폰이 켜진 횟수 ({@link VmPhone#boots})
     * @param upMs   폰이 켜진 뒤 흐른 시간 ({@link VmPhone#upMs})
     * @throws IOException 쓰지 못함
     */
    synchronized void markOn(int memMb, boolean chosen, boolean first, int boots, long upMs) throws IOException {
        try {
            JSONObject o = read();
            if (first) {
                JSONArray again = crashed(o) ? recent(o, "again", upMs).put(upMs) : null;
                o.put("again", again);   // null 이면 지운다
                o.remove("restarts");
            }
            if (chosen) {
                o.remove("less_mb");
                o.remove("reboots");
            }
            o.put("on", true).put("mem_mb", memMb).put("boot", boots).put("up_ms", upMs);
            o.remove("cut");
            o.remove("phone_off");
            write(o);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * 켰던 것이 멈췄다: 표시를 지운다.
     *
     * @param why        꺼진 까닭. 제대로 꺼지지 못한 것이면 남긴다. 없으면 null
     * @param restarting 우분투가 다시 시작한다. 끝난 것이 아니므로 폰이 다시 켜진 수를 지우지 않는다
     * @throws IOException 쓰지 못함
     */
    synchronized void markOff(VmWhy why, boolean restarting) throws IOException {
        try {
            JSONObject o = read().put("on", false);
            if (why != null && why.kind().cut) put(o, why);
            else if (!restarting) o.remove("reboots");
            write(o);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * 켜지 못했고 도는 것도 없다: 표시만 지운다.
     *
     * @throws IOException 쓰지 못함
     */
    synchronized void unmark() throws IOException {
        try {
            write(read().put("on", false));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private static void put(JSONObject o, VmWhy cut) throws JSONException {
        o.put("cut", new JSONObject().put("kind", cut.kind().name()).put("args", new JSONArray(List.of(cut.args()))));
    }

    // ================= 갑자기 꺼진 것을 세기 =================

    /**
     * 폰이 꺼지거나 다시 켜진다고 안드로이드가 말했다. 이 뒤에 다 끄지 못해도 폰이 멎어서 다시 켜진 것으로 세지 않는다: 배터리가 다 된 것도 이 길이다.
     *
     * @throws IOException 쓰지 못함
     */
    synchronized void markPhoneOff() throws IOException {
        try {
            write(read().put("phone_off", true));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /**
     * 우분투가 도는 중에 폰이 다시 켜졌다 ({@link #rebooted}): 표시를 까닭으로 바꾼다. 안드로이드의 말이 없던 것이 {@link #REBOOTS_MAX} 번이면
     * 메모리가 많아 폰이 멎는 것일 수 있어 줄여 둔다. 한 번이라도 제대로 끄면 처음부터 센다.
     *
     * @param leastMb 이보다 줄이지 않는다 (MB)
     * @throws IOException 쓰지 못함
     */
    synchronized void markRebooted(int leastMb) throws IOException {
        try {
            JSONObject o = read().put("on", false);
            put(o, VmWhy.of(VmWhy.Kind.PHONE_OFF));
            int reboots = o.optInt("reboots") + (o.optBoolean("phone_off") ? 0 : 1);
            if (reboots >= REBOOTS_MAX) {
                int less = Math.max(leastMb, o.optInt("mem_mb") - LESS_STEP_MB);
                Log.w(TAG, "우분투가 도는 중에 폰이 " + reboots + "번 다시 켜져 메모리를 " + less + "MB 로 줄임");
                o.put("less_mb", less);
                reboots = 0;
            }
            o.put("reboots", reboots);
            o.remove("phone_off");
            write(o);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** @return 폰이 잇달아 다시 켜져 줄여 둔 메모리 (MB). 줄이지 않았으면 0 */
    int lessMb() { return read().optInt("less_mb"); }

    /** @return 폰의 램을 스왑으로 쓸지 사람이 고른 것. 고르지 않았으면 {@link SwapPlan.Choice#AUTO} */
    SwapPlan.Choice swap() {
        try {
            return SwapPlan.Choice.valueOf(read().optString("swap", SwapPlan.Choice.AUTO.name()));
        } catch (IllegalArgumentException e) {
            return SwapPlan.Choice.AUTO;
        }
    }

    /**
     * 폰의 램을 스왑으로 쓸지 적는다. 다음에 켤 때부터 듣는다.
     *
     * @param c 고른 것
     * @throws IOException 쓰지 못함
     */
    synchronized void swap(SwapPlan.Choice c) throws IOException {
        try {
            write(read().put("swap", c.name()));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** 앞의 것이 갑자기 꺼졌고 폰이나 사람이 끈 것이 아니다 */
    private static boolean crashed(JSONObject o) {
        VmWhy cut = cut(o);
        return o.optBoolean("on") || cut != null && cut.kind().cut && cut.kind() != VmWhy.Kind.FORCED && cut.kind() != VmWhy.Kind.PHONE_OFF;
    }

    /**
     * 적어 둔 때({@code again} 은 갑자기 꺼진 뒤 다시 켠 때, {@code restarts} 는 우분투가 다시 시작한 때) 가운데 {@link #AGAIN_WINDOW_MS} 안의 것.
     * 폰이 다시 켜지기 전의 것은 {@code upMs} 보다 커서 빠진다
     */
    private static JSONArray recent(JSONObject o, String name, long upMs) {
        JSONArray all = o.optJSONArray(name), out = new JSONArray();
        for (int i = 0; all != null && i < all.length(); i++) {
            long at = all.optLong(i);
            if (at <= upMs && upMs - at < AGAIN_WINDOW_MS) out.put(at);
        }
        return out;
    }

    /**
     * 갑자기 꺼지고 다시 켜기가 잇따르는지. 그렇다고 답하면 잊는다: 켜지 않았으니 되풀이는 끊겼고, 그 뒤에 켜라는 것은 사람이다.
     *
     * @param upMs 폰이 켜진 뒤 흐른 시간
     * @return 이번에는 켜지 않아야 하면 true
     * @throws IOException 쓰지 못함
     */
    synchronized boolean crashingAgain(long upMs) throws IOException {
        JSONObject o = read();
        if (!crashed(o) || recent(o, "again", upMs).length() < AGAIN_MAX) return false;
        o.remove("again");
        write(o);
        return true;
    }

    /**
     * 우분투가 다시 시작했다. 갑자기 꺼진 것과 따로 센다. 너무 잦다고 답하면 잊고, 누가 켜도 잊는다 ({@link #markOn}).
     *
     * @param upMs 폰이 켜진 뒤 흐른 시간
     * @return 다시 켜지 않아야 하면 true
     * @throws IOException 쓰지 못함
     */
    synchronized boolean restartingAgain(long upMs) throws IOException {
        try {
            JSONObject o = read();
            JSONArray at = recent(o, "restarts", upMs);
            boolean tooMany = at.length() >= RESTARTS_MAX;
            o.put("restarts", tooMany ? null : at.put(upMs));
            write(o);
            return tooMany;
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
