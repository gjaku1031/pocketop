package io.github.gjaku1031.pocketop.camera;

import android.content.Context;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.util.Log;
import android.util.SizeF;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import java.util.ArrayList;
import java.util.List;

/**
 * 카메라 설정: 폰 화면 카메라 타일에서 고르는 카메라 열쇠({@link CameraList})와 가로·세로. 게스트에 보일 크기는 가로 1280x720, 세로 720x1280.
 * 카메라는 쓰는 중에도 바로 바뀌고 ({@code CameraSession.reselect}), 방향은 게스트가 다음에 장치를 열 때부터 쓰인다
 * (열 때마다 {@code open} 의 답으로 크기를 알린다).
 */
public final class CameraChoice {
    /** 카메라 열쇠 ({@link CameraList}: front·back·off·back:ultrawide·usb …) */
    public final String key;
    public final boolean portrait;

    private CameraChoice(String key, boolean portrait) { this.key = key; this.portrait = portrait; }

    /** 저장된 글에서. 모르는 글(손으로 고친 저장소)이면 기본값 */
    static CameraChoice of(String camera, String orientation) {
        return new CameraChoice(PocketopSettings.cameraKey(camera) ? camera : CameraList.FRONT, "portrait".equals(orientation));
    }

    /**
     * 설정({@link PocketopSettings#CAMERA_FACING}·{@link PocketopSettings#CAMERA_ORIENTATION})에서 읽는다
     *
     * @param c 아무 Context
     * @return 고른 카메라와 방향 (모르는 카메라 열쇠면 전면)
     */
    public static CameraChoice read(Context c) {
        PocketopSettings s = new PocketopSettings(c);
        return of(s.camera(), s.getString(PocketopSettings.CAMERA_ORIENTATION));
    }

    /** '끄기' 를 골랐다: 카메라를 열지 않고 검은 프레임 */
    boolean off() { return CameraList.OFF.equals(key); }

    /** 게스트에 보일 가로 */
    int width() { return portrait ? 720 : 1280; }
    /** 게스트에 보일 세로 */
    int height() { return portrait ? 1280 : 720; }

    /**
     * 게스트에 보일 크기 글 '가로×세로' (폰 화면 카메라 페이지의 가로·세로 타일 부제)
     *
     * @param portrait 세로면 참
     * @return "720×1280" 또는 "1280×720"
     */
    public static String size(boolean portrait) {
        CameraChoice c = new CameraChoice(CameraList.FRONT, portrait);
        return c.width() + "×" + c.height();
    }

    /**
     * 지금 열 수 있는 카메라 목록 (맨 끝 '끄기'). 폰 화면 카메라 타일·디버그·{@code CameraSession}
     *
     * @param c 아무 Context
     * @return 고를 목록 (카메라를 읽지 못하면 '끄기' 만)
     */
    public static List<CameraList.Entry> entries(Context c) {
        CameraManager cm = c.getSystemService(CameraManager.class);
        List<CameraList.Cam> cams = new ArrayList<>();
        try {
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch;
                try { ch = cm.getCameraCharacteristics(id); } catch (CameraAccessException | IllegalArgumentException e) { continue; }   // 그새 뽑힘
                Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || !colorCamera(ch)) continue;
                cams.add(new CameraList.Cam(id, facing, focal35(ch)));
            }
        } catch (CameraAccessException e) {
            Log.w(CameraFeed.TAG, "카메라 목록", e);
        }
        return CameraList.list(cams);
    }

    /** 보통의 색 카메라인가 (깊이 전용·흑백 센서 등은 뺀다) */
    private static boolean colorCamera(CameraCharacteristics ch) {
        int[] caps = ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        if (caps == null) return true;
        for (int c : caps) if (c == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE) return true;
        return false;
    }

    /** 35mm 필름(36×24mm)의 대각선 길이 mm: 환산 초점거리 = 초점거리 × 이것 / 센서 대각선 */
    private static final double FULL_FRAME_DIAG_MM = 43.27;

    /** 35mm 환산 초점거리 (렌즈 이름을 가리려고). 모르면 0 */
    private static double focal35(CameraCharacteristics ch) {
        float[] f = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        SizeF s = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        if (f == null || f.length == 0 || s == null) return 0;
        double diag = Math.hypot(s.getWidth(), s.getHeight());
        return diag > 0 ? f[0] * FULL_FRAME_DIAG_MM / diag : 0;
    }
}
