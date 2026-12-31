package io.github.gjaku1031.pocketop.vm;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Verdict;
import io.github.gjaku1031.pocketop.capability.VmAbility;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.stream.Collectors;

/** 켜기 전에 아는 것: 이 폰이 가상 머신을 켤 수 있는지, 우분투를 까는 데 얼마가 드는지. 가상 머신이나 {@code :vm} 프로세스를 부르지 않는다 */
public final class VmFacts {
    /** adb 로 주는 권한 */
    public static final List<String> PERMISSIONS = List.of("android.permission.MANAGE_VIRTUAL_MACHINE", "android.permission.USE_CUSTOM_VIRTUAL_MACHINE");

    /**
     * 우분투를 까는 데 드는 것.
     *
     * @param download 받을 양 (바이트)
     * @param disk     폰의 저장 공간에 차지할 자리 (바이트)
     */
    public record Size(long download, long disk) { }

    /** 앱에 든 것을 읽지 못할 때. vm/system/SOURCE 의 어림과 같다 */
    private static final Size GUESS = new Size(700L << 20, 3000L << 20);

    private VmFacts() { }

    /**
     * 이 폰에서 아예 안 되는지. 권한 없이도 안다: 안드로이드의 {@code getCapabilities} 도 앱 안에서 이 속성을 읽어 답한다.
     *
     * @param c 아무 Context
     * @return 까닭 (부른 스레드의 언어). 되는지 모르거나 되면 null
     */
    public static String unable(Context c) {
        return able(c.getPackageManager().hasSystemFeature(AndroidVmPhone.FEATURE), AndroidVmPhone.property("ro.boot.hypervisor.vm.supported"))
                ? null : Texts.get(R.string.vm_why_unsupported);
    }

    /**
     * @param feature   안드로이드에 가상 머신 기능이 있다
     * @param supported 하이퍼바이저가 보호되지 않는 가상 머신을 켤 수 있다고 적은 것. 우리 커널은 보호된 가상 머신에서 뜨지 않는다
     */
    static boolean able(boolean feature, String supported) { return feature && supported != null && (supported.equals("1") || supported.equals("true")); }

    /**
     * 능력표에 꽂을 것.
     *
     * @param c 앱
     * @return 이 폰의 가상 머신을 아는 것
     */
    public static VmAbility ability(Context c) {
        return new VmAbility() {
            @Override public Verdict verdict() {
                return unable(c) == null ? new Verdict(Verdict.State.YES, R.string.vm_why_able) : new Verdict(Verdict.State.NO, R.string.vm_why_unsupported);
            }

            @Override public String memory() {
                String soc = AndroidVmPhone.soc(), hypervisor = AndroidVmPhone.property("ro.boot.hypervisor.version");
                return Texts.get(R.string.vm_limit_line, Chip.limitMb(soc, hypervisor), Texts.get(Chip.why(soc, hypervisor)));
            }
        };
    }

    /**
     * 까는 것을 멈춘 까닭을 {@code :vm} 이 알림으로 남겼으면 거둔다.
     *
     * @param c 아무 Context
     */
    public static void clearNotice(Context c) { c.getSystemService(android.app.NotificationManager.class).cancel(VmService.STOPPED); }

    /** 정해진 크기 (MB). 데스크탑 전용 모드가 아니면 늘 이것이다 */
    public static final int USUAL_MB = VmEngine.DEFAULT_MB;

    /** @return 이 폰에서 가상 머신에 줄 수 있는 가장 큰 메모리 (MB) */
    public static int limitMb() { return Chip.limitMb(AndroidVmPhone.soc(), AndroidVmPhone.property("ro.boot.hypervisor.version")); }

    /**
     * 데스크탑 전용 모드가 다른 앱을 껐는지를 {@code :vm} 에 알린다. 다음에 켤 때 본다. 표시가 잘못 남아도 폰에 남은 메모리와 칩의 한도 안에서만 늘린다.
     *
     * @param c   아무 Context
     * @param yes 껐다
     */
    public static void cleared(Context c, boolean yes) {
        File f = clearedMark(c);
        try {
            if (!yes) Files.deleteIfExists(f.toPath());
            else if (!f.exists()) Files.createFile(f.toPath());
        } catch (IOException e) {
            Log.w("PocketopVm", "다른 앱을 껐다는 표시를 바꾸지 못함", e);
        }
    }

    static File clearedMark(Context c) { return new File(VmService.dir(c), "cleared"); }

    /** @return 다른 가상 머신을 같이 켜면 폰이 멎을 수 있는 하이퍼바이저면 true (docs/avf/DESIGN.md "기준 폰과 메모리") */
    public static boolean alone() { return !Chip.kvm(AndroidVmPhone.property("ro.boot.hypervisor.version")); }

    /**
     * 처음부터 끝까지 까는 데 드는 것. {@code vm/system/build.sh} 가 initrd 와 함께 앱에 넣는다.
     *
     * @param c 아무 Context
     * @return 크기
     */
    public static Size size(Context c) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getAssets().open("vm/system.json"), StandardCharsets.UTF_8))) {
            return size(in.lines().collect(Collectors.joining()));
        } catch (IOException e) {
            Log.w("PocketopVm", "우분투의 크기를 읽지 못해 어림을 씀", e);
            return GUESS;
        }
    }

    static Size size(String json) throws IOException {
        try {
            JSONObject o = new JSONObject(json);
            return new Size(o.getLong("download_mb") << 20, o.getLong("disk_mb") << 20);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }
}
