/**
 * 우분투가 도는 가상 머신을 켜고, 살피고, 끈다 (docs/avf/DESIGN.md). {@code :vm} 프로세스의
 * {@link io.github.gjaku1031.pocketop.vm.VmService} 만 가상 머신을 쥐고, 다른 프로세스는
 * {@link io.github.gjaku1031.pocketop.vm.VmClient} 로 닿는다.
 * <p>
 * 차례와 판단은 {@code VmEngine} 에 있고 안드로이드를 부르지 않는다. 안드로이드의 숨은 API 는 {@code AvfHypervisor},
 * 폰의 메모리와 권한은 {@code AndroidVmPhone} 뒤에 있어 단위 시험은 그 둘을 가짜로 간다.
 */
package io.github.gjaku1031.pocketop.vm;
