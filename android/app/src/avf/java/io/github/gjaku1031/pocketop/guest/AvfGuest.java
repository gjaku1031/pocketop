package io.github.gjaku1031.pocketop.guest;

import android.content.Context;

import io.github.gjaku1031.pocketop.phonefiles.PhoneMount;
import io.github.gjaku1031.pocketop.phonefiles.PhoneStorage;
import io.github.gjaku1031.pocketop.vm.VmDisks;
import io.github.gjaku1031.pocketop.vm.VmPort;
import io.github.gjaku1031.pocketop.vm.VmService;

import java.io.File;
import java.io.IOException;

/** avf 판의 {@link Guest}: 가상 머신에서 도는 우분투. 깔렸는지 답하고 끄기만 한다. 프로그램을 돌리고 받는 것은 {@link RelayGuest} */
public final class AvfGuest extends RelayGuest {
    /** 다 깔린 우분투. 판을 묻는 것은 우분투를 켜야 알 수 있어 비워 둔다 */
    private static final GuestState INSTALLED = new GuestState(true, null, 0, 0, "KDE Plasma", true, false, false, null);
    /** 깔다 만 우분투 ({@link GuestState#stage1Interrupted}) */
    private static final GuestState CUT = new GuestState(true, "Ubuntu", 0, 0, null, false, false, false, null);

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

    @Override public String powerOff() throws IOException { return vm.powerOff(); }
}
