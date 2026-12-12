/**
 * 웹 여는 길 (#139, #355): 모니터의 웹은 게스트 Ubuntu 데스크탑의 기본 브라우저다 (ADR-0031 결정 4). 새로 깔면 Firefox 고, 이름에 남은 Chrome 은 예전 것이다 (#25).
 * 여기는 주소가 브라우저까지 가는 길만 둔다. 띄우기·앞으로 가져오기는 {@code gui.GuiService}(deck-browser·deck-toggle front).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.web.GuestOpen}: 폰 게스트의 xdg-open·BROWSER 가 붙는 abstract 소켓 {@code @pocketop-open}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.web.ChromeOpen}: 받은 주소를 브라우저 새 탭에 열고 모니터를 데스크탑으로 (화면 쪽은 좁은 port).</li>
 * <li>{@link io.github.gjaku1031.pocketop.web.WebUrls}: 브라우저에 넘길 수 있는 주소, 로그 꼴. 안드로이드 타입을 쓰지 않는다.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.web;
