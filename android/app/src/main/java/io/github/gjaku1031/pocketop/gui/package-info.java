/**
 * 모니터의 우분투 GUI: 데스크탑 타일 (브라우저 타일은 없앰, 브라우저는 데스크탑 안에서).
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.gui.GuiService}: :wayland 프로세스. Pocketop 컴포지터(DroidDeck libdroiddeckwayland) 실행·설정, 게스트 앱·pulseaudio 실행, pocketop-ime 연결.</li>
 * <li>{@link io.github.gjaku1031.pocketop.gui.GuiClient}: 메인 프로세스 쪽 Binder 클라이언트 (Surface, 입력, 한글 글자).</li>
 * <li>{@link io.github.gjaku1031.pocketop.gui.GuiLink}: 그 연결이 쥐는 것 — 원하는 상태(소리·Surface·박자)는 연결될 때마다 다시 보내고, 일회성 명령은 연결될 때까지 줄 세움 (F-14). 안드로이드 클래스 없음.</li>
 * <li>{@link io.github.gjaku1031.pocketop.gui.DesktopStub}·{@link io.github.gjaku1031.pocketop.gui.MainReports}: 데스크탑 서비스 쪽의 같은 연결 — 받은 Parcel 을 풀기와 메인에 보내기. 판이 달라도 하나다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.gui.CompositorHold}: 메인이 죽었다 서비스만 되살아난 동안 컴포지터를 묶어 둔다 (F-150).</li>
 * <li>{@link io.github.gjaku1031.pocketop.gui.DesktopOwner}: 데스크탑을 띄우고 지키는 스레드 하나. 안드로이드 화면·게스트 없이 시험한다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.gui.AudioOut}: 게스트 소리 파이프 → AudioTrack.</li>
 * </ul>
 * 게스트에 깔리는 스크립트 원본은 저장소 guest/assets/linux/.
 */
package io.github.gjaku1031.pocketop.gui;
