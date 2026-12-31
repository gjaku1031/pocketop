package io.github.gjaku1031.pocketop.vm;

/**
 * 가상 머신의 한때.
 *
 * @param state    켜짐
 * @param why      꺼져 있거나 꺼지는 까닭. 없으면 null
 * @param memMb    도는 것의 메모리 (MB). 꺼졌으면 0
 * @param cpus     도는 것의 코어 수. 꺼졌으면 0
 * @param network  도는 것에 네트워크가 달렸는지
 * @param answers  우분투가 지금 제어 연결에 답하는지
 * @param limitMb  이 폰의 한도 (MB)
 * @param run      몇 번째로 켠 것인지. 켤 때마다 다르다: 켜라는 말이 받아들여졌는지 가린다
 * @param ubuntu   도는 것 안의 우분투가 어디까지 됐는지
 * @param before   앞에 켰던 것이 제대로 꺼지지 못한 까닭. 제대로 꺼졌거나 모르면 null
 * @param lessMb   도는 중에 폰이 잇달아 다시 켜져 줄여 둔 메모리 (MB). 줄이지 않았으면 0
 * @param disk     도는 것이 켜지며 살핀 디스크
 */
record VmStatus(VmClient.State state, VmWhy why, int memMb, int cpus, boolean network, boolean answers, int limitMb, long run,
        VmClient.Ubuntu ubuntu, VmWhy before, int lessMb, Disk disk) {
    /** 우분투가 켜지며 디스크를 살핀 결과 (vm/system/README.md 의 {@code boot}) */
    enum Disk {
        /** 멀쩡하거나 아직 말이 없다 */
        FINE,
        /** 살피거나 고치는 중이고 오래 걸린다 */
        CHECKING,
        /** 상한 데를 고쳤다 */
        REPAIRED,
        /** 읽거나 고치지 못해 우분투를 켜지 않았다 */
        BROKEN
    }

    /** @return 켜져 있거나 켜고 끄는 중이면 true */
    boolean live() { return state != VmClient.State.OFF && state != VmClient.State.DIED; }
}
