package io.github.gjaku1031.pocketop.camera;

/**
 * 카메라 영상을 게스트 크기로 맞추는 셈 (#420). 순서: 원본에서 가운데를 자르고 → 시계 방향으로 돌리고 → 게스트 크기로 줄인다 (네이티브 pocketopcam.c).
 * 좌우는 뒤집지 않는다: 화상회의 쪽(Meet 등)이 내 미리보기를 스스로 뒤집는다.
 */
final class FrameGeometry {
    private FrameGeometry() {}

    /** 가로 설정에서 처음 보는 폰 방향: 세로에서 반시계로 90도 돌려 오른쪽 옆면이 위 (OrientationEventListener 의 270) */
    static final int LANDSCAPE_DEVICE_DEGREES = 270;

    /**
     * 가로 설정에서 폰이 어느 쪽으로 누웠는지 (90 = 왼쪽 옆면이 위, 270 = 오른쪽 옆면이 위). 방향은 타일에서 고르고, 180도 뒤집힘만 센서를 따른다
     * (#420 사용자 결정). 세로 가까이 세웠거나 모를 때(-1)는 앞의 값을 그대로 둔다
     */
    static int landscapeDevice(int orientation, int previous) {
        if (orientation >= 45 && orientation < 135) return 90;
        if (orientation >= 225 && orientation < 315) return 270;
        return previous;
    }

    /**
     * 영상을 바로 세우려고 시계 방향으로 돌릴 각 (0·90·180·270). 안드로이드 문서의 JPEG 방향 셈(CameraCharacteristics.SENSOR_ORIENTATION 설명).
     * deviceDegrees: 세로 0, 가로 {@link #landscapeDevice} 의 90·270
     */
    static int rotation(int sensorOrientation, boolean front, int deviceDegrees) {
        int r = front ? sensorOrientation - deviceDegrees : sensorOrientation + deviceDegrees;
        return ((r % 360) + 360) % 360;
    }

    /**
     * 게스트 프레임 outW×outH 안에 영상을 넣을 상자 {x, y, 가로, 세로} (모두 짝수). 장치를 연 뒤 가로·세로를 바꾸면 장치 크기는
     * 그대로 두고(게스트 앱이 정한 형식), 고른 방향(세로 9:16, 가로 16:9)의 영상을 가운데에 넣는다: 남는 양옆·위아래는 검정 (#420 사용자 결정).
     * 프레임과 방향이 같으면 프레임 전체
     */
    static int[] box(int outW, int outH, boolean portrait) {
        if (portrait == (outH > outW)) return new int[] {0, 0, outW, outH};
        int bw, bh;
        if (portrait) { bh = outH; bw = (int) ((long) outH * 9 / 16) & ~1; }
        else { bw = outW; bh = (int) ((long) outW * 9 / 16) & ~1; }
        return new int[] {((outW - bw) / 2) & ~1, ((outH - bh) / 2) & ~1, bw, bh};
    }

    /** 돌린 뒤 tw×th 가 되려면 원본(센서 방향)에서 필요한 {가로, 세로} */
    static int[] need(int rotation, int tw, int th) {
        return rotation % 180 == 0 ? new int[] {tw, th} : new int[] {th, tw};
    }

    /**
     * 찍을 크기: 필요한 크기를 덮는 것 가운데 가로세로비가 같은 것을 먼저, 그다음 작은 것.
     * 덮는 것이 없으면 가장 큰 것 (줄이는 대신 늘린다). sizes 는 {가로, 세로} 들
     */
    static int[] pickSize(int[][] sizes, int rotation, int tw, int th) {
        int[] n = need(rotation, tw, th);
        int[] best = null, largest = null;
        for (int[] s : sizes) {
            if (largest == null || (long) s[0] * s[1] > (long) largest[0] * largest[1]) largest = s;
            if (s[0] < n[0] || s[1] < n[1]) continue;
            if (best == null || better(s, best, n)) best = s;
        }
        return best != null ? best : largest;
    }

    private static boolean better(int[] a, int[] b, int[] n) {
        boolean sa = (long) a[0] * n[1] == (long) a[1] * n[0], sb = (long) b[0] * n[1] == (long) b[1] * n[0];
        if (sa != sb) return sa;
        return (long) a[0] * a[1] < (long) b[0] * b[1];
    }

    /**
     * 원본 sw×sh 에서 쓸 가운데 사각형 {x, y, 가로, 세로} (원본 좌표, 모두 짝수: 색차가 가로세로 반이라).
     * 돌린 뒤의 가로세로비가 tw:th 가 되게 남는 쪽을 자른다.
     */
    static int[] crop(int sw, int sh, int rotation, int tw, int th) {
        int[] n = need(rotation, tw, th);
        int cw = sw, ch = sh;
        if ((long) sw * n[1] > (long) sh * n[0]) cw = (int) ((long) sh * n[0] / n[1]);
        else ch = (int) ((long) sw * n[1] / n[0]);
        cw &= ~1;
        ch &= ~1;
        return new int[] {((sw - cw) / 2) & ~1, ((sh - ch) / 2) & ~1, cw, ch};
    }

    /**
     * 고를 AE 프레임 범위 {아래, 위}: 어두운 곳에서 밝기를 먼저 챙기려 [15, 30] (#420 사용자 결정). 없으면 위가 30 인 것 가운데 아래가 15 에 가까운 것,
     * 그것도 없으면 30 을 품는 것 가운데 폭이 좁은 것. 없으면 null
     */
    static int[] fpsRange(int[][] ranges) {
        int[] best = null;
        for (int[] r : ranges) if (r[1] == MAX_FPS && (best == null || Math.abs(r[0] - MIN_FPS) < Math.abs(best[0] - MIN_FPS))) best = r;
        if (best != null) return best;
        for (int[] r : ranges) if (r[0] <= MAX_FPS && r[1] >= MAX_FPS && (best == null || r[1] - r[0] < best[1] - best[0])) best = r;
        return best;
    }

    /** AE 프레임 범위 (#420): 밝은 곳 30, 어두운 곳은 15 까지 내려 노출을 늘린다 */
    static final int MIN_FPS = 15, MAX_FPS = 30;
}
