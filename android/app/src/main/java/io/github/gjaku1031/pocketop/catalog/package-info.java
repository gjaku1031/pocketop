/**
 * 확장 목록 (#37, docs/adr/0042, 규격은 docs/extension-spec.md 2장): 마켓이 보일 공식·커뮤니티 목록을 받아 확인하고, 고른 확장의 묶음을 받는다.
 * 깔고 지우는 일은 게스트의 엔진과 설치 쪽(#34), 화면은 마켓(#38)이 한다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.catalog.Catalog}: 받기 → 서명 확인 → 캐시 바꾸기의 규칙. 확인되지 않은 공식 목록은 쓰지 않고 마지막 것을 지킨다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.catalog.Minisign}·{@link io.github.gjaku1031.pocketop.catalog.IndexKeys}: 서명 확인과 앱에 박은 공개키.</li>
 * <li>{@link io.github.gjaku1031.pocketop.catalog.ExtensionList}·{@link io.github.gjaku1031.pocketop.catalog.ExtensionEntry}: 목록의 꼴.</li>
 * <li>{@link io.github.gjaku1031.pocketop.catalog.BundleFetch}: 목록의 커밋에서 묶음을 받아 묶음 해시를 견준다. 다르면 아무것도 남기지 않는다.</li>
 * <li>바깥 일: {@link io.github.gjaku1031.pocketop.catalog.CatalogSource} (GitHub).</li>
 * </ul>
 * 안드로이드 API 는 {@code android.util.Log} 만 쓴다 ({@link io.github.gjaku1031.pocketop.catalog.Catalogs} 만 Context 를 안다): 단위 시험이 그대로 돈다.
 */
package io.github.gjaku1031.pocketop.catalog;
