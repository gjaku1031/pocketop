/**
 * 확장을 깔기 전에 앱이 하는 일 (#34, ADR-0041): 묶음을 읽고 검사하고, 사람에게 확인받고, 게스트의 엔진을 부른다.
 * 우분투 안에서 까는 일은 엔진({@code /usr/local/lib/deck/ext_engine.py})이 한다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Extensions}: 차례. 밖에서 부르는 것은 이것 하나다. 폰의 것은 {@link io.github.gjaku1031.pocketop.extension.AndroidExtensionPort}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.BundleArchive} → {@link io.github.gjaku1031.pocketop.extension.Bundle}: 묶음을 풀고 검사하고 해시를 낸다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.ManifestReader}: {@link io.github.gjaku1031.pocketop.extension.StrictJson}
 *     → {@link io.github.gjaku1031.pocketop.extension.ManifestSchema} → {@link io.github.gjaku1031.pocketop.extension.ManifestRules} 의 세 겹 검사.
 *     {@code tools/ci/ext-manifest-check.py} 와 같은 답을 낸다 (같은 예제로 시험한다).</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Fit}: 이 폰에 깔 수 있는지.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.Consent}: manifest 에서 확인창의 줄을 만든다. 남이 쓴 글은 {@link io.github.gjaku1031.pocketop.extension.UntrustedText} 를 거친다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.extension.GuestEngine} → {@link io.github.gjaku1031.pocketop.extension.EngineText}: 엔진을 부르고, 답을 사람에게 보일 글로.</li>
 * </ul>
 * 규칙의 뜻은 docs/extension-spec.md.
 */
package io.github.gjaku1031.pocketop.extension;
