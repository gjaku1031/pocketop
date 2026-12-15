package io.github.gjaku1031.pocketop.camera;

import java.nio.ByteBuffer;

/** 카메라 프레임을 게스트 형식(I420)으로 바꿔 소켓에 쓰는 네이티브 (cpp/pocketopcam.c, #420) */
final class FrameSender {
    static { System.loadLibrary("pocketopcam"); }

    private FrameSender() {}

    /** 프레임 머리 크기 (훅 hook/camera.c 의 struct dcam_head: 표시·가로·세로·크기) */
    static final int HEAD = 16;

    /** 머리 + I420 을 담을 버퍼 크기 */
    static int bufferSize(int w, int h) { return HEAD + w * h * 3 / 2; }

    /**
     * YUV_420_888 세 평면에서 crop 사각형을 잘라 rotation 만큼 시계 방향으로 돌리고 outW×outH 프레임 안 상자(box)에 맞춰(가까운 점)
     * out 에 머리와 함께 쓰고, 소켓 fd 로 보낸다. 상자가 프레임보다 작으면 남는 곳은 검정 ({@link FrameGeometry#box}). 0 이면 보냄, 음수면 -errno (게스트가 끊음 등). 평면은 direct ByteBuffer 여야 한다
     */
    static native int send(ByteBuffer y, ByteBuffer u, ByteBuffer v, int yStride, int uvStride, int uvPixelStride,
                           int cropX, int cropY, int cropW, int cropH, int rotation,
                           ByteBuffer out, int outW, int outH, int boxX, int boxY, int boxW, int boxH, int fd);

    /** 이미 채운 버퍼 앞 len 바이트를 그대로 보낸다 (막혔을 때의 검은 프레임). 0 이면 보냄, 음수면 -errno */
    static native int sendRaw(ByteBuffer buf, int len, int fd);
}
