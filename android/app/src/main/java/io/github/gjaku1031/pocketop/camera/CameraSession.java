package io.github.gjaku1031.pocketop.camera;

import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.OrientationEventListener;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.media.BlockReasons;
import io.github.gjaku1031.pocketop.media.MediaPermission;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * 게스트 장치 하나가 스트림을 켠 동안의 카메라: Camera2 로 YUV 를 찍어 프레임마다 {@link FrameSender} 로 게스트 소켓에 보낸다.
 * 카메라 콜백·보내기·닫기는 한 스레드(pocketop-camera)에서 돈다: 닫기도 그 스레드에서 해서 보내는 중에 fd 가 닫히지 않게 한다.
 * <ul>
 * <li>막힘(다른 앱이 카메라를 가져감·카메라 오류·카메라 없음): 검은 프레임을 30fps 로 이어 보내 회의를 끊지 않고, 카메라가 다시 비면
 *     ({@link CameraManager.AvailabilityCallback}) 저절로 다시 연다 (사용자 결정).</li>
 * <li>게스트가 받지 못하는 동안의 장은 버리고, 끊기거나 오래 멎으면({@link FramePipe}) {@code onGone} 으로 알린다.</li>
 * <li>가로 설정이면 폰의 180도 뒤집힘만 센서({@link OrientationEventListener})를 따라 돌림을 바꾼다. USB 카메라는 폰 방향과 상관없다.</li>
 * <li>가로·세로를 바꾸면 쓰는 중에도 바로 (사용자 결정): 장치 크기(게스트 앱이 연 형식)는 그대로 두고, 고른 방향의 영상을 그 프레임
 *     가운데에 넣고 남는 곳은 검정 ({@link FrameGeometry#box}). 장치와 방향이 같아지면 다시 꽉 채운다.</li>
 * <li>카메라 고르기 (사용자 12-06, {@link CameraList}): 고른 것이 바뀌면({@link #reselect}) 쓰는 중에도 바로 바꾼다. 크기는 그대로다.
 *     '끄기' 면 카메라를 닫고 검은 프레임을 보낸다 (초록 점 없음, 머리줄 '카메라 꺼짐 · chrome'). 고른 카메라가 빠지면 전면으로 쓰고
 *     머리줄에 알리며, 카메라가 붙고 빠질 때마다({@link CameraManager.AvailabilityCallback}) 다시 셈해 돌아온다.</li>
 * <li>'사용 중'·막힘·대신 씀은 이 세션이 {@link MediaInUse} 에 적는다. 끝낼 때 지우는 것은 {@code CameraFeed}.</li>
 * </ul>
 */
final class CameraSession {
    static final String TAG = CameraFeed.TAG;
    /** 막혔을 때 검은 프레임 사이 (30fps) */
    static final long BLACK_MS = 1000 / FrameGeometry.MAX_FPS;

    private final Context app;
    /** 고른 방향 (카메라 스레드에서 바꾼다. 상태 한 줄은 다른 스레드에서 읽는다) */
    private volatile boolean portrait;
    private final int outW, outH, fd;
    /** 프레임 안 영상 상자 {x, y, 가로, 세로} ({@link FrameGeometry#box}) */
    private volatile int[] box;
    /** 게스트에서 연 프로그램 (머리줄) */
    private final String prog;
    private final FramePipe pipe;
    /** 보통 영상의 색 범위(16~235)로 보낼까. 아니면 카메라가 준 full range 그대로 */
    private final boolean limited;
    private final Runnable onGone;
    private final HandlerThread thread = new HandlerThread("pocketop-camera");
    private final OrientationEventListener orientation;
    private volatile int landscapeDevice = FrameGeometry.LANDSCAPE_DEVICE_DEGREES;
    private Handler handler;
    private CameraManager cm;
    /** 지금 쓰는 카메라 (끄기·막힘이면 그 전 것 또는 null) */
    private CameraList.Entry cur;
    private String id;
    private boolean front, external;
    /** '끄기' 를 골랐다: 카메라를 열지 않고 검은 프레임 */
    private boolean off;
    private boolean fallback, blackRunning;
    /**
     * 카메라를 열었는데 아직 진짜 프레임이 오지 않았다 (처음 열 때·바꿀 때·막힘이 풀려 다시 열 때). 그동안도 검은 프레임을 보낸다:
     * 프레임이 {@code DCAM_WAIT_S}(5초) 없으면 게스트 훅이 끊긴 것으로 보고 EIO 를 낸다 (리뷰 지적)
     */
    private boolean waitingFirst;
    /** 고른 카메라에 권한이 없어 폰에 물었다. 거절하면 같은 카메라를 두고 다시 묻지 않는다 */
    private boolean asked;
    /** 진짜 프레임 수 (첫 프레임 시간을 재려고) */
    private int realFrames;
    private int sensor;
    private int[] crop, size, fps;
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader reader;
    private ByteBuffer out, black;
    private boolean closed, gone, availabilityOn;
    /** 막힌 까닭. null 이면 카메라가 찍는 중이거나 여는 중 */
    private volatile ShownText blocked;
    // 측정 (완료 조건: 첫 프레임 2초 안, 30fps 유지, 변환 CPU)
    private long openedAt, firstAt, lastAt, convertNanos, maxGapMs;
    private volatile int frames, blackFrames, dropped;

    CameraSession(Context app, boolean portrait, int outW, int outH, int fd, FramePipe pipe, boolean limited, String prog, Runnable onGone) {
        this.pipe = pipe;
        this.limited = limited;
        this.app = app; this.portrait = portrait; this.box = FrameGeometry.box(outW, outH, portrait);
        this.outW = outW; this.outH = outH; this.fd = fd; this.prog = prog; this.onGone = onGone;
        orientation = new OrientationEventListener(app) {
            @Override public void onOrientationChanged(int o) { landscapeDevice = FrameGeometry.landscapeDevice(o, landscapeDevice); }
        };
    }

    void start() {
        thread.start();
        handler = new Handler(thread.getLooper());
        out = ByteBuffer.allocateDirect(FrameSender.bufferSize(outW, outH));
        black = blackFrame(outW, outH, limited);
        if (!portrait && orientation.canDetectOrientation()) orientation.enable();
        handler.post(() -> {
            cm = app.getSystemService(CameraManager.class);
            // 카메라가 붙고 빠질 때·다른 앱이 놓을 때 (이 스레드에서 온다)
            cm.registerAvailabilityCallback(availability, handler);
            availabilityOn = true;
            select();
        });
    }

    /** 고른 카메라가 바뀌었다 (폰 타일·명령·디버그): 쓰는 중에도 바로 바꾼다 */
    void reselect() {
        Handler hd = handler;
        if (hd != null) hd.post(this::select);
    }

    /**
     * 고른 것과 붙은 카메라로 지금 쓸 것을 셈해, 달라졌으면 바꾼다 (카메라 스레드). 같으면 아무 일 없다:
     * 카메라가 붙고 빠질 때마다 불려도(우리가 열어 생긴 알림 포함) 찍는 것을 끊지 않는다
     */
    private void select() {
        if (closed || gone) return;
        CameraChoice choice = CameraChoice.read(app);
        if (choice.portrait != portrait) reorient(choice.portrait);
        CameraList.Pick p = CameraList.resolve(choice.key, CameraChoice.entries(app));
        if (p.fallback != fallback) {
            fallback = p.fallback;
            Log.i(TAG, fallback ? "고른 카메라가 없음: 전면으로" : "고른 카메라로 돌아감");
            MediaInUse.note(MediaInUse.Kind.CAMERA, fallback ? CameraList.FALLBACK_NOTE : null);
        }
        if (p.off) {
            if (off) return;
            Log.i(TAG, "끄기를 고름: 카메라를 닫고 검은 프레임");
            closeCamera();
            off = true;
            clearBlocked();
            MediaInUse.muted(MediaInUse.Kind.CAMERA, prog);
            startBlack();
            return;
        }
        String want = p.id();
        // 그대로: 찍는 중·여는 중·막혀서 그 카메라가 비기를 기다리는 중 (막힘은 lostCamera·block 이 맡는다)
        if (!off && want != null && want.equals(id)) return;
        if (!off && want == null && id == null && blocked != null) return;
        closeCamera();
        off = false;
        clearBlocked();
        if (want == null) { id = null; block(BlockReasons.Grade.DEVICE, ShownText.of(R.string.block_camera_missing)); return; }
        cur = p.entry;
        id = want;
        front = cur.front();
        external = cur.external();
        asked = false;
        // 끄기에서 켜기로 바뀌면 포그라운드 서비스를 다시 건다 (화면이 꺼져 있어도 카메라를 쓰게, CameraFeed.on 과 같은 길)
        io.github.gjaku1031.pocketop.media.MediaHost.opening(app);
        MediaInUse.set(MediaInUse.Kind.CAMERA, true, prog);
        openCamera();
    }

    /**
     * 가로·세로가 바뀌었다 (카메라 스레드): 상자·돌림을 새로 셈하고, 찍는 중이면 카메라를 다시 열어 찍을 크기·자를 곳을 맞춘다
     * (끄기·막힘이면 검은 프레임 그대로, 다음에 열 때 새 값을 쓴다)
     */
    private void reorient(boolean p) {
        portrait = p;
        box = FrameGeometry.box(outW, outH, p);
        if (p) orientation.disable();
        else if (orientation.canDetectOrientation()) orientation.enable();
        Log.i(TAG, (p ? "세로" : "가로") + "로 바꿈: 장치 " + outW + "x" + outH + " 그대로, 영상 " + box[2] + "x" + box[3]
                + (box[2] == outW && box[3] == outH ? "" : " 가운데 (남는 곳 검정)"));
        if (!off && blocked == null && id != null) {
            closeCamera();
            openCamera();
        }
    }

    private void clearBlocked() {
        if (blocked == null) return;
        blocked = null;
        MediaInUse.unblock(BlockReasons.Source.CAMERA_SESSION);
    }

    private void startBlack() {
        if (blackRunning) return;
        blackRunning = true;
        handler.post(blackTick);
    }

    /**
     * 머리 + 검은 I420 (밝기 0, 색차 128). Camera2 의 YUV 는 full range(JFIF)라 검정이 0 이다: 게스트 장치도 full range 로 알린다
     * (훅 camera.c 의 dcam_fill_pix)
     */
    private static ByteBuffer blackFrame(int w, int h, boolean limited) {
        ByteBuffer b = ByteBuffer.allocateDirect(FrameSender.bufferSize(w, h)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.putInt(CameraProtocol.MAGIC).putInt(w).putInt(h).putInt(w * h * 3 / 2);
        for (int i = 0; i < w * h; i++) b.put((byte) (limited ? 16 : 0));
        for (int i = 0; i < w * h / 2; i++) b.put((byte) 128);
        return b;
    }

    // 권한은 부르는 쪽(CameraFeed)이 MediaPermission.granted 로 먼저 보고, 그 사이 거둬지면 아래 SecurityException 을 막힘으로 받는다
    @android.annotation.SuppressLint("MissingPermission")
    private void openCamera() {
        if (closed || off || id == null) return;
        if (!MediaPermission.granted(app, MediaInUse.Kind.CAMERA)) {
            // 끄기에서 카메라로 바꿨거나 권한이 없는 채 시작했다: 카메라를 열지 않고 검은 프레임을 이어 보내며 폰에 권한 창
            // (답이 오면 CameraFeed 가 retry)
            block(BlockReasons.Grade.PERMISSION, BlockReasons.permission(MediaInUse.Kind.CAMERA));
            if (!asked) MediaPermission.request(app);
            asked = true;
            return;
        }
        openedAt = SystemClock.elapsedRealtime();
        waitingFirst = true;
        startBlack();
        final String opening = id;
        try {
            if (!prepare()) return;
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    if (closed || off || !opening.equals(id)) { d.close(); return; }   // 그새 다른 카메라·끄기를 고름
                    device = d;
                    startSession();
                }
                @Override public void onDisconnected(CameraDevice d) {
                    d.close();
                    if (!lostOurs(device, d, !closed && !off && opening.equals(id))) return;
                    device = null;
                    lostCamera(BlockReasons.Grade.DEVICE, ShownText.of(R.string.block_camera_taken));   // 끊김: 열지 못함 등급
                }
                @Override public void onError(CameraDevice d, int error) {
                    d.close();
                    if (off || !d.getId().equals(id)) return;   // 그새 바꾼 앞 카메라의 오류
                    device = null;
                    boolean busy = error == ERROR_CAMERA_IN_USE || error == ERROR_MAX_CAMERAS_IN_USE;
                    lostCamera(busy ? BlockReasons.Grade.BUSY : BlockReasons.Grade.DEVICE, busy ? ShownText.of(R.string.block_camera_busy)
                            : error == ERROR_CAMERA_DISABLED ? ShownText.of(R.string.block_camera_policy) : ShownText.of(R.string.block_camera_error, error));
                }
            }, handler);
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "카메라를 열지 못함", e);
            block(BlockReasons.Grade.DEVICE, ShownText.of(R.string.block_camera_open));
        }
    }

    /**
     * 끊김 소식이 지금 카메라의 것인가. 안드로이드는 여는 중에 카메라가 빠지면 열림을 알리지 않고 바로 끊김을 알린다: 그때는 쥔 것이 없어도
     * 우리 카메라다. 지나치면 검은 프레임만 이어지고 다시 열지 않는다.
     *
     * @param device 지금 쥔 카메라. 아직 열리지 않았으면 null
     * @param gone   끊긴 카메라
     * @param wanted 끊긴 것을 열 때 고른 카메라를 아직 쓰려는가
     * @return 우리 카메라를 잃었으면 true, 앞서 바꾼 카메라의 늦은 소식이면 false
     */
    static boolean lostOurs(Object device, Object gone, boolean wanted) { return device == null ? wanted : device == gone; }

    /**
     * 카메라를 잃었다 (빠짐·다른 앱·오류): 고른 카메라가 빠진 것이면 다시 셈해 전면으로, 아니면 막힘 (그 카메라가 비면 다시 연다)
     */
    private void lostCamera(BlockReasons.Grade grade, ShownText why) {
        String before = id;
        closeCamera();
        select();
        if (!closed && !off && java.util.Objects.equals(before, id) && device == null && blocked == null) block(grade, why);
    }

    /** 고른 카메라({@link #id})의 찍을 크기·자를 곳·AE 범위. 쓸 수 없으면 막힘 */
    private boolean prepare() throws CameraAccessException {
        CameraCharacteristics ch = cm.getCameraCharacteristics(id);
        Integer so = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
        sensor = so == null ? 0 : so;
        int rot = rotation();
        StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = map == null ? null : map.getOutputSizes(ImageFormat.YUV_420_888);
        if (sizes == null || sizes.length == 0) { block(BlockReasons.Grade.DEVICE, ShownText.of(R.string.block_camera_size)); return false; }
        int[][] s = new int[sizes.length][];
        for (int i = 0; i < sizes.length; i++) s[i] = new int[] {sizes[i].getWidth(), sizes[i].getHeight()};
        int[] bx = box;
        size = FrameGeometry.pickSize(s, rot, bx[2], bx[3]);
        // 가로에서 뒤집혀도(0 ↔ 180) 가로세로가 같아 자를 곳은 그대로다
        crop = FrameGeometry.crop(size[0], size[1], rot, bx[2], bx[3]);
        Range<Integer>[] ranges = ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        fps = null;
        if (ranges != null) {
            int[][] r = new int[ranges.length][];
            for (int i = 0; i < ranges.length; i++) r[i] = new int[] {ranges[i].getLower(), ranges[i].getUpper()};
            fps = FrameGeometry.fpsRange(r);
        }
        Log.i(TAG, "카메라 " + id + " " + cur.label + " 센서 " + sensor + "도, 찍기 " + size[0] + "x" + size[1]
                + " → 돌림 " + rot + "도·자름 " + crop[2] + "x" + crop[3] + " → " + bx[2] + "x" + bx[3]
                + (bx[2] == outW && bx[3] == outH ? "" : " (" + outW + "x" + outH + " 가운데)")
                + (fps != null ? ", AE " + fps[0] + "-" + fps[1] + "fps" : ""));
        return true;
    }

    private int rotation() {
        // USB 카메라는 폰에 붙어 있지 않아 폰 방향을 따르지 않는다
        return FrameGeometry.rotation(sensor, front, portrait || external ? 0 : landscapeDevice);
    }

    private void startSession() {
        reader = ImageReader.newInstance(size[0], size[1], ImageFormat.YUV_420_888, 3);
        reader.setOnImageAvailableListener(this::onImage, handler);
        Executor onThread = handler::post;
        SessionConfiguration config = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                Collections.singletonList(new OutputConfiguration(reader.getSurface())), onThread,
                new CameraCaptureSession.StateCallback() {
                    @Override public void onConfigured(CameraCaptureSession s) {
                        if (closed || device == null) { s.close(); return; }
                        session = s;
                        try {
                            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
                            b.addTarget(reader.getSurface());
                            if (fps != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, new Range<>(fps[0], fps[1]));
                            s.setRepeatingRequest(b.build(), null, handler);
                        } catch (CameraAccessException | IllegalStateException e) {
                            Log.w(TAG, "찍기 요청 실패", e);
                            block(BlockReasons.Grade.DEVICE, ShownText.of(R.string.block_camera_request));
                        }
                    }
                    @Override public void onConfigureFailed(CameraCaptureSession s) { block(BlockReasons.Grade.DEVICE, ShownText.of(R.string.block_camera_session)); }
                });
        try {
            device.createCaptureSession(config);
        } catch (CameraAccessException | IllegalStateException e) {
            Log.w(TAG, "찍기 세션을 만들지 못함", e);
            block(BlockReasons.Grade.DEVICE, ShownText.of(R.string.block_camera_session));
        }
    }

    private void onImage(ImageReader r) {
        Image img = r.acquireLatestImage();
        if (img == null) return;
        try {
            if (closed || gone || off || r != reader) return;
            if (blocked != null) {
                Log.i(TAG, "카메라가 다시 찍음 (막힘이 풀림: " + blocked + ")");
                clearBlocked();
            }
            if (waitingFirst) {
                waitingFirst = false;   // 검은 프레임 타이머가 다음 차례에 멈춘다
                if (realFrames == 0) Log.i(TAG, "첫 프레임: 카메라를 열고 " + (SystemClock.elapsedRealtime() - openedAt) + " ms");
            }
            realFrames++;
            if (!pipeOpen()) return;
            Image.Plane[] p = img.getPlanes();
            int[] bx = box;
            long t0 = SystemClock.elapsedRealtimeNanos();
            int rc = FrameSender.send(p[0].getBuffer(), p[1].getBuffer(), p[2].getBuffer(),
                    p[0].getRowStride(), p[1].getRowStride(), p[1].getPixelStride(),
                    crop[0], crop[1], crop[2], crop[3], rotation(), out, outW, outH, bx[0], bx[1], bx[2], bx[3], limited, fd);
            long t1 = SystemClock.elapsedRealtimeNanos();
            if (pipe.put(out, rc) == FramePipe.State.GONE) { lost(); return; }
            convertNanos += t1 - t0;
            counted();
        } finally {
            img.close();
        }
    }

    /** 앞 장의 나머지를 보낸다. 아직 막혀 있으면 이번 장은 버린다 */
    private boolean pipeOpen() {
        FramePipe.State s = pipe.flush();
        if (s == FramePipe.State.OPEN) return true;
        if (s == FramePipe.State.GONE) lost();
        else dropped++;
        return false;
    }

    private void counted() {
        long now = SystemClock.elapsedRealtime();
        if (frames++ == 0) {
            firstAt = now;
        } else {
            maxGapMs = Math.max(maxGapMs, now - lastAt);
        }
        lastAt = now;
    }

    /**
     * 카메라가 막혔다: 카메라를 닫고 검은 프레임을 이어 보내며, 카메라가 비면 다시 연다 (카메라 스레드에서).
     * 머리줄에는 세션 자리의 막힘 까닭으로 ({@link BlockReasons}, 등급: 권한 → 찾지 못함·열지 못함 → 다른 앱)
     */
    private void block(BlockReasons.Grade grade, ShownText why) {
        if (closed) return;
        closeCamera();
        boolean first = blocked == null;
        blocked = why;
        // 머리줄에 까닭 (예: '다른 앱이 카메라를 쓰는 중'). 풀리면 onImage 가 끈다
        MediaInUse.block(BlockReasons.Source.CAMERA_SESSION, grade, why);
        if (first) Log.w(TAG, "막힘: " + why + " — 검은 프레임을 보내고 카메라가 비면 다시 연다");
        startBlack();
    }

    /** 권한 답이 왔다: 권한이 없어 막혔던 카메라를 다시 연다 */
    void retry() {
        Handler hd = handler;
        if (hd != null) hd.post(() -> { if (!closed && !off && blocked != null && device == null) openCamera(); });
    }

    private final CameraManager.AvailabilityCallback availability = new CameraManager.AvailabilityCallback() {
        @Override public void onCameraAvailable(String cameraId) {
            if (closed) return;
            // 막혔던 카메라가 다시 비었다 (다른 앱이 놓음). 이 콜백은 카메라 스레드에서 온다
            if (!off && blocked != null && device == null && cameraId.equals(id)) { openCamera(); return; }
            // 새로 붙은 카메라일 수 있다: 고른 것이 돌아왔으면 그것으로
            select();
        }
        @Override public void onCameraUnavailable(String cameraId) {
            // 빠졌을 수 있다 (USB 를 뽑음). 우리가 열어 생긴 알림이면 select 가 그대로 둔다
            if (!closed && !cameraId.equals(id)) select();
        }
    };

    private final Runnable blackTick = new Runnable() {
        @Override public void run() {
            if (closed || gone || (blocked == null && !off && !waitingFirst)) { blackRunning = false; return; }
            if (pipeOpen()) {
                if (pipe.put(black) == FramePipe.State.GONE) lost();
                blackFrames++;
                counted();
            }
            handler.postDelayed(this, BLACK_MS);   // 끊겼으면 다음 차례에 멈춘다
        }
    };

    /** 게스트로 보내기 실패: 연결이 끊겼거나 게스트가 멎었다. 한 번만 알린다 */
    private void lost() {
        if (gone || closed) return;
        gone = true;
        Log.w(TAG, pipe.error() == FramePipe.STALLED ? "우분투가 장을 받지 않음: 카메라를 끈다" : "게스트로 보내기 끝 (errno " + pipe.error() + ")");
        onGone.run();
    }

    private void closeCamera() {
        if (session != null) session.close();
        if (device != null) device.close();
        if (reader != null) reader.close();
        session = null; device = null; reader = null;
    }

    /** 상태 한 줄 (디버그 debug camera status) */
    @NotShown("디버그 답")
    String status() {
        ShownText b = blocked;
        CameraList.Entry c = cur;
        int[] bx = box;
        return (off ? "끄기(검은 프레임)" : b != null ? "막힘(" + b + ")" : frames == 0 ? "여는 중" : "찍는 중") + " " + outW + "x" + outH
                + (bx[2] == outW && bx[3] == outH ? "" : " (영상 " + bx[2] + "x" + bx[3] + " 가운데)")
                + (off || c == null ? "" : " " + c.label + " [" + c.key + "]") + (fallback ? " (" + CameraList.FALLBACK_NOTE + ")" : "")
                + " 돌림 " + (id == null || off ? "-" : rotation() + "도") + ", 프레임 " + frames + "(검은 " + blackFrames + (dropped == 0 ? "" : ", 버린 " + dropped) + ")"
                + (waitingFirst && !off && b == null ? ", 첫 프레임 기다리는 중" : "");
    }

    /**
     * 카메라를 닫고 스레드를 끝낸다. 끝날 때까지 3초 기다린다. afterThread(게스트 소켓 fd 닫기)는 카메라 스레드가 마지막 보내기를
     * 마친 뒤 그 스레드에서 부른다: 기다림이 시간 초과로 끝나도 보내는 중인 fd 를 닫지 않게 (리뷰 지적, 닫은 번호가 다른 파일에 다시 쓰일 수 있다)
     */
    void close(Runnable afterThread) {
        if (handler == null) { afterThread.run(); return; }
        orientation.disable();
        CountDownLatch done = new CountDownLatch(1);
        handler.post(() -> {
            closed = true;
            handler.removeCallbacks(blackTick);
            closeCamera();
            if (availabilityOn) cm.unregisterAvailabilityCallback(availability);
            if (frames > 1) {
                double secs = (lastAt - firstAt) / 1000.0;
                Log.i(TAG, String.format(Locale.ROOT, "끔: %d 프레임(검은 %d, 버린 %d), %.1f fps, 가장 긴 틈 %d ms, 변환·보내기 평균 %.2f ms",
                        frames, blackFrames, dropped, secs > 0 ? (frames - 1) / secs : 0, maxGapMs,
                        frames > blackFrames ? convertNanos / 1e6 / (frames - blackFrames) : 0));
            } else {
                Log.i(TAG, "끔: " + frames + " 프레임");
            }
            afterThread.run();
            done.countDown();
        });
        try {
            if (!done.await(3, TimeUnit.SECONDS)) Log.w(TAG, "카메라 닫기가 3초 안에 끝나지 않음: 게스트 소켓은 카메라 스레드가 끝날 때 닫는다");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        thread.quitSafely();
    }
}
