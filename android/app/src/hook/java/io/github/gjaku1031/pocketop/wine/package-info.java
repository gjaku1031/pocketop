/**
 * 앱의 Wine 기능 가운데 폰 쪽 (ADR-0071). Wine 자체와 그 설정은 게스트의 감싸개 {@code /usr/local/bin/wine} 이 한다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.wine.WineOpenings}: 게스트가 둔 '여는 중' 파일 목록을 받아 무엇을 알리고 거둘지 정한다. 안드로이드 타입을 쓰지 않아 JVM 시험으로 본다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.wine.AndroidWineOpenings}: 폴더 {@code /run/pocketop/wine-opening}(앱 files/.wayland-rt/wine-opening)을 지켜보며 폰 알림으로 보인다.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.wine;
