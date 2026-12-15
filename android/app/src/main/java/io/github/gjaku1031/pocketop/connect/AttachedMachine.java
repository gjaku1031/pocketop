package io.github.gjaku1031.pocketop.connect;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

/**
 * 지금 붙은 머신 (#160 의 패널 목록 위젯). 앱이 준비해 주는 우분투의 {@link HerdrTarget} 표시만 본다.
 * 확장(서버 연결)이 남기는 표시는 읽지 않는다: 그 확장은 공식 목록을 떠났고 (#216), 앱은 확장의 id 와 상태 폴더를 알지 않는다
 */
public final class AttachedMachine {
    private AttachedMachine() { }

    /** 머신 이름. 붙은 머신이 없으면 null. 파일을 읽는다: 메인 스레드 밖에서 */
    public static String now() {
        if (LinuxRuntime.context() == null || !LinuxRuntime.available()) return null;
        return HerdrTarget.machine(MachineWatch.readAttached());
    }
}
