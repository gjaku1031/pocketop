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
 * 본 뒤라 도는 가상 머신의 디스크를 바꾸는 일이 없다. 무엇을 새로 만들지는 그때 설치가 쥐고 있는 {@link Permit} 만 안다. 표시에는 적지 않는다:
 * 적어 두면 끊긴 뒤에 다른 것이 켜면서 사람의 홈을 지운다.
 * <p>
 * 가상 머신은 "새것" 이라고 적힌 디스크를 포맷한다. 그 글은 방금 새로 만든 파일에만 적고, 있던 파일에는 어떤 길로도 적지 않는다.
 * <p>
 * 디스크마다 꼴의 번호가 있다. 앱이 바뀌며 전의 우분투를 그대로 켤 수 없게 되면 {@link #FORMAT} 을 올리고, 스스로 옮겨 주지 못하는 꼴까지
 * {@link #OLDEST} 를 올린다. 옆에 적힌 번호({@value #FORMATS})가 이 둘의 밖이면 켜지 않는다: 더 새 앱이 쓰던 디스크에도 손대지 않는다.
 */
public final class VmDisks {
    private static final String TAG = "PocketopVm";
    /** 설치가 디스크를 만들기 전에 두고 데스크탑까지 다 깔면 지운다. 설치도 가상 머신을 켜서 하므로 켜기는 이것을 막지 않는다 */
    static final String INSTALLING = "installing";
    /** 덜 끝난 설치가 간 데까지와 멈춘 까닭. 사람에게 말할 때만 쓴다: 무엇을 이어서 할지는 우분투가 제 디스크에서 안다 */
    private static final String REACHED = "installing.reached";
    /** 새 디스크의 끝에 적는 글의 앞. 뒤에 디스크의 크기가 붙는다. 읽는 쪽은 {@code vm/system/init} 이다 */
    private static final String NEW_DISK = "pocketop: new disk ";
    private static final int NEW_DISK_BYTES = 4096;

    /** 이 앱이 만드는 디스크의 꼴이고, 아는 가장 새 꼴 */
    static final int FORMAT = 1;
    /** 이 앱이 이어 쓸 수 있는 가장 옛 꼴. avf 판의 매니페스트에도 같은 값이 있어 깔기 전에 견준다 (update/GitHubSource) */
    public static final int OLDEST = 1;
    /** 디스크의 이름마다 꼴의 번호. 없는 것은 1 이다 */
    private static final String FORMATS = "format.json";

    /** 디스크를 만들어도 된다는 한 번의 허락. 도는 설치({@link VmInstall}) 하나만 쥐고, 그 설치가 끝나거나 그 프로세스가 죽으면 없다. 어디에도 적지 않는다 */
    interface Permit {
        /** @return 새로 만들 것. 이미 주었거나 허락한 설치가 끝났으면 null */
        Fresh take();
    }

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
     * 덜 끝난 설치. 무엇을 지워도 되는지는 여기 없다 ({@link Permit}).
     *
     * @param metered   데이터가 드는 네트워크로 받아도 된다고 사람이 답했다
     * @param tries     앱이 스스로 이어서 한 횟수
     * @param paused    사람이 멈췄거나 안 되어 끝났다: 앱이 스스로 잇지 않는다
     * @param old       쓰던 우분투가 온전히 있다: 이 표시만 지우면 그대로 쓴다
     * @param replacing 있던 디스크를 새로 만들려던 것이 아직 다 되지 않았다. 끊기면 스스로 잇지 않고 사람에게 다시 묻는다
     */
    public record Setup(boolean metered, int tries, boolean paused, boolean old, boolean replacing) {
        /** @return 스스로 잇지 않는 것으로 바꾼 것 */
        public Setup stopped() { return new Setup(metered, tries, true, old, replacing); }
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

    private JSONObject formats() throws IOException, JSONException {
        File f = new File(dir, FORMATS);
        return f.exists() ? new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)) : new JSONObject();
    }

    /** 옆에 적힌 꼴의 번호. 읽지 못하면 아는 어떤 것보다 크다 */
    int format(File disk) {
        try {
            return formats().optInt(disk.getName(), 1);
        } catch (IOException | JSONException e) {
            Log.w(TAG, "디스크의 꼴을 읽지 못함", e);
            return Integer.MAX_VALUE;   // 모르는 디스크에는 손대지 않는다
        }
    }

    /**
     * 이어 쓸 수 있는 가장 옛 꼴이 이것인 앱으로 바꾸면 지금 우분투를 쓰지 못하는지.
     *
     * @param oldest 그 앱의 {@link #OLDEST}
     * @return 있는 디스크 가운데 하나라도 더 옛것이면 true. 디스크가 없으면 false
     */
    public boolean olderThan(int oldest) { return all().stream().anyMatch(d -> holds(d) && format(d) < oldest); }

    /**
     * 이 앱이 쓰지 못하는 꼴의 디스크가 있으면 켜지 않는다.
     *
     * @param f 켜기 전에 새로 만들 것. 만들지 않으면 null
     * @throws VmWhy.Refused 새로 만들고도 남는 디스크의 꼴을 이 앱이 모르거나 버렸다
     */
    void fits(Fresh f) throws VmWhy.Refused {
        for (File d : all()) {
            if (!holds(d) || f == Fresh.ALL || f == Fresh.SYSTEM && d.equals(system)) continue;
            int was = format(d);
            if (was > FORMAT) throw VmWhy.of(VmWhy.Kind.DISK_NEWER).refused();
            if (was < OLDEST) throw VmWhy.of(VmWhy.Kind.DISK_OLDER).refused();
        }
    }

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
            return new Setup(o.getBoolean("metered"), o.getInt("tries"), o.getBoolean("paused"), o.getBoolean("old"), o.getBoolean("replacing"));
        } catch (IOException | JSONException e) {
            Log.w(TAG, "덜 끝난 설치의 표시를 읽지 못함", e);
            return new Setup(false, 0, true, false, false);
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
            JSONObject o = new JSONObject().put("metered", s.metered).put("tries", s.tries).put("paused", s.paused).put("old", s.old).put("replacing", s.replacing);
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
        reached(null);
        syncDir();
    }

    /** @return 덜 끝난 설치가 간 데까지. {@link InstallStep#error} 는 멈춘 까닭이다. 모르면 null */
    public InstallStep reached() {
        File f = new File(dir, REACHED);
        if (!mark.exists() || !f.exists()) return null;
        try {
            return InstallStep.of(new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)));
        } catch (IOException | JSONException e) {
            Log.w(TAG, "설치가 간 데까지를 읽지 못함", e);
            return null;
        }
    }

    /**
     * 설치가 간 데까지를 적는다. 적지 못해도 설치는 그대로 한다.
     *
     * @param s 적을 것. null 이면 지운다
     */
    public void reached(InstallStep s) {
        File f = new File(dir, REACHED), part = new File(dir, REACHED + ".part");
        try {
            if (s == null) {
                Files.deleteIfExists(f.toPath());
                return;
            }
            dir.mkdirs();
            Files.write(part.toPath(), s.json().toString().getBytes(StandardCharsets.UTF_8));
            Files.move(part.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | JSONException e) {
            Log.w(TAG, "설치가 간 데까지를 적지 못함", e);
        }
    }

    /**
     * 허락받은 대로 디스크를 새로 만든다. 아무도 디스크를 쥐지 않은 것을 본 뒤에만 부른다.
     *
     * @param p 도는 설치가 쥔 허락. 여기서 쓰고 나면 없다
     * @throws IOException 허락이 없거나({@link VmWhy.Kind#UNFINISHED}) 남을 디스크를 쓰지 못하거나({@link #fits}. 둘 다 아무것도 바꾸지 않았다) 만들지 못함
     */
    void renew(Permit p) throws IOException {
        Setup s = setup();
        Fresh f = s == null ? null : p.take();
        if (f == null) throw VmWhy.of(VmWhy.Kind.UNFINISHED).refused();
        fits(f);
        // 바꾸기 전에 적는다: 뒤에 적으면 그 사이에 끊겼을 때 빈 디스크를 쓰던 우분투로 안다
        if (f != Fresh.MISSING && s.old) write(new Setup(s.metered, s.tries, s.paused, false, s.replacing));
        between.run();
        // 우분투 먼저: 여기서 끊기면 홈은 그대로다
        if (f != Fresh.MISSING || !holds(system)) make(system, systemBytes);
        between.run();
        if (f == Fresh.ALL || !holds(home)) make(home, homeBytes);
        between.run();
        if (s.replacing) write(new Setup(s.metered, s.tries, s.paused, false, false));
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
        if (format(disk) != FORMAT) relabel(disk);
        move(fresh, disk);
        Log.i(TAG, "새 디스크: " + disk.getName() + ", " + (bytes >> 20) + "MB 까지");
    }

    /** 번호는 그 이름의 디스크가 없는 동안에만 바꾼다: 어디서 끊겨도 있는 디스크의 번호가 틀리지 않는다. 지우는 것은 바로 갈릴 디스크다 */
    private void relabel(File disk) throws IOException {
        File part = new File(dir, FORMATS + ".part");
        try (FileOutputStream out = new FileOutputStream(part)) {
            JSONObject o = new JSONObject();
            for (File d : all()) o.put(d.getName(), format(d));   // 읽지 못하던 것이면 남는 디스크는 계속 모르는 것이다
            out.write(o.put(disk.getName(), FORMAT).toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (JSONException e) {
            throw new IOException(e);
        }
        Files.deleteIfExists(disk.toPath());
        syncDir();
        between.run();
        move(part, new File(dir, FORMATS));
        between.run();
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
