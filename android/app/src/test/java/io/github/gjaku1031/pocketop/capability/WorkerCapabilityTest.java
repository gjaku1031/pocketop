package io.github.gjaku1031.pocketop.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.capability.Readings.Found;
import io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit;
import io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant;
import io.github.gjaku1031.pocketop.shellworker.WorkerOutputs;

import org.junit.jupiter.api.Test;

/** 일꾼 상주가 꽂는 순간의 셸 일을 할 때 쓰는 이름·출력이 셸 길의 것과 같다 (앱이 같은 코드로 읽는다) */
class WorkerCapabilityTest {
    @Test void 이름이_셸_길과_같다() {
        assertEquals(ShellAnswer.HAL, WorkerOutputs.HAL);
        assertEquals(DexSigns.SETTING, WorkerOutputs.DEX_SETTING);
        assertEquals(ChildProcessLimit.SETTING, WorkerOutputs.CHILD_SETTING);
        assertEquals(SecureSettingsGrant.PERMISSION, WorkerOutputs.SECURE_PERMISSION);
    }

    @Test void 능력표_출력을_셸_길의_코드가_읽는다() {
        ShellAnswer a = ShellAnswer.parse(WorkerOutputs.capabilityBlock(true, "Service x: found\n"));
        assertEquals(Found.YES, a.sfdo());
        assertEquals(Found.YES, a.hal());
        assertTrue(a.complete());
        assertFalse(ShellAnswer.parse(WorkerOutputs.capabilityBlock(false, "")).complete(), "HAL 을 모르면 다음에 다시");
    }

    @Test void 자식_프로세스_한도_명령이_셸_길과_같은_차례() {
        for (int sdk : new int[]{31, 33, 34}) {
            StringBuilder joined = new StringBuilder();
            for (java.util.List<String> argv : WorkerOutputs.childLimitOff(sdk)) {
                if (joined.length() > 0) joined.append("; ");
                joined.append(String.join(" ", argv.subList(0, argv.size())).replace("/system/bin/", ""));
            }
            assertEquals(ChildProcessLimit.offCommand(sdk), joined.toString(), "sdk " + sdk);
        }
    }
}
