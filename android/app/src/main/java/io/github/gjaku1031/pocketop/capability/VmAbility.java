package io.github.gjaku1031.pocketop.capability;

/**
 * 우분투가 가상 머신에서 도는 판이 능력표에 더하는 것. 그 판이 {@link Capabilities#use} 로 꽂는다: 이 패키지는 가상 머신을 모른다.
 */
public interface VmAbility {
    /** @return 이 폰이 우분투의 가상 머신을 켤 수 있는지와 그 까닭 */
    Verdict verdict();

    /** @return 가상 머신에 줄 수 있는 메모리와 그렇게 정한 까닭 한 줄 (앱의 언어) */
    String memory();
}
