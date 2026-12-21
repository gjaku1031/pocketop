/**
 * 우분투에서 폰 파일 쓰기 (ADR-0078): 폰의 다운로드·사진·문서를 우분투의 {@code /sdcard} 로 보이는 스위치.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch}: 켜기·끄기·권한이 거둬졌을 때의 판단. 안드로이드 클래스 없음.</li>
 * <li>{@link io.github.gjaku1031.pocketop.phonefiles.PhoneFiles}: 저장된 값, 안드로이드의 저장소 권한과 그 권한 창.</li>
 * <li>{@link io.github.gjaku1031.pocketop.phonefiles.PhoneStorage}: 명령이 받은 폰 경로를 스위치가 꺼져 있을 때 어떻게 여는지.</li>
 * </ul>
 * 묶는 일은 {@code guest.PhoneBind}, 파일 관리자의 옆 목록은 게스트의 {@code pocketop-phone-place.py}.
 */
package io.github.gjaku1031.pocketop.phonefiles;
