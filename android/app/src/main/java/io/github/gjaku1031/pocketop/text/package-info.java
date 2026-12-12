/**
 * 사용자에게 보이는 글 (#10, 결정 4): 영어는 {@code res/values/strings.xml}(기본), 한국어는 {@code res/values-ko/strings.xml}.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.text.Texts}: Java 에서 그 글을 꺼내는 한 곳. Context 없이 부르고, 단위 시험에서는 같은 XML 을 읽는다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.text.GuestLanguage}: 앱이 고른 언어를 우분투의 {@code LANG}·{@code LANGUAGE} 로.</li>
 * </ul>
 * 새 한글 리터럴은 CI 가 막는다 (tools/ci/hangul-check.py). 로그 글은 한국어 그대로 둔다.
 */
package io.github.gjaku1031.pocketop.text;
