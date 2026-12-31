package io.github.gjaku1031.pocketop;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Process;
import android.util.Log;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.guest.AvfSetup;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmFacts;

import java.io.IOException;
import java.util.stream.Collectors;

/** 가상 머신을 켤 권한을 무선 디버깅의 셸로 스스로 준다. 설치로는 받지 못하는 권한이다 */
final class VmGrants implements AvfSetup.Grants {
    /** 셸에 붙는 것까지 */
    private static final long SHELL_MS = 30_000;

    private final Context app;

    VmGrants(Context app) { this.app = app; }

    @Override public boolean missing() { return VmFacts.PERMISSIONS.stream().anyMatch(p -> app.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED); }

    @Override public boolean reachable() { return PocketopSettings.wirelessUse(app) && MonitorPacesetter.of(app).pairing() == MonitorPacesetter.Pairing.PAIRED; }

    @Override public void get() throws IOException {
        String grants = VmFacts.PERMISSIONS.stream().map(p -> "pm grant " + app.getPackageName() + " " + p).collect(Collectors.joining("; "));
        PhoneCommand.Result r = PhoneCommand.run(app, grants, SHELL_MS);
        if (missing()) {
            Log.w("Pocketop", "가상 머신의 권한을 받지 못함: " + r);
            throw new ShownFailure(() -> Texts.get(R.string.setup_grant_failed, r.ran() ? r.tail(2) : r.why()));
        }
        freshVmProcess();
    }

    /**
     * 권한에 딸린 그룹은 새로 뜨는 프로세스부터 붙는다: 권한 없이 떠 있던 {@code :vm} 을 내린다. 권한이 없었으니 그 안에 도는 가상 머신은 없다.
     * 묶어 둔 쪽이 있으면 안드로이드가 새로 띄운다
     */
    private void freshVmProcess() {
        for (ActivityManager.RunningAppProcessInfo p : app.getSystemService(ActivityManager.class).getRunningAppProcesses())
            if (p.processName.equals(app.getPackageName() + ":vm")) Process.killProcess(p.pid);
    }
}
