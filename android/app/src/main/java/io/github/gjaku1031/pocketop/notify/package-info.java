/**
 * 폰 알림 하나 띄우기: 게스트 명령 {@code pocketop notify <제목> [글] [--group 이름] [--icon 그림] [--tap 명령]} 의 기능 쪽 (결정 111, ADR-0070).
 * 앱은 누가 부르는지 모른다. 어떤 앱의 알림을 폰으로 보낼지는 쓰는 사람의 스크립트가 정한다.
 * <pre>
 * command.NotifyCommands (선언·인자) ─▶ Notifier (글 다듬기·쏟아짐 막기) ─┬▶ Notifier.Phone ─▶ AndroidPhoneNotify (안드로이드 알림 채널)
 *                                                                         └▶ SideAlerts (폰 화면 오른쪽 칸의 알림 목록, 메모리에만)
 * </pre>
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.notify.Notifier}: 받은 글을 다듬고 {@link io.github.gjaku1031.pocketop.notify.NotifyFlood} 에 물어 띄울지·묶을지·거절할지 정한다. 안드로이드 API 를 쓰지 않는다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.notify.Picture}: 보낸 쪽이 붙인 그림의 한도와 크기 맞추기. 그림은 내용으로만 온다: 우분투 쪽 {@code pocketop} 이 읽고, 앱은 경로를 받지 않는다.</li>
 * <li>누르면 돌릴 명령({@code --tap})은 즐겨찾기의 명령 타일과 같은 길({@code favourite.AndroidFavouritePort#command})로 우분투의 사용자가 돌린다. 서버에서 온 것은 받지 않는다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.notify.NotifyFlood}: 짧은 시간에 너무 많이 오면 한 줄로 묶고, 그래도 넘치면 거절한다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.notify.AndroidPhoneNotify}: 안드로이드 알림. 채널 'pocketop-notify' 라 폰의 설정 › 알림에서 이것만 끌 수 있다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.notify.SideAlerts}: 폰 화면 오른쪽 칸의 줄. 쏟아짐 막기를 지난 것(띄우거나 묶은 것)이 들어간다. 폰의 알림 채널을 꺼 두어도 쌓이고, 거절한 것은 넣지 않는다.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.notify;
