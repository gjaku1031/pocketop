/**
 * 게스트 우분투 (용어집: 게스트). proot 없이 게스트 ld.so 를 직접 실행한다 (docs/adr/0003).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.guest.LinuxRuntime}: 실행 인자·바인드·환경 변수, 가짜 렌더 노드.</li>
 * <li>{@link io.github.gjaku1031.pocketop.guest.GlibcPatch}: seccomp·SELinux 회피용 ld.so/libc 패치 (docs/adr/0004).</li>
 * <li>{@link io.github.gjaku1031.pocketop.backup.Backup}: Pocketop 백업 — 설정·앱 파일·우분투를 비밀번호로 암호화한 파일 하나로 내보내기·가져오기.
 * 이름 규칙 {@link io.github.gjaku1031.pocketop.backup.BackupEntries}, 설정 {@link io.github.gjaku1031.pocketop.backup.BackupPrefs}, 암호화 {@link io.github.gjaku1031.pocketop.backup.BackupCipher}.</li>
 * <li>설치 (docs/adr/0024): {@link io.github.gjaku1031.pocketop.guest.GuestInstall} 이 1단계(공식 base)·2단계(데스크탑 팩)를 돌린다.
 *     받는 것의 고정값 {@link io.github.gjaku1031.pocketop.guest.GuestManifest}, 받기 {@link io.github.gjaku1031.pocketop.guest.Fetch}, 풀기 {@link io.github.gjaku1031.pocketop.guest.TarExtract}
 *     (+ 팩 규칙 {@link io.github.gjaku1031.pocketop.guest.DesktopPack}), 어디까지 됐는지 {@link io.github.gjaku1031.pocketop.guest.GuestState}.
 *     이미 깔린 우분투의 드라이버·KWin·Wine 을 이 판에 맞추는 일은 {@link io.github.gjaku1031.pocketop.guest.AfterInstall} 하나씩.</li>
 * <li>{@link io.github.gjaku1031.pocketop.guest.GuestFiles}: APK 에 든 게스트 파일(훅·스크립트)을 rootfs 에 맞춘다.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.guest;
