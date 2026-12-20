/**
 * Pocketop 알림 (#16, ADR-0034): 사람의 답이 필요한 일을 앱 안에서 묻는다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.notice.Notices}: 기다리는 요청의 줄과 지난 알림. 허용은 여기의 {@code allow} 한 길뿐이다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.notice.NoticePhone}: 명령 코어(명령줄·adb·디버그 인텐트)가 묻는 길.</li>
 * <li>{@link io.github.gjaku1031.pocketop.notice.SystemNotice}: 앱이 보이지 않을 때의 시스템 알림. 버튼도 답장 칸도 없다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.screen.notice.PhoneModal}: 폰 모달. {@link io.github.gjaku1031.pocketop.notice.AndroidUnlock}: 생체 확인.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.notice;
