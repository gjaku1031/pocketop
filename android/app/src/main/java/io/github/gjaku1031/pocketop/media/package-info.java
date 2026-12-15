/**
 * 폰 카메라·마이크를 게스트에 내는 일의 공용 부분과 마이크 (#420). 메인 프로세스에서만 쓴다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.media.MediaInUse}: 지금 카메라·마이크를 쓰는지·골라서 껐는지·막혔는지. 폰 화면 머리줄이 읽는다. 안드로이드 클래스 없음.</li>
 * <li>{@link io.github.gjaku1031.pocketop.media.MediaPermission}: CAMERA·RECORD_AUDIO 런타임 권한을 폰 화면에 묻는다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.media.Mic}·{@code MicIn}·{@code MicWatch}·{@code MicDemand}: 폰 마이크 → 게스트 'Pocketop 마이크'.</li>
 * <li>{@link io.github.gjaku1031.pocketop.media.MicChoice}: 마이크 고르기 (장치 목록·기억·대신 씀). 안드로이드 클래스 없음.</li>
 * </ul>
 * 카메라는 {@code camera} 패키지.
 */
package io.github.gjaku1031.pocketop.media;
