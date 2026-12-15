/**
 * 확장을 다루는 앱의 일: 묶음을 읽고 검사하고, 함께 깔 것을 고르고, 사람에게 확인받고, 게스트의 엔진을 부르고 (#34·#36, ADR-0041),
 * 깔린 확장의 저절로 도는 프로그램을 띄우고 지켜보고 내린다 (#36, ADR-0046).
 * 우분투 안에서 깔고 올리고 지우는 일은 엔진({@code /usr/local/lib/pocketop/ext_engine.py})이 한다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Extensions}: 깔고 올리고 지우는 차례. 화면은 {@code MarketDesk} 를 거쳐 부른다. 폰의 것은 {@link io.github.gjaku1031.pocketop.extension.AndroidExtensionPort}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.MarketDesk}: 마켓과 설치 가이드가 시킨 일 (#38, ADR-0053). 무엇을 보이고 무엇을 할 수 있는지는 {@link io.github.gjaku1031.pocketop.extension.Market}.</li>
 * <li>{@code RepositoryLook}: 개발자 옵션에서 넣은 주소의 저장소에서 확장을 찾아 커뮤니티 목록의 항목과 같은 꼴로 만든다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.CatalogOffers} → {@link io.github.gjaku1031.pocketop.extension.Offer}: 목록(catalog)에서 고른 것과 그 의존. 받은 것의 해시가 목록과 같을 때만 출처를 준다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.BundleArchive} → {@link io.github.gjaku1031.pocketop.extension.Bundle}: 묶음을 풀고 검사하고 해시를 낸다. 묶음을 푸는 곳은 여기뿐이다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.ManifestReader}: {@link io.github.gjaku1031.pocketop.extension.StrictJson}
 *     → {@link io.github.gjaku1031.pocketop.extension.ManifestSchema} → {@link io.github.gjaku1031.pocketop.extension.ManifestRules} 의 세 겹 검사.
 *     {@code tools/ci/ext-manifest-check.py} 와 같은 답을 낸다 (같은 예제로 시험한다).</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Fit}: 이 폰에 깔 수 있는지.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Dependencies}: 함께 깔거나 올릴 것과 그 차례. 순환과 충돌은 여기서 거절한다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Consent}: manifest 에서 확인창의 줄을 만든다. 남이 쓴 글은 {@link io.github.gjaku1031.pocketop.extension.UntrustedText} 를 거친다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.GuestEngine} → {@link io.github.gjaku1031.pocketop.extension.EngineText}: 엔진을 부르고, 답을 사람에게 보일 글로.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Records}: 엔진의 기록을 읽는다. 무엇이 깔렸는지 묻는 곳은 모두 이것을 본다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Services}: 기록에서 떠 있어야 할 프로그램을 정해 띄우고, 죽으면 다시 띄우고, 확장을 바꾸는 동안 내려 둔다.
 *     폰의 것은 {@link io.github.gjaku1031.pocketop.extension.AndroidServicesPort}, 내릴 프로세스를 찾는 것은 {@link io.github.gjaku1031.pocketop.extension.MarkedProcesses}.</li>
 * </ul>
 * 규칙의 뜻은 docs/extension-spec.md.
 */
package io.github.gjaku1031.pocketop.extension;
