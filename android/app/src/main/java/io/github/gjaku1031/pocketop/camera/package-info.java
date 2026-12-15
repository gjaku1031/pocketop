/**
 * 폰 카메라를 게스트의 웹캠으로 (#420). 게스트 훅의 가짜 V4L2 장치 {@code /dev/video0}(tools/hook-build/patches/pocketop-420-camera.patch)이
 * 프레임을 받아 가는 곳이다.
 * <ul>
 * <li>{@link io.github.gjaku1031.pocketop.camera.CameraFeed}: 파일 소켓 {@code /run/pocketop/camera.sock}(앱 files/.wayland-rt). 게스트가 스트림을 켜면(STREAMON) 카메라를 열고, 끄거나 닫으면 닫는다. 상태는 디버그 {@code gui "camera status"}.</li>
 * <li>{@link io.github.gjaku1031.pocketop.camera.CameraSession}: Camera2 로 찍어 {@link io.github.gjaku1031.pocketop.camera.FrameSender}(네이티브 pocketopcam)로 돌리고·잘라 보낸다.</li>
 * <li>{@link io.github.gjaku1031.pocketop.camera.CameraChoice}: 설정(전면·후면, 가로·세로)과 게스트에 보일 크기.</li>
 * <li>{@link io.github.gjaku1031.pocketop.camera.FrameGeometry}: 돌릴 각·찍을 크기·자를 곳. 안드로이드 타입을 쓰지 않아 JVM 시험으로 본다.</li>
 * </ul>
 */
package io.github.gjaku1031.pocketop.camera;
