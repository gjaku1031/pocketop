/**
 * 기기 능력표 (#20, 결정 6·55·57): 이 폰에서 무엇이 되고 안 되는지, 왜 그런지를 한 표가 안다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.capability.Capabilities}: 메인 프로세스의 표 하나. 화면·명령·보고 로그가 여기서 읽는다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.capability.CapabilityTable}: 읽은 값에서 표를 만드는 규칙 (단위 시험).</li>
 * <li>{@link io.github.gjaku1031.pocketop.capability.Api}: 안드로이드 판 검사. {@code SDK_INT} 는 이 패키지에서만 본다
 *     (CI 의 {@code tools/ci/sdk-int-check.py}).</li>
 * <li>{@link io.github.gjaku1031.pocketop.capability.DexWatch}: DeX 가 모니터를 가져가면 Pocketop 알림 하나.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.capability;
