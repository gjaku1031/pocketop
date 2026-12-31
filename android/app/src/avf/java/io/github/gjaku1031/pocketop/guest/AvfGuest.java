package io.github.gjaku1031.pocketop.guest;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;

import io.github.gjaku1031.pocketop.phonefiles.PhoneMount;
import io.github.gjaku1031.pocketop.phonefiles.PhoneStorage;
import io.github.gjaku1031.pocketop.relay.FdLink;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.vm.VmDisks;
import io.github.gjaku1031.pocketop.vm.VmPort;
import io.github.gjaku1031.pocketop.vm.VmService;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.List;

/** avf 판의 {@link Guest}: 가상 머신에서 도는 우분투. 깔렸는지 답하고, 끄고, 소리를 잇는다. 프로그램을 돌리고 받는 것은 {@link RelayGuest} */
public final class AvfGuest extends RelayGuest {
    /** 다 깔린 우분투. 판을 묻는 것은 우분투를 켜야 알 수 있어 비워 둔다 */
    private static final GuestState INSTALLED = new GuestState(true, null, 0, 0, "KDE Plasma", true, false, false, null);
    /** 깔다 만 우분투 ({@link GuestState#stage1Interrupted}) */
    private static final GuestState CUT = new GuestState(true, "Ubuntu", 0, 0, null, false, false, false, null);

    /** 게스트의 마이크가 인사하기를 기다리는 한도 (ms) */
    private static final int MIC_HELLO_MS = 5_000;

    private final VmDisks disks;
    private final VmPort vm;

    /**
     * 가상 머신의 우분투를 만든다. 앱의 모든 프로세스에서 불린다: 여기서 가상 머신을 켜지 않는다.
     *
     * @param app 앱
     */
    public AvfGuest(Context app) { this(app, VmPort.of(app)); }

    private AvfGuest(Context app, VmPort vm) {
        super(GuestLine.of(app, vm));
        disks = VmService.disks(app);
        this.vm = vm;
    }

    /** 디스크만 본다. 가상 머신이 꺼져 있어도 답한다 */
    @Override public GuestState state() { return state(disks); }

    static GuestState state(VmDisks disks) { return disks.installed() ? INSTALLED : disks.setup() != null ? CUT : GuestState.NONE; }

    /** 우분투의 디스크는 폰에서 열 수 없고, 폰의 파일({@code /mnt/phone}, 그것을 가리키는 {@code /sdcard})만 그 자리의 폰 파일이다 */
    @Override public File onPhone(String path) { return phoneFile(path); }

    @android.annotation.SuppressLint("SdCardPath")   // 게스트 안의 이름이다
    static File phoneFile(String path) {
        for (String top : new String[] {PhoneMount.PATH, "/sdcard"}) {
            if (path.equals(top) || path.startsWith(top + "/")) return new File(PhoneStorage.SHARED, path.substring(top.length()));
        }
        return null;
    }

    @Override public Process soundCommand(String bash) throws IOException {
        return relay.start(new RelayCommand("bash", "-c", bash).mergeErrors());
    }

    /** 게스트의 {@code pocketop-sound} 에 붙는다 (docs/avf/PROTOCOL.md "소리와 마이크") */
    @Override public FileDescriptor microphone() throws IOException {
        try (RelayLink l = relay.socket("/run/user/1000/pocketop-mic.sock", null)) {
            l.readTimeout(MIC_HELLO_MS);
            for (int b, n = 0; (b = l.input().read()) != '\n'; ) if (b < 0 || ++n > 256) throw new IOException("the microphone of the desktop did not answer");
            return Os.dup(((FdLink) l).socket().getFileDescriptor());   // 이미 막히지 않는 꼴이다
        } catch (ErrnoException e) {
            throw new IOException(e);
        }
    }

    /**
     * 우분투에서 root 로 돌린다: 홈을 통째로 다루는 백업과 가져오기만 쓴다. 꺼져 있으면 던진다 ({@link #ready} 가 켠다).
     *
     * @param argv 프로그램의 절대 경로와 인자
     * @return 도는 프로그램. {@code destroy} 하면 게스트에서도 끊긴다
     * @throws IOException 닿지 못했다. 켜지 못했으면 그 까닭
     */
    public Process startAsRoot(List<String> argv) throws IOException { return relay.start(new RelayCommand(argv).user("root")); }

    @Override public String powerOff() throws IOException { return vm.powerOff(); }
}
