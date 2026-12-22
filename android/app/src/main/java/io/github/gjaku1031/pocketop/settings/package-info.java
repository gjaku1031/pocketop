/**
 * 설정 항목 정의({@link io.github.gjaku1031.pocketop.settings.PocketopSettings})와 설정 파일({@link io.github.gjaku1031.pocketop.settings.SettingsFile}).
 * 여기는 다른 기능을 부르지 않는다: 저장한 글의 뜻을 아는 것은 그 기능이고, 가져온 값을 가리는 일은 {@link io.github.gjaku1031.pocketop.backup.ImportRule} 이 한다.
 * 값은 설정 화면과 명령줄이 같은 명령({@code pocketop settings set})으로 바꾼다 (ADR-0035).
 */
package io.github.gjaku1031.pocketop.settings;
