package io.github.gjaku1031.pocketop.vm;

import io.github.gjaku1031.pocketop.R;

import java.util.Locale;

/**
 * 칩마다 가상 머신에 줄 수 있는 메모리의 한도 (docs/avf/DESIGN.md "기준 폰과 메모리"). 넘기면 폰이 통째로 멎는 칩이 있어
 * 실제 폰에서 잰 데까지만 준다. 넘기는 설정은 두지 않는다 (UPSTREAM.md U-59).
 */
final class Chip {
    /** 재지 않은 칩의 한도 (MB). 가장 약한 하이퍼바이저(Halla)에서 되풀이해 멀쩡했던 크기다 */
    static final int SAFE_MB = 2048;
    /** {@code s5e9955} 와 pKVM 에서 게스트가 메모리를 다 채워 본 가장 큰 크기 (MB) */
    private static final int S5E9955_KVM_MB = 5120;

    private Chip() { }

    /**
     * 한도를 정한다.
     *
     * @param soc        칩 이름 ({@code ro.soc.model}). 못 읽었으면 null 이나 빈 글
     * @param hypervisor 하이퍼바이저의 판 ({@code ro.boot.hypervisor.version}). 못 읽었으면 null 이나 빈 글
     * @return 가상 머신에 줄 수 있는 가장 큰 메모리 (MB)
     */
    static int limitMb(String soc, String hypervisor) {
        return kvm(hypervisor) && soc != null && soc.trim().equalsIgnoreCase("s5e9955") ? S5E9955_KVM_MB : SAFE_MB;
    }

    /** @return 한도를 그렇게 정한 까닭의 글 ({@code R.string}). 인자는 {@link #limitMb} 와 같다 */
    static int why(String soc, String hypervisor) {
        if (limitMb(soc, hypervisor) != SAFE_MB) return R.string.vm_limit_tested;
        return halla(soc, hypervisor) ? R.string.vm_limit_freezes : R.string.vm_limit_untested;
    }

    /** @return 삼성의 하이퍼바이저 Halla 가 도는 폰인지. 인자는 {@link #limitMb} 와 같다 */
    static boolean halla(String soc, String hypervisor) {
        return hypervisor != null && hypervisor.trim().toLowerCase(Locale.ROOT).startsWith("halla") || soc != null && soc.trim().equalsIgnoreCase("s5e9965");
    }

    static boolean kvm(String hypervisor) { return hypervisor != null && hypervisor.trim().toLowerCase(Locale.ROOT).startsWith("kvm"); }
}
