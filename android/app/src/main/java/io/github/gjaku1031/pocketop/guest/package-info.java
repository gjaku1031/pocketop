/**
 * 게스트 우분투 (용어집: 게스트). 앱의 다른 곳은 아래의 이음새만 알고, 구현은 앱이 뜰 때 꽂는다 (docs/avf/DESIGN.md).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.guest.Guest}: 우분투의 프로그램을 띄우는 것. 띄울 것은 {@link io.github.gjaku1031.pocketop.guest.GuestCommand}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.guest.UbuntuSetup}: 까는 것. 어디까지 됐는지는 {@link io.github.gjaku1031.pocketop.guest.GuestState}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.backup.Backup}: Pocketop 백업 — 설정·앱 파일·우분투를 비밀번호로 암호화한 파일 하나로 내보내기·가져오기.
 * 이름 규칙 {@link io.github.gjaku1031.pocketop.backup.BackupEntries}, 설정 {@link io.github.gjaku1031.pocketop.backup.BackupPrefs}, 암호화 {@link io.github.gjaku1031.pocketop.backup.BackupCipher}.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.guest;
