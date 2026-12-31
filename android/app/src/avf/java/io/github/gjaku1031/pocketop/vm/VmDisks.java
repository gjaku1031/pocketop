package io.github.gjaku1031.pocketop.vm;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * 우분투의 디스크 둘과, 설치가 덜 끝났다는 표시({@value #INSTALLING}). 앱의 여러 프로세스가 저마다 만들어 쓴다.
 * <p>
 * 새 디스크를 만드는 곳은 {@link #renew} 하나이고, 부르는 곳은 가상 머신을 켜기 바로 전({@link VmEngine}) 하나다: 디스크를 쥔 것이 없다고
 * 본 뒤라 도는 가상 머신의 디스크를 바꾸는 일이 없다. 무엇을 새로 만들지는 표시에 적어 두므로 어디서 끊겨도 다음에 켤 때 이어진다.
 * <p>
 * 가상 머신은 "새것" 이라고 적힌 디스크를 포맷한다. 그 글은 방금 새로 만든 파일에만 적고, 있던 파일에는 어떤 길로도 적지 않는다.
 */
public final class VmDisks {
    private static final String TAG = "PocketopVm";
    /** 설치가 디스크를 만들기 전에 두고 데스크탑까지 다 깔면 지운다. 설치도 가상 머신을 켜서 하므로 켜기는 이것을 막지 않는다 */
    static final String INSTALLING = "installing";
    /** 새 디스크의 끝에 적는 글의 앞. 뒤에 디스크의 크기가 붙는다. 읽는 쪽은 {@code vm/system/init} 이다 */
    private static final String NEW_DISK = "pocketop: new disk ";
    private static final int NEW_DISK_BYTES = 4096;

    /** 새로 만들 디스크 */
    public enum Fresh {
        /** 없는 것만 */
        MISSING,
        /** 우분투의 것. 홈은 있으면 그대로 */
        SYSTEM,
        /** 홈까지. 홈의 파일이 모두 없어진다 */
        ALL
    }

    /**
     * 덜 끝난 설치.
     *
     * @param fresh   다음에 켤 때 새로 만들 디스크. 만들고 나면 {@link Fresh#MISSING}
     * @param metered 데이터가 드는 네트워크로 받아도 된다고 사람이 답했다
     * @param tries   앱이 스스로 이어서 한 횟수
     * @param paused  사람이 멈췄거나 안 되어 끝났다: 앱이 스스로 잇지 않는다
     * @param old     새로 만들기 전까지는 쓰던 우분투가 온전히 있다
     */
    public record Setup(Fresh fresh, boolean metered, int tries, boolean paused, boolean old) {
        /** @return 쓰던 우분투를 아직 바꾸지 않았으면 true: 이 표시만 지우면 그대로 쓴다 */
        public boolean untouched() { return old && fresh != Fresh.MISSING; }

        /** @return 스스로 잇지 않는 것으로 바꾼 것 */
        public Setup stopped() { return new Setup(fresh, metered, tries, true, old); }

        /**
         * 홈을 지우는 것은 사람이 그렇게 허락한 바로 그 한 번에서만 한다: 끊긴 것을 잇거나 안 된 채로 끝낼 때는 이것으로 바꾼다.
         *
         * @return 홈은 두는 것으로 바꾼 것
         */
        public Setup keepingHome() { return fresh == Fresh.ALL ? new Setup(Fresh.SYSTEM, metered, tries, paused, old) : this; }
    }

    private final File dir, system, home, mark;
    private final long systemBytes, homeBytes;
    /** 디스크를 바꾸는 걸음 사이마다. 시험은 여기서 끊는다 */
    Runnable between = () -> { };

    /**
     * 아무것도 만들지 않는다.
     *
     * @param dir {@code files/vm}
     */
    public VmDisks(File dir) { this(dir, 32L << 30, 64L << 30); }

    /** 시험은 크기를 줄여 쓴다. 크기는 4096 의 배수다 */
    VmDisks(File dir, long systemBytes, long homeBytes) {
        this.dir = dir;
        this.systemBytes = systemBytes;
        this.homeBytes = homeBytes;
        system = new File(dir, "system.img");
        home = new File(dir, "home.img");
        mark = new File(dir, INSTALLING);
    }

    /** @return 우분투의 디스크 */
    public File system() { return system; }

    /** @return 홈의 디스크 */
    public File home() { return home; }

    /** @return 디스크. {@code /dev/vda} 부터의 차례 */
    List<File> all() { return List.of(system, home); }

    static boolean holds(File disk) { return disk.isFile() && disk.length() > 0; }

    /** @return 디스크가 다 있고 덜 끝난 설치가 없으면 true */
    public boolean installed() { return all().stream().allMatch(VmDisks::holds) && !mark.exists(); }

    /**
     * 그렇게 새로 만들면 있던 홈이 없어지는지. 표시가 아니라 지금 있는 파일로 답한다: 덜 깔린 것이라고 적혀 있어도 홈에는 사람의 파일이 있을 수 있다.
     *
     * @param f 새로 만들 디스크
     * @return 있던 {@code home.img} 가 갈리면 언제나 true
     */
    public boolean losesHome(Fresh f) { return f == Fresh.ALL && home.exists(); }

    /**
     * 그렇게 새로 만들면 있던 우분투가 없어지는지. {@link #losesHome} 처럼 지금 있는 파일로 답한다.
     *
     * @param f 새로 만들 디스크
     * @return 있던 {@code system.img} 가 갈리면 true
     */
    public boolean losesSystem(Fresh f) { return f != Fresh.MISSING && holds(system); }

    /** @return 덜 끝난 설치. 없으면 null */
    public Setup setup() {
        if (!mark.exists()) return null;
        try {
            JSONObject o = new JSONObject(new String(Files.readAllBytes(mark.toPath()), StandardCharsets.UTF_8));
            return new Setup(Fresh.valueOf(o.getString("fresh")), o.optBoolean("metered"), o.optInt("tries"), o.optBoolean("paused"), o.optBoolean("old"));
        } catch (IOException | JSONException | IllegalArgumentException e) {
            // 읽지 못했다고 디스크를 새로 만들면 안 된다: 있는 것으로 잇는다
            Log.w(TAG, "덜 끝난 설치의 표시를 읽지 못함", e);
            return new Setup(Fresh.MISSING, false, 0, true, false);
        }
    }

    /**
     * 설치가 덜 끝났다고 적는다. 켜지 않은 때에만 부른다: 켜는 쪽도 이것을 고친다.
     *
     * @param s 적을 것
     * @throws IOException 쓰지 못함
     */
    public void write(Setup s) throws IOException {
        dir.mkdirs();
        File part = new File(dir, INSTALLING + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            JSONObject o = new JSONObject().put("fresh", s.fresh.name()).put("metered", s.metered).put("tries", s.tries).put("paused", s.paused).put("old", s.old);
            out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (JSONException e) {
            throw new IOException(e);
        }
        move(part, mark);
    }

    /**
     * 다 깔렸거나 디스크를 바꾸기 전에 그만뒀다: 덜 끝났다는 표시를 지운다.
     *
     * @throws IOException 지우지 못함
     */
    public void done() throws IOException {
        Files.deleteIfExists(mark.toPath());
        syncDir();
    }

    /**
     * 적어 둔 대로 디스크를 새로 만든다. 만들 것이 없으면 아무 일 없다. 아무도 디스크를 쥐지 않은 것을 본 뒤에만 부른다.
     *
     * @throws IOException 만들지 못함. 다시 부르면 처음부터 다시 만든다
     */
    void renew() throws IOException {
        Setup s = setup();
        if (s == null) return;
        // 바꾸기 전에 적는다: 뒤에 적으면 그 사이에 끊겼을 때 빈 디스크를 쓰던 우분투로 안다
        if (s.fresh != Fresh.MISSING && s.old) write(new Setup(s.fresh, s.metered, s.tries, s.paused, false));
        between.run();
        if (s.fresh == Fresh.ALL || !holds(home)) make(home, homeBytes);
        between.run();
        if (s.fresh != Fresh.MISSING || !holds(system)) make(system, systemBytes);
        between.run();
        if (s.fresh != Fresh.MISSING) write(new Setup(Fresh.MISSING, s.metered, s.tries, s.paused, false));
    }

    /** 새 파일에 만들어 이름을 바꿔 넣는다. 있던 디스크는 통째로 갈린다 */
    private void make(File disk, long bytes) throws IOException {
        File fresh = new File(dir, disk.getName() + ".new");
        Files.deleteIfExists(fresh.toPath());
        // CREATE_NEW 는 O_CREAT|O_EXCL 이다: 있던 파일이면 열리지 않으므로 아래의 글이 있던 디스크에 적힐 수 없다
        try (FileChannel c = FileChannel.open(fresh.toPath(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer end = ByteBuffer.allocate(NEW_DISK_BYTES);
            end.put((NEW_DISK + bytes).getBytes(StandardCharsets.US_ASCII)).rewind();
            // 끝에만 쓰면 앞은 빈 채로 길이가 는다
            for (long at = bytes - NEW_DISK_BYTES; end.hasRemaining(); ) at += c.write(end, at);
            c.force(true);
        }
        move(fresh, disk);
        Log.i(TAG, "새 디스크: " + disk.getName() + ", " + (bytes >> 20) + "MB 까지");
    }

    private void move(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        syncDir();
    }

    /** 이름 바꾸기와 지우기가 전원이 나가도 남게 한다 */
    private void syncDir() throws IOException {
        try (FileChannel c = FileChannel.open(dir.toPath(), StandardOpenOption.READ)) {
            c.force(true);
        }
    }
}
