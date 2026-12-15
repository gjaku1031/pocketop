package io.github.gjaku1031.pocketop.capability;

import io.github.gjaku1031.pocketop.capability.Readings.Found;

/**
 * 셸 uid 만 볼 수 있는 것: 디스플레이 HAL 서비스는 sepolicy 가 일반 앱에 숨기고, /system/bin 도 폰에 따라 앱에 안 보일 수 있다.
 * 무선 디버깅에 처음 붙었을 때 한 번 묻는다 ({@link Capabilities#needsShell}).
 */
record ShellAnswer(Found sfdo, Found hal) {
    /** {@code connectrace.QtiDisplayConfig} 가 부르는 서비스 */
    static final String HAL = "vendor.qti.hardware.display.config.IDisplayConfig/default";
    private static final String HEAD = "pocketop-capability ";

    /** {@code service check} 는 종료 값으로 알려 주지 않아 글로 본다 ("Service X: found" · ": not found") */
    static final String COMMAND = "if command -v sfdo >/dev/null 2>&1; then echo " + HEAD + "sfdo=yes; else echo " + HEAD + "sfdo=no; fi; "
            + "case \"$(service check " + HAL + " 2>&1)\" in *': not found'*) echo " + HEAD + "hal=no;; *': found'*) echo " + HEAD + "hal=yes;; esac";

    static ShellAnswer parse(String out) { return new ShellAnswer(read(out, "sfdo"), read(out, "hal")); }

    private static Found read(String out, String key) {
        for (String line : out.split("\\R")) {
            if (line.trim().equals(HEAD + key + "=yes")) return Found.YES;
            if (line.trim().equals(HEAD + key + "=no")) return Found.NO;
        }
        return Found.UNKNOWN;
    }

    boolean complete() { return sfdo != Found.UNKNOWN && hal != Found.UNKNOWN; }

    /** 저장할 글. {@link #parse} 로 되읽는다 */
    String save() {
        return HEAD + "sfdo=" + (sfdo == Found.YES ? "yes" : "no") + "\n" + HEAD + "hal=" + (hal == Found.YES ? "yes" : "no");
    }
}
