// Pocketop 이 고친 파일 (modified for Pocketop, 2026-11 ~ 2027-01). 고친 곳은 "Pocketop:" 주석, 목록은 android/moonlight/UPSTREAM.md, 본가의 열린 PR 에서 옮긴 것은 docs/UPSTREAM.md U-49
// 원본: Artemis (https://github.com/ClassicOldSong/moonlight-android), GPL-3.0
package com.limelight.binding.video;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.jcodec.codecs.h264.H264Utils;
import org.jcodec.codecs.h264.io.model.SeqParameterSet;
import org.jcodec.codecs.h264.io.model.VUIParameters;

// Pocketop: BuildConfig, R(문자열 리소스), Stereo3DRenderer 는 가져오지 않았다. 쓰던 곳은 아래에서 `Pocketop:` 로 표시
import com.limelight.LimeLog;
import com.limelight.nvstream.av.video.VideoDecoderRenderer;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.PreferenceConfiguration;

import android.annotation.SuppressLint;
import android.util.LongSparseArray;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Context;
import android.media.MediaCodec;
import android.os.Bundle;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaCodec.BufferInfo;
import android.media.MediaCodec.CodecException;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.util.Range;
import android.view.Choreographer;
import android.view.Surface;

public class MediaCodecDecoderRenderer extends VideoDecoderRenderer implements Choreographer.FrameCallback {
    // Latency profile: favor minimal end-to-end delay over absolute smoothness.
    // Set true to enable a 'latest-only' fast path in the render loop.
    private boolean preferLowerDelays = false;


    // Force tight thresholds regardless of device refresh (use vsyncPeriodNs always)
    private volatile boolean forceTightThresholds = false;
    /** Toggle tight frame pacing thresholds globally. */
    public void setForceTightThresholds(boolean v) { this.forceTightThresholds = v; }
    // Toggle at runtime if needed
    // Decode latency tracking: map PTS(us) -> enqueue time (ns)
    private final LongSparseArray<Long> enqueueNsByPtsUs = new LongSparseArray<>();

    // When preferLowerDelays=true we use this configurable timeout (µs) for output dequeue.
// When preferLowerDelays=false we force 0µs (non-blocking, latest-frame rendering).
    private volatile int preferLowerDelaysTimeoutUs = 2000;
    public void setPreferLowerDelaysTimeoutUs(int us) { this.preferLowerDelaysTimeoutUs = Math.max(0, us); }


    // Helper: release with low-latency policy (immediate only when very near to now)
    private void releaseWithPolicy(int bufferIndex, long frameTimeNanos) {
        try {
            long now = System.nanoTime();
            boolean immediate = preferLowerDelays && (frameTimeNanos <= now + 300_000L);
            if (immediate) {
                videoDecoder.releaseOutputBuffer(bufferIndex, true);
            } else {
                videoDecoder.releaseOutputBuffer(bufferIndex, frameTimeNanos);
            }
        } catch (Throwable t) {
            try {
                // Fallback to immediate if timestamped release fails for any reason
                videoDecoder.releaseOutputBuffer(bufferIndex, true);
            } catch (Throwable ignored) {}
        }
    }
    private int getOutputDequeueTimeoutUs(){ return preferLowerDelays ? Math.max(250, preferLowerDelaysTimeoutUs) : preferLowerDelaysTimeoutUs; }

    // Update stats using real decode time: enqueue->dequeue, instead of uptime - PTS
    private void updateDecodeLatencyStats(long presentationTimeUs) {
        Long enqNs = enqueueNsByPtsUs.get(presentationTimeUs);
        if (enqNs != null) {
            enqueueNsByPtsUs.delete(presentationTimeUs);
            long decMs = (System.nanoTime() - enqNs) / 1_000_000L;
            if (decMs >= 0 && decMs < 1000) {
                activeWindowVideoStats.decoderTimeMs += decMs;
                if (!USE_FRAME_RENDER_TIME) {
                    activeWindowVideoStats.totalTimeMs += decMs;
                }
            }
        }
    }

    public void setPreferLowerDelays(boolean v) { this.preferLowerDelays = v; }


    private static final boolean USE_FRAME_RENDER_TIME = false;
    private static final boolean FRAME_RENDER_TIME_ONLY = USE_FRAME_RENDER_TIME && false;

    // Used on versions < 5.0
    private ByteBuffer[] legacyInputBuffers;

    private MediaCodecInfo avcDecoder;
    private MediaCodecInfo hevcDecoder;
    private MediaCodecInfo av1Decoder;

    private final ArrayList<byte[]> vpsBuffers = new ArrayList<>();
    private final ArrayList<byte[]> spsBuffers = new ArrayList<>();
    private final ArrayList<byte[]> ppsBuffers = new ArrayList<>();
    private boolean submittedCsd;
    // Pocketop: HDR 정보는 제어 스레드가 쓰고 디코더를 만드는 스레드가 읽는다 (본가 3323ab8f)
    private final Object hdrMetadataLock = new Object();
    private byte[] currentHdrMetadata;

    private int nextInputBufferIndex = -1;
    private ByteBuffer nextInputBuffer;

    private Context context;
    private Activity activity;
    private MediaCodec videoDecoder;
    private Thread rendererThread;
    private boolean needsSpsBitstreamFixup, isExynos4;
    private boolean adaptivePlayback, directSubmit, fusedIdrFrame;
    private boolean constrainedHighProfile;
    private boolean refFrameInvalidationAvc, refFrameInvalidationHevc, refFrameInvalidationAv1;
    private byte optimalSlicesPerFrame;
    private boolean refFrameInvalidationActive;
    private int initialWidth, initialHeight;
    private boolean invertResolution;
    private int videoFormat;
    private Surface renderTarget;
    private volatile boolean stopping;
    private CrashListener crashListener;
    private boolean reportedCrash;
    private int consecutiveCrashCount;
    private String glRenderer;
    private boolean foreground = true;
    private PerfOverlayListener perfListener;

    // Pocketop: 모니터 Surface 가 사라지거나 바뀌어도 스트림 연결은 둔 채 디코더만 내리고 다시 만든다 (#84, pocketopSetRenderTarget).
    // 상류는 Surface 가 사라지면 연결째 끊는다(Game.surfaceDestroyed). 이 잠금은 입력 스레드(submitDecodeUnit)와
    // 디코더를 만들고 내리는 쪽(setup·start·stop·cleanup·pocketopSetRenderTarget)을 서로 막는다. 렌더 스레드는 잡지 않는다.
    private final Object pocketopSurfaceLock = new Object();
    /** setup() 이 불려 형식·크기를 안다 (cleanup() 뒤에는 다시 false) */
    private volatile boolean pocketopSetupDone;
    /** 연결이 stop() 을 불렀다. 렌더러는 연결 하나에만 쓰므로 다시 내리지 않는다: 그 뒤에 온 Surface 로 디코더를 만들지 않는다 */
    private volatile boolean pocketopStopped;
    /** 새로 만든 디코더가 아직 IDR 을 받지 못했다 */
    private boolean pocketopAwaitingIdr;
    /** 그리는 화면(모니터)의 주사율. 0 이면 상류대로 기본 화면에서 읽는다 */
    private volatile float pocketopDisplayHz;
    /** 마지막으로 디코더를 설정할 때 저지연 키가 어떻게 들어갔는지 */
    private volatile String pocketopLowLatencySummary = "";
    /** 디코더를 (다시) 설정한 뒤 아직 한 장도 그리지 않았다 */
    private volatile boolean pocketopFirstFramePending;
    /** 디코더를 설정한 뒤 첫 장을 화면으로 보냈을 때 한 번 불린다 (보내는 스레드: 균형은 Choreographer 스레드, 최저 지연은 렌더 스레드). 지연 로그용 */
    private volatile Runnable pocketopOnFirstFrame;
    /** 프레임마다의 시각을 받아 적는 곳 (#135 끊김 진단). 없으면 적지 않는다 */
    private volatile PocketopFrameTrace pocketopFrameTrace;
    /**
     * 균형 페이싱의 줄(outputBufferQueue)에 세운 버퍼의 타임스탬프, 자리는 버퍼 번호. 줄에는 번호만 들어가
     * Choreographer 스레드가 그 프레임을 화면으로 보낼 때 여기서 찾는다 (줄에 넣기 전에 쓰고, 꺼낸 뒤 내보내기 전에 읽는다)
     */
    private final long[] pocketopQueuedPts = new long[64];
    /** Pocketop: 자체 페이서 (#151, pocketopSetPacer). 있으면 렌더 스레드가 내놓은 프레임마다 물어 표시 시각표를 달아 보낸다 */
    private volatile PocketopPacer pocketopPacer;
    /** Pocketop: 자체 페이서의 폰 박자 소식 받기 (startChoreographerThread 가 걸고 prepareForStop 이 뗀다). 없으면 null */
    private volatile Object pocketopVsync;
    /** Pocketop: 디코더 멈춤 감시 (pocketopSetStallWatch). 없으면 상류 동작 그대로 */
    private volatile PocketopStallWatch pocketopStallWatch;
    /** Pocketop: 멈춤으로 키프레임을 요청해 그 사이 버려지는 프레임은 망 손실이 아니다 (pocketopSurfaceLock 안에서만) */
    private boolean pocketopStallGap;

    private static final int CR_MAX_TRIES = 10;
    // Pocketop: 본가 PR #1650. 복구한 뒤 이만큼 잘 나오면 복구 횟수를 처음부터 센다
    private static final int CR_STABLE_FRAMES_TO_RESET = 60;
    private static final int CR_RECOVERY_TYPE_NONE = 0;
    private static final int CR_RECOVERY_TYPE_FLUSH = 1;
    private static final int CR_RECOVERY_TYPE_RESTART = 2;
    private static final int CR_RECOVERY_TYPE_RESET = 3;
    // Pocketop: 복구를 거는 것(NONE 에서 바꾸기)은 codecRecoveryMonitor 안에서 stopping 이 아닐 때만 한다. 멈추는 쪽은 stopping 을 먼저 올리고
    // 같은 잠금 안에서 NONE 으로 돌리므로, 한번 멈추면 새 디코더를 만들 때까지 NONE 이다: 뒤늦게 걸린 복구를 기다리는 스레드가 없다.
    // 잠그는 차례는 pocketopSurfaceLock → codecRecoveryMonitor 하나다. 거꾸로 잡지 않는다
    private AtomicInteger codecRecoveryType = new AtomicInteger(CR_RECOVERY_TYPE_NONE);
    private final Object codecRecoveryMonitor = new Object();

    // Each thread that touches the MediaCodec object or any associated buffers must have a flag
    // here and must call doCodecRecoveryIfRequired() on a regular basis.
    private static final int CR_FLAG_INPUT_THREAD = 0x1;
    private static final int CR_FLAG_RENDER_THREAD = 0x2;
    private static final int CR_FLAG_CHOREOGRAPHER = 0x4;
    private static final int CR_FLAG_ALL = CR_FLAG_INPUT_THREAD | CR_FLAG_RENDER_THREAD | CR_FLAG_CHOREOGRAPHER;
    private int codecRecoveryThreadQuiescedFlags = 0;
    private int codecRecoveryAttempts = 0;
    /** Pocketop: 마지막 복구 뒤 디코더가 내놓은 장 수 (본가 PR #1650) */
    private int pocketopFramesSinceRecovery = 0;

    private MediaFormat inputFormat;
    private MediaFormat outputFormat;
    private MediaFormat configuredFormat;

    private boolean needsBaselineSpsHack;
    private SeqParameterSet savedSps;

    private RendererException initialException;
    private long initialExceptionTimestamp;
    private static final int EXCEPTION_REPORT_DELAY_MS = 3000;

    private VideoStats activeWindowVideoStats;
    private VideoStats lastWindowVideoStats;
    private VideoStats globalVideoStats;

    private long lastTimestampUs;
    private int lastFrameNumber;
    private int refreshRate;
    private PreferenceConfiguration prefs;

    private float minDecodeTime = Float.MAX_VALUE;
    private LinkedBlockingQueue<Integer> outputBufferQueue = new LinkedBlockingQueue<>();
    private static final int OUTPUT_BUFFER_QUEUE_LIMIT = 2;
    private long lastRenderedFrameTimeNanos;
    private HandlerThread choreographerHandlerThread;
    private Handler choreographerHandler;

    private int numSpsIn;
    private int numPpsIn;
    private int numVpsIn;
    private int numFramesIn;
    private int numFramesOut;

    private int targetFps = 0;

    private MediaCodecInfo findAvcDecoder() {
        MediaCodecInfo decoder = MediaCodecHelper.findProbableSafeDecoder("video/avc", MediaCodecInfo.CodecProfileLevel.AVCProfileHigh);
        if (decoder == null) {
            decoder = MediaCodecHelper.findFirstDecoder("video/avc");
        }
        return decoder;
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private boolean decoderCanMeetPerformancePoint(MediaCodecInfo.VideoCapabilities caps, PreferenceConfiguration prefs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaCodecInfo.VideoCapabilities.PerformancePoint targetPerfPoint = new MediaCodecInfo.VideoCapabilities.PerformancePoint(initialWidth, initialHeight, Math.round(prefs.fps));
            List<MediaCodecInfo.VideoCapabilities.PerformancePoint> perfPoints = caps.getSupportedPerformancePoints();
            if (perfPoints != null) {
                for (MediaCodecInfo.VideoCapabilities.PerformancePoint perfPoint : perfPoints) {
                    // If we find a performance point that covers our target, we're good to go
                    if (perfPoint.covers(targetPerfPoint)) {
                        return true;
                    }
                }

                // We had performance point data but none met the specified streaming settings
                return false;
            }

            // Fall-through to try the Android M API if there's no performance point data
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                // We'll ask the decoder what it can do for us at this resolution and see if our
                // requested frame rate falls below or inside the range of achievable frame rates.
                Range<Double> fpsRange = caps.getAchievableFrameRatesFor(initialWidth, initialHeight);
                if (fpsRange != null) {
                    return prefs.fps <= fpsRange.getUpper();
                }

                // Fall-through to try the Android L API if there's no performance point data
            } catch (IllegalArgumentException e) {
                // Video size not supported at any frame rate
                return false;
            }
        }

        // As a last resort, we will use areSizeAndRateSupported() which is explicitly NOT a
        // performance metric, but it can work at least for the purpose of determining if
        // the codec is going to die when given a stream with the specified settings.
        return caps.areSizeAndRateSupported(initialWidth, initialHeight, prefs.fps);
    }

    private boolean decoderCanMeetPerformancePointWithHevcAndNotAvc(MediaCodecInfo hevcDecoderInfo, MediaCodecInfo avcDecoderInfo, PreferenceConfiguration prefs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            MediaCodecInfo.VideoCapabilities avcCaps = avcDecoderInfo.getCapabilitiesForType("video/avc").getVideoCapabilities();
            MediaCodecInfo.VideoCapabilities hevcCaps = hevcDecoderInfo.getCapabilitiesForType("video/hevc").getVideoCapabilities();

            return !decoderCanMeetPerformancePoint(avcCaps, prefs) && decoderCanMeetPerformancePoint(hevcCaps, prefs);
        }
        else {
            // No performance data
            return false;
        }
    }

    private boolean decoderCanMeetPerformancePointWithAv1AndNotHevc(MediaCodecInfo av1DecoderInfo, MediaCodecInfo hevcDecoderInfo, PreferenceConfiguration prefs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            MediaCodecInfo.VideoCapabilities av1Caps = av1DecoderInfo.getCapabilitiesForType("video/av01").getVideoCapabilities();
            MediaCodecInfo.VideoCapabilities hevcCaps = hevcDecoderInfo.getCapabilitiesForType("video/hevc").getVideoCapabilities();

            return !decoderCanMeetPerformancePoint(hevcCaps, prefs) && decoderCanMeetPerformancePoint(av1Caps, prefs);
        }
        else {
            // No performance data
            return false;
        }
    }

    private boolean decoderCanMeetPerformancePointWithAv1AndNotAvc(MediaCodecInfo av1DecoderInfo, MediaCodecInfo avcDecoderInfo, PreferenceConfiguration prefs) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            MediaCodecInfo.VideoCapabilities avcCaps = avcDecoderInfo.getCapabilitiesForType("video/avc").getVideoCapabilities();
            MediaCodecInfo.VideoCapabilities av1Caps = av1DecoderInfo.getCapabilitiesForType("video/av01").getVideoCapabilities();

            return !decoderCanMeetPerformancePoint(avcCaps, prefs) && decoderCanMeetPerformancePoint(av1Caps, prefs);
        }
        else {
            // No performance data
            return false;
        }
    }

    private MediaCodecInfo findHevcDecoder(PreferenceConfiguration prefs, boolean meteredNetwork, boolean requestedHdr) {
        // Don't return anything if H.264 is forced
        if (prefs.videoFormat == PreferenceConfiguration.FormatOption.FORCE_H264) {
            return null;
        }

        // We don't try the first HEVC decoder. We'd rather fall back to hardware accelerated AVC instead
        //
        // We need HEVC Main profile, so we could pass that constant to findProbableSafeDecoder, however
        // some decoders (at least Qualcomm's Snapdragon 805) don't properly report support
        // for even required levels of HEVC.
        MediaCodecInfo hevcDecoderInfo = MediaCodecHelper.findProbableSafeDecoder("video/hevc", -1);
        if (hevcDecoderInfo != null) {
            if (!MediaCodecHelper.decoderIsWhitelistedForHevc(hevcDecoderInfo)) {
                LimeLog.info("Found HEVC decoder, but it's not whitelisted - "+hevcDecoderInfo.getName());

                // Force HEVC enabled if the user asked for it
                if (prefs.videoFormat == PreferenceConfiguration.FormatOption.FORCE_HEVC) {
                    LimeLog.info("Forcing HEVC enabled despite non-whitelisted decoder");
                }
                // HDR implies HEVC forced on, since HEVCMain10HDR10 is required for HDR.
                else if (requestedHdr) {
                    LimeLog.info("Forcing HEVC enabled for HDR streaming");
                }
                // > 4K streaming also requires HEVC, so force it on there too.
                else if (initialWidth > 4096 || initialHeight > 4096) {
                    LimeLog.info("Forcing HEVC enabled for over 4K streaming");
                }
                // Use HEVC if the H.264 decoder is unable to meet the performance point
                else if (avcDecoder != null && decoderCanMeetPerformancePointWithHevcAndNotAvc(hevcDecoderInfo, avcDecoder, prefs)) {
                    LimeLog.info("Using non-whitelisted HEVC decoder to meet performance point");
                }
                else {
                    return null;
                }
            }
        }

        return hevcDecoderInfo;
    }

    private MediaCodecInfo findAv1Decoder(PreferenceConfiguration prefs) {
        // For now, don't use AV1 unless explicitly requested
        if (prefs.videoFormat != PreferenceConfiguration.FormatOption.FORCE_AV1) {
            return null;
        }

        MediaCodecInfo decoderInfo = MediaCodecHelper.findProbableSafeDecoder("video/av01", -1);
        if (decoderInfo != null) {
            if (!MediaCodecHelper.isDecoderWhitelistedForAv1(decoderInfo)) {
                LimeLog.info("Found AV1 decoder, but it's not whitelisted - "+decoderInfo.getName());

                // Force HEVC enabled if the user asked for it
                if (prefs.videoFormat == PreferenceConfiguration.FormatOption.FORCE_AV1) {
                    LimeLog.info("Forcing AV1 enabled despite non-whitelisted decoder");
                }
                // Use AV1 if the HEVC decoder is unable to meet the performance point
                else if (hevcDecoder != null && decoderCanMeetPerformancePointWithAv1AndNotHevc(decoderInfo, hevcDecoder, prefs)) {
                    LimeLog.info("Using non-whitelisted AV1 decoder to meet performance point");
                }
                // Use AV1 if the H.264 decoder is unable to meet the performance point and we have no HEVC decoder
                else if (hevcDecoder == null && decoderCanMeetPerformancePointWithAv1AndNotAvc(decoderInfo, avcDecoder, prefs)) {
                    LimeLog.info("Using non-whitelisted AV1 decoder to meet performance point");
                }
                else {
                    return null;
                }
            }
        }

        return decoderInfo;
    }

    public void setRenderTarget(Surface renderTarget) {
        this.renderTarget = renderTarget;
    }

    /**
     * Pocketop: 그릴 Surface 를 바꾼다. null 이면 디코더를 내리고(연결은 유지, 오는 프레임은 버림), null 이 아니면
     * 그 Surface 로 디코더를 새로 만들고 다음 프레임에서 IDR 을 요청한다. setup() 전이면 Surface 만 기억한다.
     * SurfaceHolder.Callback 에서 부른다: 돌아왔을 때는 어느 스레드도 옛 Surface 를 건드리지 않는다.
     *
     * @param displayHz 그 Surface 가 보이는 화면의 주사율 (모르면 0)
     * @return 디코더를 만들지 못했으면 false (스트림을 끝내야 한다)
     */
    public boolean pocketopSetRenderTarget(Surface newTarget, float displayHz) {
        // 잠금을 쥔 입력 스레드가 디코더를 기다리는 루프(fetchNextInputBuffer)나 코덱 복구가 끝나기를 기다리는 곳
        // (doCodecRecoveryIfRequired)에 있으면 바로 나와 잠금을 놓게 한다: prepareForStop 은 stopping 을 올리고 복구 대기를 깨운다.
        // 이게 없으면 복구가 실패했을 때 입력 스레드가 잠금을 쥔 채 영영 기다려 이 메서드(메인 스레드)가 멈춘다.
        // setup() 전에는 건드리지 않는다: 디코더가 없어 기다릴 것이 없고, stopping 을 되돌릴 곳도 없다
        if (pocketopSetupDone) {
            prepareForStop();
        }

        synchronized (pocketopSurfaceLock) {
            renderTarget = newTarget;
            if (displayHz > 0f) {
                pocketopDisplayHz = displayHz;
            }
            if (!pocketopSetupDone) {
                return true;
            }

            pocketopReleaseDecoder();
            if (newTarget == null) {
                LimeLog.info("Pocketop: Surface 가 사라져 디코더를 내림 (연결은 유지)");
                return true;
            }

            stopping = false;
            // stop() 은 pocketopStopped 를 먼저, stopping 을 다음에 올린다. 내린 뒤에 보므로, 여기서 아직이면 stop() 이 이 뒤에 stopping 을 다시 올린다
            if (pocketopStopped) {
                stopping = true;
                LimeLog.info("Pocketop: 연결이 멈추는 중이라 새 Surface 에 디코더를 만들지 않음");
                return true;
            }
            codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
            codecRecoveryAttempts = 0;
            int err;
            try {
                err = initializeDecoder(false);
            } catch (RuntimeException e) {
                e.printStackTrace();
                err = -100;
            }
            if (err != 0) {
                LimeLog.severe("Pocketop: 새 Surface 에 디코더를 만들지 못함: " + err);
                stopping = true;
                return false;
            }

            pocketopAwaitingIdr = true;
            startRendererThread();
            startChoreographerThread();
            LimeLog.info("Pocketop: 새 Surface 에 디코더를 다시 만듦, IDR 을 기다림");
            return true;
        }
    }

    /** Pocketop: 렌더 스레드를 멈추고 디코더를 놓는다. pocketopSurfaceLock 을 잡고 부른다 */
    private void pocketopReleaseDecoder() {
        pocketopStopThreads();
        rendererThread = null;
        choreographerHandlerThread = null;
        choreographerHandler = null;

        if (videoDecoder != null) {
            try {
                videoDecoder.release();
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
            videoDecoder = null;
        }

        // 놓은 디코더의 버퍼·복구 상태를 새 디코더로 가져가지 않는다
        nextInputBuffer = null;
        nextInputBufferIndex = -1;
        outputBufferQueue.clear();
        codecRecoveryThreadQuiescedFlags = 0;
        initialException = null;
    }

    /**
     * Pocketop: 디코더 오류를 프로세스 충돌로 만들지 않는다. 상류는 RendererException 을 던져 앱을 죽이는데(충돌 보고용),
     * Pocketop 에서 프로세스가 죽으면 세션(터미널·ssh 연결)이 함께 끊긴다. 디코더만 멈추고 crashListener 에 알린다.
     */
    private void pocketopDecoderFailed(RuntimeException e) {
        LimeLog.severe("Pocketop: 디코더 오류로 영상을 멈춤: " + e);
        stopping = true;
        // 복구에 실패해 던진 예외면 복구 유형이 그대로 남아 있다. 다른 스레드(pocketopSurfaceLock 을 쥔 입력 스레드일 수 있다)가
        // 복구가 끝나기를 영영 기다리지 않게 유형을 지우고 깨운다
        synchronized (codecRecoveryMonitor) {
            codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
            codecRecoveryThreadQuiescedFlags = 0;
            codecRecoveryMonitor.notifyAll();
        }
        if (!reportedCrash) {
            reportedCrash = true;
            crashListener.notifyCrash(e);
        }
    }

    /**
     * Pocketop: 디코더를 설정할 때마다(연결 시작, Surface 교체, 코덱 복구) 그 뒤 첫 장을 화면으로 보낸 순간 r 을 부른다.
     * 프레임을 보내는 스레드에서 온다: 균형 페이싱은 Choreographer 스레드(doFrame), 최저 지연은 렌더 스레드
     */
    public void pocketopSetOnFirstFrame(Runnable r) {
        pocketopOnFirstFrame = r;
    }

    /**
     * Pocketop: 프레임 하나가 디코더에 들어가고 화면으로 나가는 시각을 받아 적는 곳 (#135 끊김 진단). 두 소식은 다른 스레드에서 온다.
     * ptsUs 는 디코더에 준 타임스탬프로, 두 소식이 같은 프레임의 것인지는 이것으로 안다.
     * 실제로 표시된 시각은 넘기지 않는다: 코덱의 표시 소식(OnFrameRenderedListener)은 S24U 에서 요청한 시각을 되돌려 줄 뿐이다 (F-22)
     */
    public interface PocketopFrameTrace {
        /** 프레임을 디코더에 넣는다 (수신 스레드). pcMs 는 스트림 PC 가 그 프레임에 찍은 시각, hostTenthMs 는 찍고 나서 보내기까지 쓴 시간(0.1ms, 모르면 0), receiveMs 는 첫 패킷을 받은 시각 */
        void queued(long ptsUs, int frameNumber, long pcMs, int hostTenthMs, long receiveMs, long nowNs);
        /** 디코더가 내놓은 그 프레임을 화면으로 보냈다 (균형 페이싱은 Choreographer 스레드, 최저 지연은 렌더 스레드) */
        void released(long ptsUs, long nowNs);
    }

    /** Pocketop: 프레임 흐름을 받아 적을 곳을 정한다. 디코더를 만들기 전에 부른다 */
    public void pocketopSetFrameTrace(PocketopFrameTrace trace) {
        pocketopFrameTrace = trace;
    }

    /**
     * Pocketop: 자체 페이서 (#151). 디코더가 내놓은 프레임을 줄 세우지 않고 바로 보내되, SurfaceFlinger 가 집을 폰 박자를
     * 프레임마다 하나씩 정해 그 표시 시각표를 달아 보낸다 (releaseOutputBuffer 의 시각). SurfaceFlinger 는 시각표가 제 표시 시각보다
     * 뒤인 버퍼를 집지 않아, 한 박자에 두 장이 집혀 앞의 것이 버려지는 일(F-22)이 없다. 박자를 정하는 쪽은 Pocketop 코드다
     */
    public interface PocketopPacer {
        /**
         * 디코더가 내놓은 프레임에 달 시각표 (ns, CLOCK_MONOTONIC). 0 이면 박자를 몰라 정하지 못한 것(지금 시각으로 바로 보낸다),
         * 음수면 화면으로 보내지 않고 버린다. 렌더 스레드에서 부른다
         */
        long stamp(long ptsUs, long nowNs);
        /**
         * 폰 박자 소식 (Choreographer 스레드, 박자마다): SurfaceFlinger 가 버퍼를 집는 시각(deadline), 그때 집은 것이 표시되는 시각,
         * 박자 길이 (모르면 0)
         */
        void vsync(long latchNs, long presentNs, long periodNs);
    }

    /** Pocketop: 자체 페이서를 정한다. 디코더를 만들기 전에 부른다. 정하면 렌더 스레드가 상류의 페이싱 갈래 대신 페이서를 따른다 */
    public void pocketopSetPacer(PocketopPacer pacer) {
        pocketopPacer = pacer;
    }

    /**
     * Pocketop: 디코더 멈춤 감시. 일부 하드웨어 디코더는 오류 없이 입력만 받고 출력을 멈춘다. 상류(Artemis)에는 이것을 찾는 곳이
     * 없어 화면이 굳은 채 머문다. 상류 Nightjar 의 고침(6c48bc70, Nightjar #291)을 따라 멈춤이면 키프레임을 일찍 요청하고,
     * 되살아나면 나오지 않은 앞 프레임을 디코더 안의 수에서 뺀다. 판정은 Pocketop 코드가 한다 (DecoderStall)
     */
    public interface PocketopStallWatch {
        /** 디코더를 (다시) 설정했거나 flush·reset 해 안이 비었다 (디코더를 만지는 스레드들이 멈춘 채) */
        void reset();
        /** 입력 스레드: 키프레임이 아닌 프레임을 넣기 전. true 면 넣지 않고 키프레임을 요청한다 */
        boolean stalled(long nowNs);
        /** 입력 스레드: 프레임 하나를 넣기 직전 (넣은 뒤에 알리면 렌더 스레드가 그 출력을 먼저 볼 수 있다) */
        void queued(long ptsUs, boolean keyframe);
        /** 입력 스레드: 넣으려던 프레임을 디코더가 받지 않았다 */
        void rejected(long ptsUs);
        /** 렌더 스레드: 디코더가 프레임 하나를 내놓았다 (화면으로 보내든 버리든) */
        void output(long ptsUs, long nowNs);
        /** 렌더 스레드: 기다렸는데 꺼낼 것이 없었다. 출력마다 첫 번만 부른다 */
        void emptyPoll();
    }

    /** Pocketop: 디코더 멈춤 감시를 정한다. 디코더를 만들기 전에 부른다 */
    public void pocketopSetStallWatch(PocketopStallWatch watch) {
        pocketopStallWatch = watch;
    }

    /**
     * Pocketop: 렌더 스레드가 디코더에서 프레임 하나를 꺼냈다 (화면으로 보내든 버리든, 렌더 루프의 세 길 모두): 복구 횟수와 멈춤 감시.
     * 상류는 복구 횟수를 연결 내내 쌓아, 드문드문 난 오류를 그때마다 잘 넘겨도 열 번째 뒤에는 영상을 포기했다 (본가 PR #1650).
     * 바로 다시 죽는 디코더는 60장을 못 내놓으므로 전처럼 열 번 만에 그만둔다. 본가 PR 은 numFramesOut 을 세는 한 자리에만 두었지만
     * 최저 지연은 다른 길로 꺼내므로 여기서 센다
     */
    private void pocketopFrameOut(long ptsUs) {
        if (codecRecoveryAttempts > 0 && ++pocketopFramesSinceRecovery >= CR_STABLE_FRAMES_TO_RESET) {
            synchronized (codecRecoveryMonitor) {
                if (codecRecoveryType.get() == CR_RECOVERY_TYPE_NONE) {
                    LimeLog.info("Pocketop: 복구 뒤 " + pocketopFramesSinceRecovery + "장이 잘 나와 복구 횟수(" + codecRecoveryAttempts + ")를 처음부터 센다");
                    codecRecoveryAttempts = 0;
                    pocketopFramesSinceRecovery = 0;
                    initialException = null;
                    initialExceptionTimestamp = 0;
                }
            }
        }
        PocketopStallWatch watch = pocketopStallWatch;
        if (watch != null) {
            watch.output(ptsUs, System.nanoTime());
        }
    }

    /** Pocketop: 디코더가 내놓은 프레임을 자체 페이서가 정한 시각표로 화면에 보낸다. 페이서가 버리라고 하면 보내지 않고 false */
    private boolean pocketopPacedRelease(PocketopPacer pacer, int index, long ptsUs) {
        long nowNs = System.nanoTime();
        long stampNs = pacer.stamp(ptsUs, nowNs);
        if (stampNs < 0) {
            videoDecoder.releaseOutputBuffer(index, false);
            return false;
        }
        videoDecoder.releaseOutputBuffer(index, stampNs == 0 ? nowNs : stampNs);
        activeWindowVideoStats.totalFramesRendered++;
        pocketopFrameRendered(ptsUs);
        return true;
    }

    /**
     * Pocketop: 박자 소식 하나가 말하는 박자 길이 (ns): 프레임 타임라인들의 표시 시각 사이 가장 짧은 간격. 모르면 0.
     * 자체 페이서(PocketopVsync)와 Pocketop 의 도는 주사율 재기(앱 {@code pacesetter.ActualRefreshFeed})가 함께 쓴다 (#275: 두 벌이던 것)
     */
    @TargetApi(33)
    public static long pocketopBeatPeriodNs(Choreographer.FrameData data) {
        Choreographer.FrameTimeline[] lines = data.getFrameTimelines();
        long periodNs = 0;
        for (int i = 1; i < lines.length; i++) {
            long gap = lines[i].getExpectedPresentationTimeNanos() - lines[i - 1].getExpectedPresentationTimeNanos();
            if (gap > 0 && (periodNs == 0 || gap < periodNs)) {
                periodNs = gap;
            }
        }
        return periodNs;
    }

    /**
     * Pocketop: 폰 박자를 자체 페이서에 넘긴다 (Choreographer 스레드). 프레임 타임라인(안드로이드 13 부터)의 deadline 이 SurfaceFlinger 가
     * 그 프레임을 합치기 시작하는(= 버퍼를 집는) 시각이고, 타임라인들의 간격이 SurfaceFlinger 의 박자 길이다
     */
    @TargetApi(33)
    private final class PocketopVsync implements Choreographer.VsyncCallback {
        @Override
        public void onVsync(Choreographer.FrameData data) {
            // 코덱 복구 실패(RendererException)가 Choreographer 스레드의 잡히지 않은 예외로 프로세스를 죽이지 않게 한다 (doFrame 과 같다)
            try {
                pocketopOnVsync(data);
            } catch (RuntimeException e) {
                pocketopDecoderFailed(e);
            }
        }

        private void pocketopOnVsync(Choreographer.FrameData data) {
            // 멈추는 중이면 다시 걸지 않는다 (상류 doFrame 과 같다. 스레드는 prepareForStop 이 끝낸다)
            if (stopping) {
                return;
            }
            PocketopPacer pacer = pocketopPacer;
            if (pacer != null) {
                Choreographer.FrameTimeline preferred = data.getPreferredFrameTimeline();
                pacer.vsync(preferred.getDeadlineNanos(), preferred.getExpectedPresentationTimeNanos(), pocketopBeatPeriodNs(data));
            }
            // 이 스레드는 choreographerHandlerThread 라 코덱 복구는 이 스레드가 멈춰 설 때까지 기다린다 (CR_FLAG_CHOREOGRAPHER).
            // 상류 doFrame 끝과 같이 박자마다 불러야 복구가 끝난다
            doCodecRecoveryIfRequired(CR_FLAG_CHOREOGRAPHER);
            Choreographer.getInstance().postVsyncCallback(this);
        }
    }

    /** Pocketop: 스트림 PC 가 지금 넘어온 프레임에 찍은 시각 (ms, PC 의 캡처 시계). submitDecodeUnit 안에서만 맞다 (callbacks.c) */
    private static native long pocketopPcFrameTimeMs();

    private void pocketopFrameRendered(long ptsUs) {
        PocketopFrameTrace trace = pocketopFrameTrace;
        if (trace != null) {
            trace.released(ptsUs, System.nanoTime());
        }
        if (!pocketopFirstFramePending) {
            return;
        }
        pocketopFirstFramePending = false;
        Runnable r = pocketopOnFirstFrame;
        if (r != null) {
            try {
                r.run();
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
        }
    }

    /** Pocketop: 마지막 디코더 설정에서 저지연 키가 어떻게 들어갔는지 (로그·통계용) */
    public String pocketopLowLatencySummary() {
        return pocketopLowLatencySummary;
    }

    /** Pocketop: 연결을 시작한 뒤의 누적 프레임 수 {받음, 그림, 손실, 손실 묶음 수} (10분 끊김·손실 확인용) */
    public long[] pocketopTotals() {
        return new long[] {
                (long) globalVideoStats.totalFramesReceived + activeWindowVideoStats.totalFramesReceived,
                (long) globalVideoStats.totalFramesRendered + activeWindowVideoStats.totalFramesRendered,
                (long) globalVideoStats.framesLost + activeWindowVideoStats.framesLost,
                (long) globalVideoStats.frameLossEvents + activeWindowVideoStats.frameLossEvents,
        };
    }

    private String pocketopDescribeLowLatency(MediaFormat format) {
        String[] keys = {
                "low-latency",
                "vendor.qti-ext-dec-low-latency.enable",
                "vendor.qti-ext-dec-picture-order.enable",
                "vendor.qti-ext-output-sw-fence-enable.value",
                "vendor.qti-ext-output-fence.enable",
                "vendor.qti-ext-output-fence.fence_type",
                MediaFormat.KEY_OPERATING_RATE,
                MediaFormat.KEY_PRIORITY,
        };

        // 디코더가 안다고 밝힌 제조사 키 (Android 12+). 목록에 없으면 요청해도 무시됐을 수 있다
        List<String> supported = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                supported = videoDecoder.getSupportedVendorParameters();
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
        }

        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if (!format.containsKey(key)) {
                continue;
            }
            sb.append(key).append('=').append(format.getInteger(key));
            if (key.startsWith("vendor.") && supported != null) {
                sb.append(supported.contains(key) ? "(디코더가 아는 키)" : "(디코더 목록에 없음)");
            }
            sb.append(' ');
        }
        if (sb.length() == 0) {
            sb.append("요청한 키 없음 ");
        }
        sb.append("| qti 저지연 키 ").append(format.containsKey("vendor.qti-ext-dec-low-latency.enable") ? "요청함" : "요청 안 함");
        return sb.toString();
    }

    // Pocketop: Activity 대신 Context 를 받는다. 스트림은 Activity 보다 오래 사는 세션이 가진다 (#84)
    public MediaCodecDecoderRenderer(Context activity, PreferenceConfiguration prefs,
                                     CrashListener crashListener, int consecutiveCrashCount,
                                     boolean meteredData, boolean requestedHdr, boolean invertResolution,
                                     String glRenderer, PerfOverlayListener perfListener) {
        //dumpDecoders();

        this.context = activity;
        // Pocketop: activity 는 균형 페이싱(doFrame)이 앱 vsync 오프셋을 읽는 데만 쓰인다. Pocketop 은 Activity 없이 돌아 그 보정을 건너뛴다
        this.activity = (activity instanceof Activity) ? (Activity) activity : null;
        this.prefs = prefs;
        this.crashListener = crashListener;
        this.consecutiveCrashCount = consecutiveCrashCount;
        this.glRenderer = glRenderer;
        this.perfListener = perfListener;
        this.invertResolution = invertResolution;

        this.activeWindowVideoStats = new VideoStats();
        this.lastWindowVideoStats = new VideoStats();
        this.globalVideoStats = new VideoStats();

        avcDecoder = findAvcDecoder();
        if (avcDecoder != null) {
            LimeLog.info("Selected AVC decoder: "+avcDecoder.getName());
        }
        else {
            LimeLog.warning("No AVC decoder found");
        }

        hevcDecoder = findHevcDecoder(prefs, meteredData, requestedHdr);
        if (hevcDecoder != null) {
            LimeLog.info("Selected HEVC decoder: "+hevcDecoder.getName());
        }
        else {
            LimeLog.info("No HEVC decoder found");
        }

        av1Decoder = findAv1Decoder(prefs);
        if (av1Decoder != null) {
            LimeLog.info("Selected AV1 decoder: "+av1Decoder.getName());
        }
        else {
            LimeLog.info("No AV1 decoder found");
        }

        // Set attributes that are queried in getCapabilities(). This must be done here
        // because getCapabilities() may be called before setup() in current versions of the common
        // library. The limitation of this is that we don't know whether we're using HEVC or AVC.
        int avcOptimalSlicesPerFrame = 0;
        int hevcOptimalSlicesPerFrame = 0;
        if (avcDecoder != null) {
            directSubmit = MediaCodecHelper.decoderCanDirectSubmit(avcDecoder.getName());
            refFrameInvalidationAvc = MediaCodecHelper.decoderSupportsRefFrameInvalidationAvc(avcDecoder.getName(), initialHeight);
            avcOptimalSlicesPerFrame = MediaCodecHelper.getDecoderOptimalSlicesPerFrame(avcDecoder.getName());

            if (directSubmit) {
                LimeLog.info("Decoder "+avcDecoder.getName()+" will use direct submit");
            }
            if (refFrameInvalidationAvc) {
                LimeLog.info("Decoder "+avcDecoder.getName()+" will use reference frame invalidation for AVC");
            }
            LimeLog.info("Decoder "+avcDecoder.getName()+" wants "+avcOptimalSlicesPerFrame+" slices per frame");
        }

        if (hevcDecoder != null) {
            refFrameInvalidationHevc = MediaCodecHelper.decoderSupportsRefFrameInvalidationHevc(hevcDecoder);
            hevcOptimalSlicesPerFrame = MediaCodecHelper.getDecoderOptimalSlicesPerFrame(hevcDecoder.getName());

            if (refFrameInvalidationHevc) {
                LimeLog.info("Decoder "+hevcDecoder.getName()+" will use reference frame invalidation for HEVC");
            }

            LimeLog.info("Decoder "+hevcDecoder.getName()+" wants "+hevcOptimalSlicesPerFrame+" slices per frame");
        }

        if (av1Decoder != null) {
            refFrameInvalidationAv1 = MediaCodecHelper.decoderSupportsRefFrameInvalidationAv1(av1Decoder);

            if (refFrameInvalidationAv1) {
                LimeLog.info("Decoder "+av1Decoder.getName()+" will use reference frame invalidation for AV1");
            }
        }

        // Use the larger of the two slices per frame preferences
        optimalSlicesPerFrame = (byte)Math.max(avcOptimalSlicesPerFrame, hevcOptimalSlicesPerFrame);
        LimeLog.info("Requesting "+optimalSlicesPerFrame+" slices per frame");

        if (consecutiveCrashCount % 2 == 1) {
            refFrameInvalidationAvc = refFrameInvalidationHevc = false;
            LimeLog.warning("Disabling RFI due to previous crash");
        }
    }

    public boolean isHevcSupported() {
        return hevcDecoder != null;
    }

    public boolean isAvcSupported() {
        return avcDecoder != null;
    }

    public boolean isHevcMain10Hdr10Supported() {
        if (hevcDecoder == null) {
            return false;
        }

        for (MediaCodecInfo.CodecProfileLevel profileLevel : hevcDecoder.getCapabilitiesForType("video/hevc").profileLevels) {
            if (profileLevel.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10) {
                LimeLog.info("HEVC decoder "+hevcDecoder.getName()+" supports HEVC Main10 HDR10");
                return true;
            }
        }

        return false;
    }

    public boolean isAv1Supported() {
        return av1Decoder != null;
    }

    public boolean isAv1Main10Supported() {
        if (av1Decoder == null) {
            return false;
        }

        for (MediaCodecInfo.CodecProfileLevel profileLevel : av1Decoder.getCapabilitiesForType("video/av01").profileLevels) {
            if (profileLevel.profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10) {
                LimeLog.info("AV1 decoder "+av1Decoder.getName()+" supports AV1 Main 10 HDR10");
                return true;
            }
        }

        return false;
    }

    public int getPreferredColorSpace() {
        // Default to Rec 709 which is probably better supported on modern devices.
        //
        // We are sticking to Rec 601 on older devices unless the device has an HEVC decoder
        // to avoid possible regressions (and they are < 5% of installed devices). If we have
        // an HEVC decoder, we will use Rec 709 (even for H.264) since we can't choose a
        // colorspace by codec (and it's probably safe to say a SoC with HEVC decoding is
        // plenty modern enough to handle H.264 VUI colorspace info).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O || hevcDecoder != null || av1Decoder != null) {
            return MoonBridge.COLORSPACE_REC_709;
        }
        else {
            return MoonBridge.COLORSPACE_REC_601;
        }
    }

    public int getPreferredColorRange() {
        if (prefs.fullRange) {
            return MoonBridge.COLOR_RANGE_FULL;
        }
        else {
            return MoonBridge.COLOR_RANGE_LIMITED;
        }
    }

    public void notifyVideoForeground() {
        foreground = true;
    }

    public void notifyVideoBackground() {
        foreground = false;
    }

    public int getActiveVideoFormat() {
        return this.videoFormat;
    }

    private MediaFormat createBaseMediaFormat(String mimeType) {
        MediaFormat videoFormat = MediaFormat.createVideoFormat(mimeType, initialWidth, initialHeight);

        // Avoid setting KEY_FRAME_RATE on Lollipop and earlier to reduce compatibility risk
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            videoFormat.setInteger(MediaFormat.KEY_FRAME_RATE, refreshRate);
        }

        // Populate keys for adaptive playback
        if (adaptivePlayback) {
            videoFormat.setInteger(MediaFormat.KEY_MAX_WIDTH, initialWidth);
            videoFormat.setInteger(MediaFormat.KEY_MAX_HEIGHT, initialHeight);
        }

        // Android 7.0 adds color options to the MediaFormat
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            videoFormat.setInteger(MediaFormat.KEY_COLOR_RANGE,
                    getPreferredColorRange() == MoonBridge.COLOR_RANGE_FULL ?
                            MediaFormat.COLOR_RANGE_FULL : MediaFormat.COLOR_RANGE_LIMITED);

            // If the stream is HDR-capable, the decoder will detect transitions in color standards
            // rather than us hardcoding them into the MediaFormat.
            if ((getActiveVideoFormat() & MoonBridge.VIDEO_FORMAT_MASK_10BIT) == 0) {
                // Set color format keys when not in HDR mode, since we know they won't change
                videoFormat.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
                switch (getPreferredColorSpace()) {
                    case MoonBridge.COLORSPACE_REC_601:
                        videoFormat.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT601_NTSC);
                        break;
                    case MoonBridge.COLORSPACE_REC_709:
                        videoFormat.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
                        break;
                    case MoonBridge.COLORSPACE_REC_2020:
                        videoFormat.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020);
                        break;
                }
            }
        }

        return videoFormat;
    }

    private void configureAndStartDecoder(MediaFormat format) {
        // Set HDR metadata if present
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            byte[] currentHdr;
            synchronized (hdrMetadataLock) {
                currentHdr = currentHdrMetadata;
            }
            if (currentHdr != null) {
                ByteBuffer hdrStaticInfo = ByteBuffer.allocate(25).order(ByteOrder.LITTLE_ENDIAN);
                ByteBuffer hdrMetadata = ByteBuffer.wrap(currentHdr).order(ByteOrder.LITTLE_ENDIAN);

                // Create a HDMI Dynamic Range and Mastering InfoFrame as defined by CTA-861.3
                hdrStaticInfo.put((byte) 0); // Metadata type
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // RX
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // RY
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // GX
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // GY
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // BX
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // BY
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // White X
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // White Y
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // Max mastering luminance
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // Min mastering luminance
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // Max content luminance
                hdrStaticInfo.putShort(hdrMetadata.getShort()); // Max frame average luminance

                hdrStaticInfo.rewind();
                format.setByteBuffer(MediaFormat.KEY_HDR_STATIC_INFO, hdrStaticInfo);
            }
            else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                format.removeKey(MediaFormat.KEY_HDR_STATIC_INFO);
            }
        }

        LimeLog.info("Configuring with format: "+format);

        videoDecoder.configure(format, renderTarget, null, 0);

        try { applySurfaceFrameRate(renderTarget, targetFps); } catch (Throwable ignored) {}

        try {
            MediaCodecInfo __info = (android.os.Build.VERSION.SDK_INT >= 21) ? videoDecoder.getCodecInfo() : null;
            String __name = (__info != null) ? __info.getName() : "<unknown>";
            LimeLog.info("Decoder name: " + __name);
        } catch (Throwable t) {
            LimeLog.info("Decoder name: <unavailable>");
        }


        configuredFormat = format;

        // After reconfiguration, we must resubmit CSD buffers
        submittedCsd = false;
        vpsBuffers.clear();
        spsBuffers.clear();
        ppsBuffers.clear();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            // This will contain the actual accepted input format attributes
            inputFormat = videoDecoder.getInputFormat();
            LimeLog.info("Input format: "+inputFormat);
        }

        videoDecoder.setVideoScalingMode(MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT);

        // Start the decoder
        videoDecoder.start();

        // Pocketop: 이 디코더가 첫 장을 그리면 알린다 (pocketopSetOnFirstFrame)
        pocketopFirstFramePending = true;
        // Pocketop: 새로 설정한 디코더는 비어 있다 (멈춤 감시. 설정·restart·reset 이 모두 여기를 지난다)
        PocketopStallWatch pocketopWatch = pocketopStallWatch;
        if (pocketopWatch != null) {
            pocketopWatch.reset();
        }

        // Pocketop: 저지연 키가 들어갔는지 한 줄로 남긴다 (#84 완료 조건: 퀄컴 저지연 키 적용 여부 로그)
        try {
            pocketopLowLatencySummary = pocketopDescribeLowLatency(format);
            LimeLog.info("Pocketop 저지연 키: " + pocketopLowLatencySummary);
        } catch (RuntimeException e) {
            e.printStackTrace();
        }

// Diagnostics: dump negotiated input/output formats and check vendor keys acceptance
        try {
            MediaFormat __inF = videoDecoder.getInputFormat();
            MediaFormat __outF = videoDecoder.getOutputFormat();
            LimeLog.info("Decoder input format: " + (__inF != null ? __inF.toString() : "<null>"));
            LimeLog.info("Decoder output format: " + (__outF != null ? __outF.toString() : "<null>"));
        } catch (Throwable t) {
            LimeLog.info("Decoder formats unavailable after start");
        }


        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            legacyInputBuffers = videoDecoder.getInputBuffers();
        }
    }

    private boolean tryConfigureDecoder(MediaCodecInfo selectedDecoderInfo, MediaFormat format, boolean throwOnCodecError) {
        boolean configured = false;
        try {
            videoDecoder = MediaCodec.createByCodecName(selectedDecoderInfo.getName());
            configureAndStartDecoder(format);
            LimeLog.info("Using codec " + selectedDecoderInfo.getName() + " for hardware decoding " + format.getString(MediaFormat.KEY_MIME));
            configured = true;
        } catch (IllegalArgumentException e) {
            e.printStackTrace();
            if (throwOnCodecError) {
                throw e;
            }
        } catch (IllegalStateException e) {
            e.printStackTrace();
            if (throwOnCodecError) {
                throw e;
            }
        } catch (IOException e) {
            e.printStackTrace();
            if (throwOnCodecError) {
                throw new RuntimeException(e);
            }
        } finally {
            if (!configured && videoDecoder != null) {
                videoDecoder.release();
                videoDecoder = null;
            }
        }
        return configured;
    }

    public int initializeDecoder(boolean throwOnCodecError) {
        String mimeType;
        MediaCodecInfo selectedDecoderInfo;

        if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H264) != 0) {
            mimeType = "video/avc";
            selectedDecoderInfo = avcDecoder;

            if (avcDecoder == null) {
                LimeLog.severe("No available AVC decoder!");
                return -1;
            }

            if (initialWidth > 4096 || initialHeight > 4096) {
                LimeLog.severe("> 4K streaming only supported on HEVC");
                return -1;
            }

            // These fixups only apply to H264 decoders
            needsSpsBitstreamFixup = MediaCodecHelper.decoderNeedsSpsBitstreamRestrictions(selectedDecoderInfo.getName());
            needsBaselineSpsHack = MediaCodecHelper.decoderNeedsBaselineSpsHack(selectedDecoderInfo.getName());
            constrainedHighProfile = MediaCodecHelper.decoderNeedsConstrainedHighProfile(selectedDecoderInfo.getName());
            isExynos4 = MediaCodecHelper.isExynos4Device();
            if (needsSpsBitstreamFixup) {
                LimeLog.info("Decoder "+selectedDecoderInfo.getName()+" needs SPS bitstream restrictions fixup");
            }
            if (needsBaselineSpsHack) {
                LimeLog.info("Decoder "+selectedDecoderInfo.getName()+" needs baseline SPS hack");
            }
            if (constrainedHighProfile) {
                LimeLog.info("Decoder "+selectedDecoderInfo.getName()+" needs constrained high profile");
            }
            if (isExynos4) {
                LimeLog.info("Decoder "+selectedDecoderInfo.getName()+" is on Exynos 4");
            }

            refFrameInvalidationActive = refFrameInvalidationAvc;
        }
        else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H265) != 0) {
            mimeType = "video/hevc";
            selectedDecoderInfo = hevcDecoder;

            if (hevcDecoder == null) {
                LimeLog.severe("No available HEVC decoder!");
                return -2;
            }

            refFrameInvalidationActive = refFrameInvalidationHevc;
        }
        else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_AV1) != 0) {
            mimeType = "video/av01";
            selectedDecoderInfo = av1Decoder;

            if (av1Decoder == null) {
                LimeLog.severe("No available AV1 decoder!");
                return -2;
            }

            refFrameInvalidationActive = refFrameInvalidationAv1;
        }
        else {
            // Unknown format
            LimeLog.severe("Unknown format");
            return -3;
        }
        adaptivePlayback = MediaCodecHelper.decoderSupportsAdaptivePlayback(selectedDecoderInfo, mimeType);
        fusedIdrFrame = MediaCodecHelper.decoderSupportsFusedIdrFrame(selectedDecoderInfo, mimeType);

        for (int tryNumber = 0;; tryNumber++) {
            LimeLog.info("Decoder configuration try: "+tryNumber);

            MediaFormat mediaFormat = createBaseMediaFormat(mimeType);
            // This will try low latency options until we find one that works (or we give up).
            boolean newFormat = MediaCodecHelper.setDecoderLowLatencyOptions(mediaFormat, selectedDecoderInfo, prefs.enableUltraLowLatency, tryNumber);
            //todo 色彩格式
//            MediaCodecInfo.CodecCapabilities codecCapabilities = selectedDecoderInfo.getCapabilitiesForType(mimeType);
//            int[] colorFormats=codecCapabilities.colorFormats;
//            for (int colorFormat : colorFormats) {
//                LimeLog.info("Decoder configuration colorFormats: "+colorFormat);
//            }
            // Throw the underlying codec exception on the last attempt if the caller requested it
            if (tryConfigureDecoder(selectedDecoderInfo, mediaFormat, !newFormat && throwOnCodecError)) {
                // Success!
                break;
            }

            if (!newFormat) {
                // We couldn't even configure a decoder without any low latency options
                return -5;
            }
        }

        if (USE_FRAME_RENDER_TIME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            videoDecoder.setOnFrameRenderedListener(new MediaCodec.OnFrameRenderedListener() {
                @Override
                public void onFrameRendered(MediaCodec mediaCodec, long presentationTimeUs, long renderTimeNanos) {
                    long delta = (renderTimeNanos / 1000000L) - (presentationTimeUs / 1000);
                    if (delta >= 0 && delta < 1000) {
                        if (USE_FRAME_RENDER_TIME) {
                            activeWindowVideoStats.totalTimeMs += delta;
                        }
                    }
                }
            }, null);
        }

        return 0;
    }

    @Override
    public int setup(int format, int width, int height, int redrawRate) {
        // Pocketop: Surface 교체와 겹치지 않게 잠그고, Surface 가 아직 없으면 디코더 없이 시작한다.
        // 예외는 실패 코드로 바꾼다: 밖으로 나가면 JNI 다리(BridgeDrSetup)가 예외를 든 채 다음 호출을 한다
        synchronized (pocketopSurfaceLock) {
            try {
            // Pocketop: 소수 주사율(59.951Hz)은 상류가 1000배 한 정수(59951)로 넘긴다 (StreamConfiguration.getRefreshRate, PC 에는 그대로 간다).
            // 상류는 그 수를 그대로 fps 로 써서 Surface 에 59951Hz 를 바란다고 알린다. 디코더 쪽 계산은 반올림한 fps 로 한다.
            // TODO(#173): 소수 주사율(moon "set fps 59.951")은 폰 박자 기준으로는 효과가 보이지 않았다. 모니터 시계 단계에서 다시 재고,
            //   효과가 없으면 이 고침도 뺀다
            if (redrawRate > 1000) {
                redrawRate = Math.round(redrawRate / 1000f);
            }
            this.targetFps = (redrawRate > 0 ? redrawRate : 60);
            this.initialWidth = invertResolution ? height : width;
            this.initialHeight = invertResolution ? width : height;
            this.videoFormat = format;
            this.refreshRate = redrawRate;

            pocketopSetupDone = true;
            if (renderTarget == null) {
                LimeLog.info("Pocketop: Surface 가 없어 디코더 없이 시작 (Surface 가 오면 만든다)");
                stopping = true;
                return 0;
            }

            return initializeDecoder(false);
            } catch (RuntimeException e) {
                e.printStackTrace();
                LimeLog.severe("Pocketop: 디코더 준비 실패: " + e);
                return -1;
            }
        }
    }

    // All threads that interact with the MediaCodec instance must call this function regularly!
    private boolean doCodecRecoveryIfRequired(int quiescenceFlag) {
        // NB: We cannot check 'stopping' here because we could end up bailing in a partially
        // quiesced state that will cause the quiesced threads to never wake up.
        // Pocketop: 잠근 뒤에는 본다. 기다리는 쪽도 stopping 이면 나온다
        if (codecRecoveryType.get() == CR_RECOVERY_TYPE_NONE) {
            // Common case
            return false;
        }

        // We need some sort of recovery, so quiesce all threads before starting that
        synchronized (codecRecoveryMonitor) {
            // Pocketop: 잠금을 기다리는 사이에 멈췄다. 사라질 Surface 에 디코더를 다시 만들지도, 오지 않을 스레드를 기다리지도 않는다
            if (stopping) {
                return true;
            }

            if (choreographerHandlerThread == null) {
                // If we have no choreographer thread, we can just mark that as quiesced right now.
                codecRecoveryThreadQuiescedFlags |= CR_FLAG_CHOREOGRAPHER;
            }

            codecRecoveryThreadQuiescedFlags |= quiescenceFlag;

            // This is the final thread to quiesce, so let's perform the codec recovery now.
            if (codecRecoveryThreadQuiescedFlags == CR_FLAG_ALL) {
                // Input and output buffers are invalidated by stop() and reset().
                nextInputBuffer = null;
                nextInputBufferIndex = -1;
                outputBufferQueue.clear();

                // If we just need a flush, do so now with all threads quiesced.
                if (codecRecoveryType.get() == CR_RECOVERY_TYPE_FLUSH) {
                    LimeLog.warning("Flushing decoder");
                    try {
                        videoDecoder.flush();
                        codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
                        // Pocketop: flush 한 디코더는 비어 있다 (멈춤 감시. restart·reset 은 configureAndStartDecoder 가 알린다)
                        PocketopStallWatch pocketopWatch = pocketopStallWatch;
                        if (pocketopWatch != null) {
                            pocketopWatch.reset();
                        }
                    } catch (IllegalStateException e) {
                        e.printStackTrace();

                        // Something went wrong during the restart, let's use a bigger hammer
                        // and try a reset instead.
                        codecRecoveryType.set(CR_RECOVERY_TYPE_RESTART);
                    }
                }

                // We don't count flushes as codec recovery attempts
                if (codecRecoveryType.get() != CR_RECOVERY_TYPE_NONE) {
                    codecRecoveryAttempts++;
                    pocketopFramesSinceRecovery = 0;
                    LimeLog.info("Codec recovery attempt: "+codecRecoveryAttempts);
                }

                // For "recoverable" exceptions, we can just stop, reconfigure, and restart.
                if (codecRecoveryType.get() == CR_RECOVERY_TYPE_RESTART) {
                    LimeLog.warning("Trying to restart decoder after CodecException");
                    try {
                        videoDecoder.stop();
                        configureAndStartDecoder(configuredFormat);
                        codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
                    } catch (IllegalArgumentException e) {
                        e.printStackTrace();

                        // Our Surface is probably invalid, so just stop
                        stopping = true;
                        codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
                    } catch (IllegalStateException e) {
                        e.printStackTrace();

                        // Something went wrong during the restart, let's use a bigger hammer
                        // and try a reset instead.
                        codecRecoveryType.set(CR_RECOVERY_TYPE_RESET);
                    }
                }

                // For "non-recoverable" exceptions on L+, we can call reset() to recover
                // without having to recreate the entire decoder again.
                if (codecRecoveryType.get() == CR_RECOVERY_TYPE_RESET && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    LimeLog.warning("Trying to reset decoder after CodecException");
                    try {
                        videoDecoder.reset();
                        configureAndStartDecoder(configuredFormat);
                        codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
                    } catch (IllegalArgumentException e) {
                        e.printStackTrace();

                        // Our Surface is probably invalid, so just stop
                        stopping = true;
                        codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
                    } catch (IllegalStateException e) {
                        e.printStackTrace();

                        // Something went wrong during the reset, we'll have to resort to
                        // releasing and recreating the decoder now.
                    }
                }

                // If we _still_ haven't managed to recover, go for the nuclear option and just
                // throw away the old decoder and reinitialize a new one from scratch.
                if (codecRecoveryType.get() == CR_RECOVERY_TYPE_RESET) {
                    LimeLog.warning("Trying to recreate decoder after CodecException");
                    videoDecoder.release();

                    try {
                        int err = initializeDecoder(true);
                        if (err != 0) {
                            throw new IllegalStateException("Decoder reset failed: " + err);
                        }
                        codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
                    } catch (IllegalArgumentException e) {
                        e.printStackTrace();

                        // Our Surface is probably invalid, so just stop
                        stopping = true;
                        codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
                    } catch (IllegalStateException e) {
                        // If we failed to recover after all of these attempts, just crash
                        if (!reportedCrash) {
                            reportedCrash = true;
                            crashListener.notifyCrash(e);
                        }
                        throw new RendererException(this, e);
                    }
                }

                // Wake all quiesced threads and allow them to begin work again
                codecRecoveryThreadQuiescedFlags = 0;
                codecRecoveryMonitor.notifyAll();
            }
            else {
                // If we haven't quiesced all threads yet, wait to be signalled after recovery.
                // The final thread to be quiesced will handle the codec recovery.
                while (!stopping && codecRecoveryType.get() != CR_RECOVERY_TYPE_NONE) {   // Pocketop: stopping
                    try {
                        LimeLog.info("Waiting to quiesce decoder threads: "+codecRecoveryThreadQuiescedFlags);
                        codecRecoveryMonitor.wait(1000);
                    } catch (InterruptedException e) {
                        e.printStackTrace();

                        // InterruptedException clears the thread's interrupt status. Since we can't
                        // handle that here, we will re-interrupt the thread to set the interrupt
                        // status back to true.
                        Thread.currentThread().interrupt();

                        break;
                    }
                }
            }
        }

        return true;
    }

    // Pocketop: 상류의 handleDecoderException 본문은 아래 pocketopHandleDecoderException 으로 이름만 바꿨다. 상류는 잠그지 않아, stopping 을 본 뒤
    // prepareForStop 이 끼어들면 멈춘 뒤에 복구를 걸었다. 다른 스레드는 이미 나가 그 복구를 기다리는 스레드가 영영 서고,
    // 그것을 기다리는 메인 스레드(pocketopSetRenderTarget)도 섰다 (Moonlight V+ #1086 과 같은 고장)
    private boolean handleDecoderException(IllegalStateException e) {
        synchronized (codecRecoveryMonitor) {
            return pocketopHandleDecoderException(e);
        }
    }

    // Returns true if the exception is transient
    private boolean pocketopHandleDecoderException(IllegalStateException e) {
        // Eat decoder exceptions if we're in the process of stopping
        if (stopping) {
            return false;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && e instanceof CodecException) {
            CodecException codecExc = (CodecException) e;

            if (codecExc.isTransient()) {
                // We'll let transient exceptions go
                LimeLog.warning(codecExc.getDiagnosticInfo());
                return true;
            }

            LimeLog.severe(codecExc.getDiagnosticInfo());

            // We can attempt a recovery or reset at this stage to try to start decoding again
            if (codecRecoveryAttempts < CR_MAX_TRIES) {
                // If the exception is non-recoverable or we already require a reset, perform a reset.
                // If we have no prior unrecoverable failure, we will try a restart instead.
                if (codecExc.isRecoverable()) {
                    if (codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_NONE, CR_RECOVERY_TYPE_RESTART)) {
                        LimeLog.info("Decoder requires restart for recoverable CodecException");
                        e.printStackTrace();
                    }
                    else if (codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_FLUSH, CR_RECOVERY_TYPE_RESTART)) {
                        LimeLog.info("Decoder flush promoted to restart for recoverable CodecException");
                        e.printStackTrace();
                    }
                    else if (codecRecoveryType.get() != CR_RECOVERY_TYPE_RESET && codecRecoveryType.get() != CR_RECOVERY_TYPE_RESTART) {
                        throw new IllegalStateException("Unexpected codec recovery type: " + codecRecoveryType.get());
                    }
                }
                else if (!codecExc.isRecoverable()) {
                    if (codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_NONE, CR_RECOVERY_TYPE_RESET)) {
                        LimeLog.info("Decoder requires reset for non-recoverable CodecException");
                        e.printStackTrace();
                    }
                    else if (codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_FLUSH, CR_RECOVERY_TYPE_RESET)) {
                        LimeLog.info("Decoder flush promoted to reset for non-recoverable CodecException");
                        e.printStackTrace();
                    }
                    else if (codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_RESTART, CR_RECOVERY_TYPE_RESET)) {
                        LimeLog.info("Decoder restart promoted to reset for non-recoverable CodecException");
                        e.printStackTrace();
                    }
                    else if (codecRecoveryType.get() != CR_RECOVERY_TYPE_RESET) {
                        throw new IllegalStateException("Unexpected codec recovery type: " + codecRecoveryType.get());
                    }
                }

                // The recovery will take place when all threads reach doCodecRecoveryIfRequired().
                return false;
            }
        }
        else {
            // IllegalStateException was primarily used prior to the introduction of CodecException.
            // Recovery from this requires a full decoder reset.
            //
            // NB: CodecException is an IllegalStateException, so we must check for it first.
            if (codecRecoveryAttempts < CR_MAX_TRIES) {
                if (codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_NONE, CR_RECOVERY_TYPE_RESET)) {
                    LimeLog.info("Decoder requires reset for IllegalStateException");
                    e.printStackTrace();
                }
                else if (codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_FLUSH, CR_RECOVERY_TYPE_RESET)) {
                    LimeLog.info("Decoder flush promoted to reset for IllegalStateException");
                    e.printStackTrace();
                }
                else if (codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_RESTART, CR_RECOVERY_TYPE_RESET)) {
                    LimeLog.info("Decoder restart promoted to reset for IllegalStateException");
                    e.printStackTrace();
                }
                else if (codecRecoveryType.get() != CR_RECOVERY_TYPE_RESET) {
                    throw new IllegalStateException("Unexpected codec recovery type: " + codecRecoveryType.get());
                }

                return false;
            }
        }

        // Only throw if we're not in the middle of codec recovery
        if (codecRecoveryType.get() == CR_RECOVERY_TYPE_NONE) {
            //
            // There seems to be a race condition with decoder/surface teardown causing some
            // decoders to to throw IllegalStateExceptions even before 'stopping' is set.
            // To workaround this while allowing real exceptions to propagate, we will eat the
            // first exception. If we are still receiving exceptions 3 seconds later, we will
            // throw the original exception again.
            //
            // Pocketop: 렌더 스레드가 그사이 지울 수 있어(pocketopFrameOut) 한 번만 읽는다
            final RendererException pocketopFirst = initialException;
            if (pocketopFirst != null) {
                // This isn't the first time we've had an exception processing video
                if (SystemClock.uptimeMillis() - initialExceptionTimestamp >= EXCEPTION_REPORT_DELAY_MS) {
                    // It's been over 3 seconds and we're still getting exceptions. Throw the original now.
                    if (!reportedCrash) {
                        reportedCrash = true;
                        crashListener.notifyCrash(pocketopFirst);
                    }
                    throw pocketopFirst;
                }
            }
            else {
                // This is the first exception we've hit
                initialException = new RendererException(this, e);
                initialExceptionTimestamp = SystemClock.uptimeMillis();
            }
        }

        // Not transient
        return false;
    }

    // Pocketop: 상류의 doFrame 본문은 아래 pocketopDoFrame 으로 이름만 바꿨다. 코덱 복구 실패(RendererException)가
    // Choreographer 스레드의 잡히지 않은 예외로 프로세스를 죽이지 않게 한다 (렌더 스레드의 pocketopRun 과 같다).
    // 균형은 Pocketop 의 기본 페이싱이다 (#135, ADR-0016)
    @Override
    public void doFrame(long frameTimeNanos) {
        try {
            pocketopDoFrame(frameTimeNanos);
        } catch (RuntimeException e) {
            pocketopDecoderFailed(e);
        }
    }

    private void pocketopDoFrame(long frameTimeNanos) {
        // Do nothing if we're stopping
        if (stopping) {
            return;
        }

        // Pocketop: activity 가 없을 수 있다 (생성자 주석)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && activity != null) {
            frameTimeNanos -= activity.getWindowManager().getDefaultDisplay().getAppVsyncOffsetNanos();
        }

        // Don't render unless a new frame is due. This prevents microstutter when streaming
        // at a frame rate that doesn't match the display (such as 60 FPS on 120 Hz).
        long actualFrameTimeDeltaNs = frameTimeNanos - lastRenderedFrameTimeNanos;
        long expectedFrameTimeDeltaNs = 800000000 / refreshRate; // within 80% of the next frame
        if (actualFrameTimeDeltaNs >= expectedFrameTimeDeltaNs) {
            // Render up to one frame when in frame pacing mode.
            //
            // NB: Since the queue limit is 2, we won't starve the decoder of output buffers
            // by holding onto them for too long. This also ensures we will have that 1 extra
            // frame of buffer to smooth over network/rendering jitter.
            Integer nextOutputBuffer = outputBufferQueue.poll();
            if (nextOutputBuffer != null) {
                // Pocketop: 내보내기 전에 읽는다. 내보내면 그 버퍼 번호가 곧바로 다음 프레임에 다시 쓰여, 렌더 스레드가 이 자리를 덮는다
                final long pocketopPts = pocketopQueuedPts[nextOutputBuffer & (pocketopQueuedPts.length - 1)];
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        if (preferLowerDelays) {
                            // ULL: present at next VSYNC (no scheduling)
                            releaseWithPolicy(nextOutputBuffer, System.nanoTime());} else {
                            // Smooth/Balanced: keep timestamp scheduling
                            videoDecoder.releaseOutputBuffer(nextOutputBuffer, frameTimeNanos);
                        }

                    }
                    else {
                        if (android.os.Build.VERSION.SDK_INT >= 21) {
                            long __ts = System.nanoTime();
                            releaseWithPolicy(nextOutputBuffer, System.nanoTime());} else {
                            if (android.os.Build.VERSION.SDK_INT >= 21) {
                                long __ts = System.nanoTime();
                                releaseWithPolicy(nextOutputBuffer, frameTimeNanos);} else {
                                releaseWithPolicy(nextOutputBuffer, frameTimeNanos);}
                        }
                    }

                    lastRenderedFrameTimeNanos = frameTimeNanos;
                    activeWindowVideoStats.totalFramesRendered++;
                    // Pocketop: 첫 장 알림 (pocketopSetOnFirstFrame) 과 프레임 흐름 기록 (pocketopSetFrameTrace)
                    pocketopFrameRendered(pocketopPts);
                } catch (IllegalStateException ignored) {
                    try {
                        // Try to avoid leaking the output buffer by releasing it without rendering
                        videoDecoder.releaseOutputBuffer(nextOutputBuffer, false);
                    } catch (IllegalStateException e) {
                        // This will leak nextOutputBuffer, but there's really nothing else we can do
                        e.printStackTrace();
                        handleDecoderException(e);
                    }
                }
            }
        }

        // Attempt codec recovery even if we have nothing to render right now. Recovery can still
        // be required even if the codec died before giving any output.
        doCodecRecoveryIfRequired(CR_FLAG_CHOREOGRAPHER);

        // Request another callback for next frame
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void startChoreographerThread() {
        // Pocketop: 자체 페이서 (#151)는 줄에서 꺼내 보내는 doFrame 은 쓰지 않고, 같은 스레드 자리에서 폰 박자 소식만 받는다 (PocketopVsync).
        // 멈추는 길(prepareForStop·stop)은 상류의 Choreographer 스레드와 같다
        if (pocketopPacer != null) {
            if (Build.VERSION.SDK_INT < 33) {
                LimeLog.warning("Pocketop: 자체 페이서는 안드로이드 13 부터 폰 박자를 받는다. 시각표 없이 나오는 대로 보낸다");
                return;
            }
            choreographerHandlerThread = new HandlerThread("Video - Vsync (Pocketop)", Process.THREAD_PRIORITY_URGENT_DISPLAY);
            choreographerHandlerThread.start();
            choreographerHandler = new Handler(choreographerHandlerThread.getLooper());
            final PocketopVsync vsync = new PocketopVsync();
            pocketopVsync = vsync;
            choreographerHandler.post(new Runnable() {
                @Override
                public void run() {
                    Choreographer.getInstance().postVsyncCallback(vsync);
                }
            });
            return;
        }

        if (prefs.framePacing != PreferenceConfiguration.FRAME_PACING_BALANCED) {
            // Not using Choreographer in this pacing mode
            return;
        }

        // We use a separate thread to avoid any main thread delays from delaying rendering
        choreographerHandlerThread = new HandlerThread("Video - Choreographer", Process.THREAD_PRIORITY_URGENT_DISPLAY);
        choreographerHandlerThread.start();

        // Start the frame callbacks
        choreographerHandler = new Handler(choreographerHandlerThread.getLooper());
        choreographerHandler.post(new Runnable() {
            @Override
            public void run() {
                Choreographer.getInstance().postFrameCallback(MediaCodecDecoderRenderer.this);
            }
        });
    }

    private void startRendererThread()
    {
        rendererThread = new Thread() {
            @Override
            public void run() {
                // Pocketop: 디코더 복구 실패(RendererException)가 잡히지 않은 예외로 프로세스를 죽이지 않게 한다 (pocketopDecoderFailed)
                try {
                    pocketopRun();
                } catch (RuntimeException e) {
                    pocketopDecoderFailed(e);
                }
            }

            private void pocketopRun() {
                // Boost thread priority to reduce decoding latency
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);

                // Compute display refresh and vsync period once (fallback 60 Hz if unavailable)
                long vsyncPeriodNs;
                float displayHz = 60f;
                // Pocketop: 그리는 곳은 기본 화면(폰, Pocketop 이 48Hz 로 낮춘다)이 아니라 모니터다. Surface 와 함께 받은 주사율을 쓴다
                if (pocketopDisplayHz > 0f) {
                    displayHz = pocketopDisplayHz;
                } else
                try {
                    if (Build.VERSION.SDK_INT >= 17 && context != null) {
                        android.view.Display d = ((android.view.WindowManager) context.getSystemService(android.content.Context.WINDOW_SERVICE)).getDefaultDisplay();
                        if (d != null) displayHz = d.getRefreshRate();
                    }
                } catch (Throwable ignored) {}
                if (displayHz <= 0f) displayHz = 60f;
                vsyncPeriodNs = (long) (1_000_000_000L / displayHz);

                // Stream cadence (targetFps set in setup(...))
                final int tfps = (targetFps > 0 ? targetFps : 60);
                final long streamPeriodNs = (long) (1_000_000_000L / Math.max(1, tfps));


                // Adaptive period selection to avoid added latency on high-refresh devices
                final boolean highRefresh = displayHz >= 90f;
                final boolean managedMode = (prefs != null && prefs.framePacing == PreferenceConfiguration.FRAME_PACING_BALANCED);
                // Use stream-aligned thresholds only on lower-refresh screens while in Balanced.
                final long periodNs = (preferLowerDelays ? vsyncPeriodNs : Math.max(vsyncPeriodNs, streamPeriodNs));
                boolean isC2Decoder = false;
                try {
                    String decName = videoDecoder.getName();
                    if (decName != null) {
                        isC2Decoder = decName.toLowerCase(java.util.Locale.US).startsWith("c2.");
                    }
                } catch (Throwable ignored) {}

                // Aggressive/adaptive state
                final double EWMA_ALPHA = 0.25;
                final double MIN_FACTOR = 1.00;
                final double MAX_FACTOR = 1.20;

                long   lastDecoderPtsUs        = 0L;
                long   lastPresentNs           = 0L;
                long   lastDropNs              = 0L;
                int    lateStreak              = 0;
                int    tryAgainStreak          = 0;
                int    recentDrops             = 0;

                double ewmaInterArrivalNs      = (1_000_000_000.0 / Math.max(1, tfps));
                double ewmaDecodeToPresentNs   = periodNs * 0.7;
                double ewmaJitterNs            = periodNs * 0.1;

                BufferInfo info = new BufferInfo();
                // Pocketop: 자체 페이서 (#151). 있으면 아래 "가장 새 것만 바로 보내는 길" 을 타지 않는다: 내놓은 프레임을 모두 페이서에 묻는다
                final PocketopPacer pocketopRenderPacer = pocketopPacer;
                // Pocketop: 마지막 출력 뒤 디코더가 빈 것을 멈춤 감시에 알렸다
                boolean pocketopSawEmpty = false;
                while (!stopping) {
                    /* LATEST_ONLY_LOW_LATENCY */
                    if (!preferLowerDelays && pocketopRenderPacer == null) {
                        try {
                            android.media.MediaCodec.BufferInfo __tmpInfo = new android.media.MediaCodec.BufferInfo();
                            int __idx = videoDecoder.dequeueOutputBuffer(__tmpInfo, 0);
                            int __last = -1;
                            long __lastPtsUs = -1L;

                            // Drain non-blocking; keep only the newest buffer
                            while (__idx >= 0) {
                                // Pocketop: 멈춤 감시는 버리는 것까지 꺼낸 프레임을 모두 센다 (이 길은 numFramesOut 을 세지 않는다)
                                pocketopFrameOut(__tmpInfo.presentationTimeUs);
                                pocketopSawEmpty = false;
                                if (__last >= 0) {
                                    try { videoDecoder.releaseOutputBuffer(__last, false); } catch (Throwable ignored) {}
                                }
                                __last = __idx;
                                __lastPtsUs = __tmpInfo.presentationTimeUs;
                                __idx = videoDecoder.dequeueOutputBuffer(__tmpInfo, 0);
                            }

                            if (__last >= 0) {
                                long __nowNs = System.nanoTime();
                                if (android.os.Build.VERSION.SDK_INT >= 21) {
                                    releaseWithPolicy(__last, System.nanoTime());} else {
                                    releaseWithPolicy(__last, System.nanoTime());}

                                // Pocketop: 상류는 이 경로(최저 지연에서 대부분의 프레임이 지나는 길)에서 그린 프레임을 세지 않아
                                // 통계의 "그린 fps" 가 실제보다 낮게 나온다
                                activeWindowVideoStats.totalFramesRendered++;
                                pocketopFrameRendered(__lastPtsUs);

                                // Update decode->present EWMA and decode stats if we have a valid PTS
                                if (__lastPtsUs >= 0) {
                                    long __d2pNs = __nowNs - (__lastPtsUs * 1000L);
                                    ewmaDecodeToPresentNs += EWMA_ALPHA * (__d2pNs - ewmaDecodeToPresentNs);
                                    try { updateDecodeLatencyStats(__lastPtsUs); } catch (Throwable ignored) {}
                                }

                                continue; // handled this iteration
                            }
                        } catch (Throwable ignored) {}
                    }
                    /* /LATEST_ONLY_LOW_LATENCY */


                    try {
                        // Try to output a frame
                        int outIndex = videoDecoder.dequeueOutputBuffer(info, getOutputDequeueTimeoutUs());

                        if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                            // reduced backoff 0–500 µs
                            tryAgainStreak++;
                            int backoffUs = (tryAgainStreak <= 2) ? 250 : 500;
                            outIndex = videoDecoder.dequeueOutputBuffer(info, backoffUs);
                            // Pocketop: 기다렸는데도 꺼낼 것이 없다: 디코더가 비었다 (멈춤 감시. 출력 뒤 첫 번만 알린다)
                            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER && !pocketopSawEmpty) {
                                pocketopSawEmpty = true;
                                PocketopStallWatch pocketopWatch = pocketopStallWatch;
                                if (pocketopWatch != null) {
                                    pocketopWatch.emptyPoll();
                                }
                            }
                        } else {
                            tryAgainStreak = 0;
                        }

                        if (outIndex >= 0) {
                            // --- flags per gestire le statistiche in modo robusto ---
                            boolean statsUpdated = false;
                            boolean frameDropped = false;

                            long presentationTimeUs = info.presentationTimeUs;
                            int lastIndex = outIndex;

                            numFramesOut++;
                            // Pocketop: 멈춤 감시
                            pocketopFrameOut(presentationTimeUs);
                            pocketopSawEmpty = false;

                            // aggiorna inter-arrival
                            if (lastDecoderPtsUs != 0L) {
                                long interUs = presentationTimeUs - lastDecoderPtsUs;
                                if (interUs > 0) {
                                    double sample = interUs * 1000.0;
                                    ewmaInterArrivalNs += EWMA_ALPHA * (sample - ewmaInterArrivalNs);
                                }
                            }
                            lastDecoderPtsUs = presentationTimeUs;

                            // Pocketop: 자체 페이서 (#151)가 있으면 상류의 페이싱 갈래 대신 페이서가 정한 시각표로 바로 보낸다 (버리라고 하면 버린다)
                            if (pocketopRenderPacer != null) {
                                frameDropped = !pocketopPacedRelease(pocketopRenderPacer, lastIndex, presentationTimeUs);
                            } else
                            // Render the latest frame now if frame pacing isn't in balanced mode
                            if (prefs.framePacing != PreferenceConfiguration.FRAME_PACING_BALANCED) {
                                // Get the last output buffer in the queue
                                while ((outIndex = videoDecoder.dequeueOutputBuffer(info, getOutputDequeueTimeoutUs())) >= 0) {
                                    videoDecoder.releaseOutputBuffer(lastIndex, false);
                                    frameDropped = true; // we're discarding the oldest one

                                    numFramesOut++;
                                    lastIndex = outIndex;
                                    presentationTimeUs = info.presentationTimeUs;
                                    pocketopFrameOut(presentationTimeUs);   // Pocketop: 멈춤 감시
                                }

                                if (prefs.framePacing == PreferenceConfiguration.FRAME_PACING_MAX_SMOOTHNESS ||
                                        prefs.framePacing == PreferenceConfiguration.FRAME_PACING_CAP_FPS) {
                                    // In max smoothness or cap FPS mode, we want to never drop frames
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                                        final long nowNs = System.nanoTime();
                                        final long frameAgeNs = nowNs - (presentationTimeUs * 1000L);

                                        // Smoothness: tighter threshold 1.05..1.2×
                                        double pressure = Math.min(1.0, (ewmaJitterNs / vsyncPeriodNs) + (recentDrops * 0.1));
                                        double factorSmooth = 1.2 - 0.15 * (1.0 - pressure);
                                        factorSmooth = Math.max(1.05, Math.min(1.2, factorSmooth));

                                        long dropThresholdSmoothNs = (long)(periodNs * factorSmooth);

                                        if (frameAgeNs >= dropThresholdSmoothNs) {
                                            if (preferLowerDelays) {
                                                // ULL: present at next VSYNC (no scheduling)
                                                releaseWithPolicy(lastIndex, System.nanoTime());} else {
                                                // Smooth/Balanced: keep timestamp scheduling
                                                videoDecoder.releaseOutputBuffer(lastIndex, /* render */ false);
                                            }

                                            frameDropped = true;
                                            lastDropNs = nowNs;
                                            recentDrops = Math.min(10, recentDrops + 1);
                                            continue;
                                        }

                                        if (preferLowerDelays) {
                                            // ULL: present at next VSYNC (no scheduling)
                                            releaseWithPolicy(lastIndex, System.nanoTime());} else {
                                            // Smooth/Balanced: keep timestamp scheduling
                                            videoDecoder.releaseOutputBuffer(lastIndex, nowNs);
                                        }

                                        lastPresentNs = nowNs;
                                        recentDrops = Math.max(0, recentDrops - 1);

                                        // [STATS] update subito dopo il present
                                        updateDecodeLatencyStats(presentationTimeUs);
                                        statsUpdated = true;

                                    } else {
                                        if (android.os.Build.VERSION.SDK_INT >= 21) {
                                            long __ts = System.nanoTime();
                                            releaseWithPolicy(lastIndex, System.nanoTime());} else {
                                            if (android.os.Build.VERSION.SDK_INT >= 21) {
                                                long __ts = System.nanoTime();
                                                releaseWithPolicy(lastIndex, System.nanoTime());} else {
                                                videoDecoder.releaseOutputBuffer(lastIndex, false);
                                            }
                                        }

                                        // [STATS] anche su pre-Lollipop, dopo presentazione
                                        updateDecodeLatencyStats(presentationTimeUs);
                                        statsUpdated = true;
                                    }
                                }
                                else {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                                        final long nowNs = System.nanoTime();
                                        final long frameAgeNs = nowNs - (presentationTimeUs * 1000L);

                                        // Latency: 1.0..1.15×, debounce = 1, cooldown = 0.5×
                                        double backPressure = Math.min(1.0, (double)tryAgainStreak / 6.0);
                                        double streamHz = Math.max(1.0, (double)tfps);
                                        double mismatch = Math.abs((1_000_000_000.0 / streamHz) - (1_000_000_000.0 / Math.max(1.0, displayHz))) / vsyncPeriodNs;
                                        mismatch = Math.min(2.0, mismatch);

                                        double factorLatency = 1.02 + 0.13 * (0.5 * (ewmaJitterNs / vsyncPeriodNs)
                                                + 0.3 * backPressure
                                                + 0.2 * mismatch);
                                        factorLatency = Math.max(MIN_FACTOR, Math.min(1.15, factorLatency));

                                        long dropThresholdNs = (long)(periodNs * factorLatency);

                                        final long sinceLastPresent = (lastPresentNs == 0L) ? Long.MAX_VALUE : (nowNs - lastPresentNs);
                                        final boolean dropCooldownOk = (nowNs - lastDropNs) >= (periodNs / 2);
                                        final boolean isLate = frameAgeNs > dropThresholdNs;
                                        lateStreak = isLate ? (lateStreak + 1) : 0;

                                        final boolean shouldDrop =
                                                isLate &&
                                                        (lateStreak >= 1) &&
                                                        (sinceLastPresent < (long)(periodNs * 0.5)) &&
                                                        dropCooldownOk;

                                        if (shouldDrop) {
                                            if (preferLowerDelays) {
                                                // ULL: present at next VSYNC (no scheduling)
                                                releaseWithPolicy(lastIndex, System.nanoTime());} else {
                                                // Smooth/Balanced: keep timestamp scheduling
                                                videoDecoder.releaseOutputBuffer(lastIndex, /* render */ false);
                                            }

                                            frameDropped = true;
                                            lastDropNs = nowNs;
                                            recentDrops = Math.min(10, recentDrops + 1);
                                            continue; // niente stats sui frame droppati
                                        }

                                        if (preferLowerDelays) {
                                            // ULL: present at next VSYNC (no scheduling)
                                            releaseWithPolicy(lastIndex, System.nanoTime());} else {
                                            // Smooth/Balanced: keep timestamp scheduling
                                            videoDecoder.releaseOutputBuffer(lastIndex, nowNs);
                                        }

                                        lastPresentNs = nowNs;
                                        if (!isLate) lateStreak = 0;
                                        recentDrops = Math.max(0, recentDrops - 1);

                                        // [STATS] update subito dopo il present
                                        updateDecodeLatencyStats(presentationTimeUs);
                                        statsUpdated = true;

                                    } else {
                                        if (android.os.Build.VERSION.SDK_INT >= 21) {
                                            long __ts = System.nanoTime();
                                            releaseWithPolicy(lastIndex, System.nanoTime());} else {
                                            if (android.os.Build.VERSION.SDK_INT >= 21) {
                                                long __ts = System.nanoTime();
                                                releaseWithPolicy(lastIndex, System.nanoTime());} else {
                                                videoDecoder.releaseOutputBuffer(lastIndex, false);
                                            }
                                        }

                                        // [STATS] anche su pre-Lollipop, dopo presentazione
                                        updateDecodeLatencyStats(presentationTimeUs);
                                        statsUpdated = true;
                                    }
                                }

                                activeWindowVideoStats.totalFramesRendered++;
                                // Pocketop: 첫 장 알림 (pocketopSetOnFirstFrame) 과 프레임 흐름 기록 (pocketopSetFrameTrace)
                                pocketopFrameRendered(presentationTimeUs);
                            }
                            else {
                                // For balanced frame pacing case, the Choreographer callback will handle rendering.
                                // We just put all frames into the output buffer queue and let it handle things.

                                // Discard the oldest buffer if we've exceeded our limit.
                                //
                                // NB: We have to do this on the producer side because the consumer may not
                                // run for a while (if there is a huge mismatch between stream FPS and display
                                // refresh rate).
                                if (outputBufferQueue.size() == OUTPUT_BUFFER_QUEUE_LIMIT) {
                                    try {
                                        videoDecoder.releaseOutputBuffer(outputBufferQueue.take(), false);
                                        frameDropped = true;
                                    } catch (InterruptedException e) {
                                        return;
                                    }
                                }

                                // Add this buffer
                                // Pocketop: 프레임 흐름 기록이 찾을 타임스탬프 (pocketopQueuedPts)
                                pocketopQueuedPts[lastIndex & (pocketopQueuedPts.length - 1)] = presentationTimeUs;
                                outputBufferQueue.add(lastIndex);
                                // NB: in BALANCED non presentiamo qui; lasciamo il fallback stats sotto
                            }

                            // --- Fallback stats update ---
                            // If we didn't update the stats in-branch and the frame wasn't dropped,
                            if (!statsUpdated && !frameDropped) {
                                updateDecodeLatencyStats(presentationTimeUs);
                            }

                        } else {
                            switch (outIndex) {
                                case MediaCodec.INFO_TRY_AGAIN_LATER:
                                    break;
                                case MediaCodec.INFO_OUTPUT_FORMAT_CHANGED:
                                    LimeLog.info("Output format changed");
                                    outputFormat = videoDecoder.getOutputFormat();
                                    LimeLog.info("New output format: " + outputFormat);
                                    break;
                                default:
                                    break;
                            }
                        }
                    } catch (IllegalStateException e) {
                        handleDecoderException(e);
                    } finally {
                        doCodecRecoveryIfRequired(CR_FLAG_RENDER_THREAD);
                    }
                }
            }
        };
        rendererThread.setName("Video - Renderer (MediaCodec)");
        rendererThread.setPriority(Thread.NORM_PRIORITY + 2);
        rendererThread.start();
    }
    private boolean fetchNextInputBuffer() {
        long startTime;
        boolean codecRecovered;

        if (nextInputBuffer != null) {
            // We already have an input buffer
            return true;
        }

        startTime = SystemClock.uptimeMillis();

        try {
            // If we don't have an input buffer index yet, fetch one now
            while (nextInputBufferIndex < 0 && !stopping) {
                nextInputBufferIndex = videoDecoder.dequeueInputBuffer(10000);
            }

            // Get the backing ByteBuffer for the input buffer index
            if (nextInputBufferIndex >= 0) {
                // Using the new getInputBuffer() API on Lollipop allows
                // the framework to do some performance optimizations for us
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    nextInputBuffer = videoDecoder.getInputBuffer(nextInputBufferIndex);
                    if (nextInputBuffer == null) {
                        // According to the Android docs, getInputBuffer() can return null "if the
                        // index is not a dequeued input buffer". I don't think this ever should
                        // happen but if it does, let's try to get a new input buffer next time.
                        nextInputBufferIndex = -1;
                    }
                }
                else {
                    nextInputBuffer = legacyInputBuffers[nextInputBufferIndex];

                    // Clear old input data pre-Lollipop
                    nextInputBuffer.clear();
                }
            }
        } catch (IllegalStateException e) {
            handleDecoderException(e);
            return false;
        } finally {
            codecRecovered = doCodecRecoveryIfRequired(CR_FLAG_INPUT_THREAD);
        }

        // If codec recovery is required, always return false to ensure the caller will request
        // an IDR frame to complete the codec recovery.
        if (codecRecovered) {
            return false;
        }

        int deltaMs = (int)(SystemClock.uptimeMillis() - startTime);

        if (deltaMs >= 20) {
            LimeLog.warning("Dequeue input buffer ran long: " + deltaMs + " ms");
        }

        if (nextInputBuffer == null) {
            // We've been hung for 5 seconds and no other exception was reported,
            // so generate a decoder hung exception
            if (deltaMs >= 5000 && initialException == null) {
                DecoderHungException decoderHungException = new DecoderHungException(deltaMs);
                if (!reportedCrash) {
                    reportedCrash = true;
                    crashListener.notifyCrash(decoderHungException);
                }
                throw new RendererException(this, decoderHungException);
            }

            return false;
        }

        return true;
    }

    @Override
    public void start() {
        // Pocketop: Surface 가 없어 디코더를 아직 못 만들었으면 스레드도 띄우지 않는다 (pocketopSetRenderTarget 이 띄운다).
        // setup() 과 start() 사이에 Surface 가 바뀌어 pocketopSetRenderTarget 이 이미 띄웠으면 또 띄우지 않는다 (렌더 스레드가 둘이 된다)
        synchronized (pocketopSurfaceLock) {
            if (videoDecoder == null || rendererThread != null) {
                return;
            }
            startRendererThread();
            startChoreographerThread();
        }
    }

    // !!! May be called even if setup()/start() fails !!!
    public void prepareForStop() {
        // Let the decoding code know to ignore codec exceptions now
        stopping = true;

        // Halt the rendering thread
        // Pocketop: 필드를 한 번만 읽는다. 다른 스레드의 pocketopReleaseDecoder 가 사이에 null 로 바꿀 수 있다 (아래 choreographer 도 같다)
        final Thread pocketopRenderer = rendererThread;
        if (pocketopRenderer != null) {
            pocketopRenderer.interrupt();
        }

        // Stop any active codec recovery operations
        synchronized (codecRecoveryMonitor) {
            codecRecoveryType.set(CR_RECOVERY_TYPE_NONE);
            codecRecoveryThreadQuiescedFlags = 0;   // Pocketop: pocketopDecoderFailed 와 같게
            codecRecoveryMonitor.notifyAll();
        }

        // Post a quit message to the Choreographer looper (if we have one)
        final Handler pocketopHandler = choreographerHandler;
        final HandlerThread pocketopHandlerThread = choreographerHandlerThread;
        // Pocketop: 자체 페이서의 박자 소식 받기도 같은 스레드에서 뗀다 (#151). 새 디코더가 새로 걸기 전에 지금 것을 잡아 둔다
        final Object pocketopV = pocketopVsync;
        if (pocketopHandler != null && pocketopHandlerThread != null) {
            pocketopHandler.post(new Runnable() {
                @Override
                public void run() {
                    // Don't allow any further messages to be queued
                    pocketopHandlerThread.quit();

                    // Deregister the frame callback (if registered)
                    Choreographer.getInstance().removeFrameCallback(MediaCodecDecoderRenderer.this);
                    if (pocketopV != null && Build.VERSION.SDK_INT >= 33) {
                        Choreographer.getInstance().removeVsyncCallback((Choreographer.VsyncCallback) pocketopV);
                    }
                }
            });
        }
    }

    @Override
    public void stop() {
        pocketopStopped = true;   // Pocketop: prepareForStop 앞이어야 한다 (pocketopSetRenderTarget)

        // May be called already, but we'll call it now to be safe
        prepareForStop();

        // Pocketop: Surface 교체와 겹치지 않게 잠근다
        synchronized (pocketopSurfaceLock) {
            pocketopStopThreads();
        }
    }

    /** Pocketop: 상류 stop() 의 스레드 기다리기. pocketopSurfaceLock 을 잡고 부른다 */
    private void pocketopStopThreads() {
        // 잠그기 전의 prepareForStop 뒤에 Surface 교체가 새 스레드를 띄웠을 수 있다. 그 스레드에도 끝나라고 해야 기다림이 끝난다
        prepareForStop();

        // Wait for the Choreographer looper to shut down (if we have one)
        if (choreographerHandlerThread != null) {
            try {
                choreographerHandlerThread.join();
            } catch (InterruptedException e) {
                e.printStackTrace();

                // InterruptedException clears the thread's interrupt status. Since we can't
                // handle that here, we will re-interrupt the thread to set the interrupt
                // status back to true.
                Thread.currentThread().interrupt();
            }
        }

        // Wait for the renderer thread to shut down
        // Pocketop: Surface 가 없으면 렌더 스레드가 없다
        if (rendererThread != null)
        try {
            rendererThread.join();
        } catch (InterruptedException e) {
            e.printStackTrace();

            // InterruptedException clears the thread's interrupt status. Since we can't
            // handle that here, we will re-interrupt the thread to set the interrupt
            // status back to true.
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void cleanup() {
        // Pocketop: 디코더를 놓는 길을 하나로 둔다 (pocketopReleaseDecoder: 스레드 멈춤, 디코더 놓기, 버퍼·복구 상태 지우기. 없으면 아무것도 안 한다).
        // 정리한 뒤에 늦게 온 Surface 로 디코더를 다시 만들지 않게 pocketopSetupDone 도 내린다.
        // 예외는 삼킨다: 밖으로 나가면 JNI 다리(BridgeDrCleanup)가 예외를 든 채 네이티브 정리를 이어 간다
        synchronized (pocketopSurfaceLock) {
            pocketopSetupDone = false;
            try {
                pocketopReleaseDecoder();
            } catch (RuntimeException e) {
                e.printStackTrace();
            }
        }
    }

    @Override
    public void setHdrMode(boolean enabled, byte[] hdrMetadata) {
        // HDR metadata is only supported in Android 7.0 and later, so don't bother
        // restarting the codec on anything earlier than that.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            synchronized (hdrMetadataLock) {
                if (currentHdrMetadata != null && (!enabled || hdrMetadata == null)) {
                    currentHdrMetadata = null;
                }
                else if (enabled && hdrMetadata != null && !Arrays.equals(currentHdrMetadata, hdrMetadata)) {
                    currentHdrMetadata = hdrMetadata.clone();
                }
                else {
                    // Nothing to do
                    return;
                }
            }

            // If we reach this point, we need to restart the MediaCodec instance to
            // pick up the HDR metadata change. This will happen on the next input
            // or output buffer.

            // HACK: Reset codec recovery attempt counter, since this is an expected "recovery"
            codecRecoveryAttempts = 0;

            // Promote None/Flush to Restart and leave Reset alone
            // Pocketop: 멈춘 디코더에는 걸지 않는다 (codecRecoveryType). 새 디코더는 위에서 적어 둔 currentHdrMetadata 로 만들어진다
            synchronized (codecRecoveryMonitor) {
                if (!stopping && !codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_NONE, CR_RECOVERY_TYPE_RESTART)) {
                    codecRecoveryType.compareAndSet(CR_RECOVERY_TYPE_FLUSH, CR_RECOVERY_TYPE_RESTART);
                }
            }
        }
    }

    private boolean queueNextInputBuffer(long timestampUs, int codecFlags) {
        boolean codecRecovered;
        // Pocketop: 멈춤 감시는 그림 프레임만 센다 (파라미터 셋은 출력이 없다)
        PocketopStallWatch pocketopWatch = (codecFlags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 ? pocketopStallWatch : null;

        try {
            if (pocketopWatch != null) {
                pocketopWatch.queued(timestampUs, (codecFlags & MediaCodec.BUFFER_FLAG_SYNC_FRAME) != 0);
            }
            videoDecoder.queueInputBuffer(nextInputBufferIndex,
                    0, nextInputBuffer.position(),
                    timestampUs, codecFlags);

            // Track enqueue time for this PTS
            try { enqueueNsByPtsUs.put(timestampUs, System.nanoTime()); } catch (Throwable ignored) {}

            // We need a new buffer now
            nextInputBufferIndex = -1;
            nextInputBuffer = null;
        } catch (IllegalStateException e) {
            // Pocketop: 멈춤 감시에 넣지 못했다고 알린다
            if (pocketopWatch != null) {
                pocketopWatch.rejected(timestampUs);
            }
            if (handleDecoderException(e)) {
                // We encountered a transient error. In this case, just hold onto the buffer
                // (to avoid leaking it), clear it, and keep it for the next frame. We'll return
                // false to trigger an IDR frame to recover.
                nextInputBuffer.clear();
            }
            else {
                // We encountered a non-transient error. In this case, we will simply leak the
                // buffer because we cannot be sure we will ever succeed in queuing it.
                nextInputBufferIndex = -1;
                nextInputBuffer = null;
            }
            return false;
        } finally {
            codecRecovered = doCodecRecoveryIfRequired(CR_FLAG_INPUT_THREAD);
        }

        // If codec recovery is required, always return false to ensure the caller will request
        // an IDR frame to complete the codec recovery.
        if (codecRecovered) {
            return false;
        }

        // Fetch a new input buffer now while we have some time between frames
        // to have it ready immediately when the next frame arrives.
        //
        // We must propagate the return value here in order to properly handle
        // codec recovery happening in fetchNextInputBuffer(). If we don't, we'll
        // never get an IDR frame to complete the recovery process.
        return fetchNextInputBuffer();
    }

    private void doProfileSpecificSpsPatching(SeqParameterSet sps) {
        // Some devices benefit from setting constraint flags 4 & 5 to make this Constrained
        // High Profile which allows the decoder to assume there will be no B-frames and
        // reduce delay and buffering accordingly. Some devices (Marvell, Exynos 4) don't
        // like it so we only set them on devices that are confirmed to benefit from it.
        if (sps.profileIdc == 100 && constrainedHighProfile) {
            LimeLog.info("Setting constraint set flags for constrained high profile");
            sps.constraintSet4Flag = true;
            sps.constraintSet5Flag = true;
        }
        else {
            // Force the constraints unset otherwise (some may be set by default)
            sps.constraintSet4Flag = false;
            sps.constraintSet5Flag = false;
        }
    }

    // Pocketop: 상류의 submitDecodeUnit 본문은 아래 pocketopSubmitDecodeUnit 으로 이름만 바꿨다.
    @Override
    public int submitDecodeUnit(byte[] decodeUnitData, int decodeUnitLength, int decodeUnitType,
                                int frameNumber, int frameType, char frameHostProcessingLatency,
                                long receiveTimeUs, long enqueueTimeUs) {
        synchronized (pocketopSurfaceLock) {
            // 새 디코더는 파라미터 셋(VPS·SPS·PPS)부터 받아야 한다. IDR 이 올 때까지 P 프레임은 넣지 않고 IDR 을 요청한다
            if (pocketopAwaitingIdr && !stopping) {
                if (frameType != MoonBridge.FRAME_TYPE_IDR) {
                    return MoonBridge.DR_NEED_IDR;
                }
                pocketopAwaitingIdr = false;
                // 디코더 없이 버린 프레임을 망 손실로 세지 않는다
                if (lastFrameNumber != 0) {
                    lastFrameNumber = frameNumber - 1;
                }
            }

            // 여기서 예외가 나가면 callbacks.c 가 스레드를 떼면서 프로세스가 죽는다 ("We will crash here")
            try {
                // 디코더 멈춤 감시 (pocketopSetStallWatch): 입력만 받고 출력이 멈췄으면 이 P 프레임을 넣지 않고 키프레임을 요청한다.
                // P 프레임이 오는 동안은 common-c 가 IDR 을 기다리지 않는다: 이 요청이 다른 길의 요청과 겹치지 않는다.
                // 복구 중이거나 디코더가 없으면 묻지 않는다 (복구가 끝나면 그 길이 IDR 을 요청한다)
                PocketopStallWatch watch = pocketopStallWatch;
                if (watch != null && !stopping && videoDecoder != null) {
                    if (frameType == MoonBridge.FRAME_TYPE_IDR) {
                        // common-c 가 요청한 IDR 까지 버린 프레임은 망 손실이 아니다 (위 IDR 기다림과 같다)
                        if (pocketopStallGap && lastFrameNumber != 0 && frameNumber != lastFrameNumber) {
                            lastFrameNumber = frameNumber - 1;
                        }
                        pocketopStallGap = false;
                    } else {
                        // 요청 뒤 P 프레임이 또 왔으면 뒤의 빈자리는 이 요청 때문이 아니다
                        pocketopStallGap = codecRecoveryType.get() == CR_RECOVERY_TYPE_NONE && watch.stalled(System.nanoTime());
                        if (pocketopStallGap) {
                            return MoonBridge.DR_NEED_IDR;
                        }
                    }
                }

                return pocketopSubmitDecodeUnit(decodeUnitData, decodeUnitLength, decodeUnitType,
                        frameNumber, frameType, frameHostProcessingLatency, receiveTimeUs, enqueueTimeUs);
            } catch (RuntimeException e) {
                pocketopDecoderFailed(e);
                return MoonBridge.DR_OK;
            }
        }
    }

    @SuppressWarnings("deprecation")
    private int pocketopSubmitDecodeUnit(byte[] decodeUnitData, int decodeUnitLength, int decodeUnitType,
                                int frameNumber, int frameType, char frameHostProcessingLatency,
                                long receiveTimeUs, long enqueueTimeUs) {
        if (stopping) {
            // Don't bother if we're stopping
            return MoonBridge.DR_OK;
        }

        if (lastFrameNumber == 0) {
            activeWindowVideoStats.measurementStartTimestamp = SystemClock.uptimeMillis();
        } else if (frameNumber != lastFrameNumber && frameNumber != lastFrameNumber + 1) {
            // We can receive the same "frame" multiple times if it's an IDR frame.
            // In that case, each frame start NALU is submitted independently.
            activeWindowVideoStats.framesLost += frameNumber - lastFrameNumber - 1;
            activeWindowVideoStats.totalFrames += frameNumber - lastFrameNumber - 1;
            activeWindowVideoStats.frameLossEvents++;
        }

        // Reset CSD data for each IDR frame
        if (lastFrameNumber != frameNumber && frameType == MoonBridge.FRAME_TYPE_IDR) {
            vpsBuffers.clear();
            spsBuffers.clear();
            ppsBuffers.clear();
        }

        lastFrameNumber = frameNumber;

        // Flip stats windows roughly every second
        if (SystemClock.uptimeMillis() >= activeWindowVideoStats.measurementStartTimestamp + 1000) {
            if (prefs.enablePerfOverlay || prefs.enablePerfLogging) {
                VideoStats lastTwo = new VideoStats();
                lastTwo.add(lastWindowVideoStats);
                lastTwo.add(activeWindowVideoStats);
                VideoStatsFps fps = lastTwo.getFps();
                String decoder;

                if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H264) != 0) {
                    decoder = avcDecoder.getName();
                } else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H265) != 0) {
                    decoder = hevcDecoder.getName();
                } else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_AV1) != 0) {
                    decoder = av1Decoder.getName();
                } else {
                    decoder = "(unknown)";
                }

                float decodeTimeMs = (float)lastTwo.decoderTimeMs / lastTwo.totalFramesReceived;
                long rttInfo = MoonBridge.getEstimatedRttInfo();
                // Pocketop: 상류는 여기서 오버레이 글을 만들고 망 바이트를 시스템에 묻는다. 이 스레드가 그 일을 하면 그동안 이 프레임이 디코더에
                // 늦게 들어간다 (F-33): 이 창의 수만 넘기고, 망 바이트와 글은 받는 쪽이 다른 스레드에서 만든다
                if(prefs.enablePerfOverlay) {
                    perfListener.onPerfUpdate(PocketopPerf.of(initialWidth, initialHeight, decoder, lastTwo, fps, rttInfo));
                }
                // Best latency is only met at requested highest fps, rest can be ignored
                Boolean targetFpsMatched = ((int) fps.totalFps == (int) prefs.fps);
                if(minDecodeTime > decodeTimeMs && targetFpsMatched) {
                    minDecodeTime = decodeTimeMs;
                }
            }
            globalVideoStats.add(activeWindowVideoStats);
            lastWindowVideoStats.copy(activeWindowVideoStats);
            activeWindowVideoStats.clear();
            activeWindowVideoStats.measurementStartTimestamp = SystemClock.uptimeMillis();
        }

        boolean csdSubmittedForThisFrame = false;

        // IDR frames require special handling for CSD buffer submission
        if (frameType == MoonBridge.FRAME_TYPE_IDR) {
            // H264 SPS
            if (decodeUnitType == MoonBridge.BUFFER_TYPE_SPS && (videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H264) != 0) {
                numSpsIn++;

                ByteBuffer spsBuf = ByteBuffer.wrap(decodeUnitData);
                int startSeqLen = decodeUnitData[2] == 0x01 ? 3 : 4;

                // Skip to the start of the NALU data
                spsBuf.position(startSeqLen + 1);

                // The H264Utils.readSPS function safely handles
                // Annex B NALUs (including NALUs with escape sequences)
                SeqParameterSet sps = H264Utils.readSPS(spsBuf);

                // Some decoders rely on H264 level to decide how many buffers are needed
                // Since we only need one frame buffered, we'll set the level as low as we can
                // for known resolution combinations. Reference frame invalidation may need
                // these, so leave them be for those decoders.
                if (!refFrameInvalidationActive) {
                    if (initialWidth <= 720 && initialHeight <= 480 && refreshRate <= 60) {
                        // Max 5 buffered frames at 720x480x60
                        LimeLog.info("Patching level_idc to 31");
                        sps.levelIdc = 31;
                    }
                    else if (initialWidth <= 1280 && initialHeight <= 720 && refreshRate <= 60) {
                        // Max 5 buffered frames at 1280x720x60
                        LimeLog.info("Patching level_idc to 32");
                        sps.levelIdc = 32;
                    }
                    else if (initialWidth <= 1920 && initialHeight <= 1080 && refreshRate <= 60) {
                        // Max 4 buffered frames at 1920x1080x64
                        LimeLog.info("Patching level_idc to 42");
                        sps.levelIdc = 42;
                    }
                    else {
                        // Leave the profile alone (currently 5.0)
                    }
                }

                // TI OMAP4 requires a reference frame count of 1 to decode successfully. Exynos 4
                // also requires this fixup.
                //
                // I'm doing this fixup for all devices because I haven't seen any devices that
                // this causes issues for. At worst, it seems to do nothing and at best it fixes
                // issues with video lag, hangs, and crashes.
                //
                // It does break reference frame invalidation, so we will not do that for decoders
                // where we've enabled reference frame invalidation.
                if (!refFrameInvalidationActive) {
                    LimeLog.info("Patching num_ref_frames in SPS");
                    sps.numRefFrames = 1;
                }

                // GFE 2.5.11 changed the SPS to add additional extensions. Some devices don't like these
                // so we remove them here on old devices unless these devices also support HEVC.
                // See getPreferredColorSpace() for further information.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O &&
                        sps.vuiParams != null &&
                        hevcDecoder == null &&
                        av1Decoder == null) {
                    sps.vuiParams.videoSignalTypePresentFlag = false;
                    sps.vuiParams.colourDescriptionPresentFlag = false;
                    sps.vuiParams.chromaLocInfoPresentFlag = false;
                }

                // Some older devices used to choke on a bitstream restrictions, so we won't provide them
                // unless explicitly whitelisted. For newer devices, leave the bitstream restrictions present.
                if (needsSpsBitstreamFixup || isExynos4 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    // The SPS that comes in the current H264 bytestream doesn't set bitstream_restriction_flag
                    // or max_dec_frame_buffering which increases decoding latency on Tegra.

                    // If the encoder didn't include VUI parameters in the SPS, add them now
                    if (sps.vuiParams == null) {
                        LimeLog.info("Adding VUI parameters");
                        sps.vuiParams = new VUIParameters();
                    }

                    // GFE 2.5.11 started sending bitstream restrictions
                    if (sps.vuiParams.bitstreamRestriction == null) {
                        LimeLog.info("Adding bitstream restrictions");
                        sps.vuiParams.bitstreamRestriction = new VUIParameters.BitstreamRestriction();
                        sps.vuiParams.bitstreamRestriction.motionVectorsOverPicBoundariesFlag = true;
                        sps.vuiParams.bitstreamRestriction.maxBytesPerPicDenom = 2;
                        sps.vuiParams.bitstreamRestriction.maxBitsPerMbDenom = 1;
                        sps.vuiParams.bitstreamRestriction.log2MaxMvLengthHorizontal = 16;
                        sps.vuiParams.bitstreamRestriction.log2MaxMvLengthVertical = 16;
                        sps.vuiParams.bitstreamRestriction.numReorderFrames = 0;
                    }
                    else {
                        LimeLog.info("Patching bitstream restrictions");
                    }

                    // Some devices throw errors if maxDecFrameBuffering < numRefFrames
                    sps.vuiParams.bitstreamRestriction.maxDecFrameBuffering = sps.numRefFrames;

                    // These values are the defaults for the fields, but they are more aggressive
                    // than what GFE sends in 2.5.11, but it doesn't seem to cause picture problems.
                    // We'll leave these alone for "modern" devices just in case they care.
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                        sps.vuiParams.bitstreamRestriction.maxBytesPerPicDenom = 2;
                        sps.vuiParams.bitstreamRestriction.maxBitsPerMbDenom = 1;
                    }

                    // log2_max_mv_length_horizontal and log2_max_mv_length_vertical are set to more
                    // conservative values by GFE 2.5.11. We'll let those values stand.
                }
                else if (sps.vuiParams != null) {
                    // Devices that didn't/couldn't get bitstream restrictions before GFE 2.5.11
                    // will continue to not receive them now
                    sps.vuiParams.bitstreamRestriction = null;
                }

                // If we need to hack this SPS to say we're baseline, do so now
                if (needsBaselineSpsHack) {
                    LimeLog.info("Hacking SPS to baseline");
                    sps.profileIdc = 66;
                    savedSps = sps;
                }

                // Patch the SPS constraint flags
                doProfileSpecificSpsPatching(sps);

                // The H264Utils.writeSPS function safely handles
                // Annex B NALUs (including NALUs with escape sequences)
                ByteBuffer escapedNalu = H264Utils.writeSPS(sps, decodeUnitLength);

                // Construct the patched SPS
                byte[] naluBuffer = new byte[startSeqLen + 1 + escapedNalu.limit()];
                System.arraycopy(decodeUnitData, 0, naluBuffer, 0, startSeqLen + 1);
                escapedNalu.get(naluBuffer, startSeqLen + 1, escapedNalu.limit());

                // Batch this to submit together with other CSD per AOSP docs
                spsBuffers.add(naluBuffer);
                return MoonBridge.DR_OK;
            }
            else if (decodeUnitType == MoonBridge.BUFFER_TYPE_VPS) {
                numVpsIn++;

                // Batch this to submit together with other CSD per AOSP docs
                byte[] naluBuffer = new byte[decodeUnitLength];
                System.arraycopy(decodeUnitData, 0, naluBuffer, 0, decodeUnitLength);
                vpsBuffers.add(naluBuffer);
                return MoonBridge.DR_OK;
            }
            // Only the HEVC SPS hits this path (H.264 is handled above)
            else if (decodeUnitType == MoonBridge.BUFFER_TYPE_SPS) {
                numSpsIn++;

                // Batch this to submit together with other CSD per AOSP docs
                byte[] naluBuffer = new byte[decodeUnitLength];
                System.arraycopy(decodeUnitData, 0, naluBuffer, 0, decodeUnitLength);
                spsBuffers.add(naluBuffer);
                return MoonBridge.DR_OK;
            }
            else if (decodeUnitType == MoonBridge.BUFFER_TYPE_PPS) {
                numPpsIn++;

                // Batch this to submit together with other CSD per AOSP docs
                byte[] naluBuffer = new byte[decodeUnitLength];
                System.arraycopy(decodeUnitData, 0, naluBuffer, 0, decodeUnitLength);
                ppsBuffers.add(naluBuffer);
                return MoonBridge.DR_OK;
            }
            else if ((videoFormat & (MoonBridge.VIDEO_FORMAT_MASK_H264 | MoonBridge.VIDEO_FORMAT_MASK_H265)) != 0) {
                // If this is the first CSD blob or we aren't supporting fused IDR frames, we will
                // submit the CSD blob in a separate input buffer for each IDR frame.
                if (!submittedCsd || !fusedIdrFrame) {
                    if (!fetchNextInputBuffer()) {
                        return MoonBridge.DR_NEED_IDR;
                    }

                    // Submit all CSD when we receive the first non-CSD blob in an IDR frame
                    putCsdIntoNextInputBuffer();

                    if (!queueNextInputBuffer(0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)) {
                        return MoonBridge.DR_NEED_IDR;
                    }

                    // Remember that we already submitted CSD for this frame, so we don't do it
                    // again in the fused IDR case below.
                    csdSubmittedForThisFrame = true;

                    // Remember that we submitted CSD globally for this MediaCodec instance
                    submittedCsd = true;

                    if (needsBaselineSpsHack) {
                        needsBaselineSpsHack = false;

                        if (!replaySps()) {
                            return MoonBridge.DR_NEED_IDR;
                        }

                        LimeLog.info("SPS replay complete");
                    }
                }
            }
        }

        if (frameHostProcessingLatency != 0) {
            if (activeWindowVideoStats.minHostProcessingLatency != 0) {
                activeWindowVideoStats.minHostProcessingLatency = (char) Math.min(activeWindowVideoStats.minHostProcessingLatency, frameHostProcessingLatency);
            } else {
                activeWindowVideoStats.minHostProcessingLatency = frameHostProcessingLatency;
            }
            activeWindowVideoStats.framesWithHostProcessingLatency += 1;
        }
        activeWindowVideoStats.maxHostProcessingLatency = (char) Math.max(activeWindowVideoStats.maxHostProcessingLatency, frameHostProcessingLatency);
        activeWindowVideoStats.totalHostProcessingLatency += frameHostProcessingLatency;

        activeWindowVideoStats.totalFramesReceived++;
        activeWindowVideoStats.totalFrames++;

        if (!FRAME_RENDER_TIME_ONLY) {
            // Count time from first packet received to enqueue time as receive time
            // We will count DU queue time as part of decoding, because it is directly
            // caused by a slow decoder.
            activeWindowVideoStats.totalTimeMs += (enqueueTimeUs - receiveTimeUs) / 1000;
        }

        if (!fetchNextInputBuffer()) {
            return MoonBridge.DR_NEED_IDR;
        }

        int codecFlags = 0;

        if (frameType == MoonBridge.FRAME_TYPE_IDR) {
            codecFlags |= MediaCodec.BUFFER_FLAG_SYNC_FRAME;

            // If we are using fused IDR frames, submit the CSD with each IDR frame
            if (fusedIdrFrame && !csdSubmittedForThisFrame) {
                putCsdIntoNextInputBuffer();
            }
        }

        // Pocketop: common-c 가 µs 로 준다 (#363). 상류 moonlight-android 는 여기서 uptime 과의 차를 한 번 잡아 더하지만,
        // Pocketop 은 callbacks.c(PocketopMonotonicUs)가 이미 System.nanoTime 의 시계로 옮겨 넘긴다 (자체 페이서·프레임 흐름 기록이 견준다)
        long timestampUs = enqueueTimeUs;
        if (timestampUs <= lastTimestampUs) {
            // We can't submit multiple buffers with the same timestamp
            // so bump it up by one before queuing
            timestampUs = lastTimestampUs + 1;
        }
        lastTimestampUs = timestampUs;

        numFramesIn++;

        // Copy data from our buffer list into the input buffer
        putIntoNextInputBuffer(decodeUnitData, 0, decodeUnitLength);

        // Pocketop: 프레임 흐름 기록 (#135). 넣기 전에 적는다: 넣은 뒤에 적으면 화면으로 보냈다는 소식이 먼저 올 수 있다
        PocketopFrameTrace pocketopTrace = pocketopFrameTrace;
        if (pocketopTrace != null) {
            pocketopTrace.queued(timestampUs, frameNumber, pocketopPcFrameTimeMs(), frameHostProcessingLatency, receiveTimeUs / 1000, System.nanoTime());
        }

        if (!queueNextInputBuffer(timestampUs, codecFlags)) {
            return MoonBridge.DR_NEED_IDR;
        }

        return MoonBridge.DR_OK;
    }

    // Pocketop: 아래 둘은 본가 bc862139 를 옮김. 머리 정보(VPS·SPS·PPS)도 입력 버퍼에 들어가는지 보고 넣는다
    private void putIntoNextInputBuffer(byte[] data, int offset, int length) {
        if (length < 0 || length > nextInputBuffer.remaining()) {
            IllegalArgumentException exception = new IllegalArgumentException(
                    "Decode unit length " + length + " too large for input buffer " + nextInputBuffer.limit());
            if (!reportedCrash) {
                reportedCrash = true;
                crashListener.notifyCrash(exception);
            }
            throw new RendererException(this, exception);
        }
        nextInputBuffer.put(data, offset, length);
    }

    private void putCsdIntoNextInputBuffer() {
        for (byte[] vpsBuffer : vpsBuffers) {
            putIntoNextInputBuffer(vpsBuffer, 0, vpsBuffer.length);
        }
        for (byte[] spsBuffer : spsBuffers) {
            putIntoNextInputBuffer(spsBuffer, 0, spsBuffer.length);
        }
        for (byte[] ppsBuffer : ppsBuffers) {
            putIntoNextInputBuffer(ppsBuffer, 0, ppsBuffer.length);
        }
    }

    private boolean replaySps() {
        if (!fetchNextInputBuffer()) {
            return false;
        }

        // Write the Annex B header
        nextInputBuffer.put(new byte[]{0x00, 0x00, 0x00, 0x01, 0x67});

        // Switch the H264 profile back to high
        savedSps.profileIdc = 100;

        // Patch the SPS constraint flags
        doProfileSpecificSpsPatching(savedSps);

        // The H264Utils.writeSPS function safely handles
        // Annex B NALUs (including NALUs with escape sequences)
        ByteBuffer escapedNalu = H264Utils.writeSPS(savedSps, 128);
        nextInputBuffer.put(escapedNalu);

        // No need for the SPS anymore
        savedSps = null;

        // Queue the new SPS
        return queueNextInputBuffer(0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
    }

    @Override
    public int getCapabilities() {
        int capabilities = 0;

        // Request the optimal number of slices per frame for this decoder
        capabilities |= MoonBridge.CAPABILITY_SLICES_PER_FRAME(optimalSlicesPerFrame);

        // Enable reference frame invalidation on supported hardware
        if (refFrameInvalidationAvc) {
            capabilities |= MoonBridge.CAPABILITY_REFERENCE_FRAME_INVALIDATION_AVC;
        }
        if (refFrameInvalidationHevc) {
            capabilities |= MoonBridge.CAPABILITY_REFERENCE_FRAME_INVALIDATION_HEVC;
        }
        if (refFrameInvalidationAv1) {
            capabilities |= MoonBridge.CAPABILITY_REFERENCE_FRAME_INVALIDATION_AV1;
        }

        // Enable direct submit on supported hardware
        if (directSubmit) {
            capabilities |= MoonBridge.CAPABILITY_DIRECT_SUBMIT;
        }

        return capabilities;
    }

    public int getAverageEndToEndLatency() {
        if (globalVideoStats.totalFramesReceived == 0) {
            return 0;
        }
        return (int)(globalVideoStats.totalTimeMs / globalVideoStats.totalFramesReceived);
    }

    public int getAverageDecoderLatency() {
        if (globalVideoStats.totalFramesReceived == 0) {
            return 0;
        }
        return (int)(globalVideoStats.decoderTimeMs / globalVideoStats.totalFramesReceived);
    }

    public Boolean performanceWasTracked() {
        return minDecodeTime < Float.MAX_VALUE;
    }

    @SuppressLint("DefaultLocale")
    public String getMinDecoderLatency() {
        return String.format("%1$.2f", minDecodeTime);
    }

    static class DecoderHungException extends RuntimeException {
        private int hangTimeMs;

        DecoderHungException(int hangTimeMs) {
            this.hangTimeMs = hangTimeMs;
        }

        public String toString() {
            String str = "";

            str += "Hang time: "+hangTimeMs+" ms"+ RendererException.DELIMITER;
            str += super.toString();

            return str;
        }
    }

    static class RendererException extends RuntimeException {
        private static final long serialVersionUID = 8985937536997012406L;
        // Pocketop: BuildConfig 를 가져오지 않았다. 로그 한 줄로 보기 좋게 릴리스 쪽 구분자로 고정
        protected static final String DELIMITER = " | ";

        private String text;

        RendererException(MediaCodecDecoderRenderer renderer, Exception e) {
            this.text = generateText(renderer, e);
        }

        public String toString() {
            return text;
        }

        private String generateText(MediaCodecDecoderRenderer renderer, Exception originalException) {
            String str;

            if (renderer.numVpsIn == 0 && renderer.numSpsIn == 0 && renderer.numPpsIn == 0) {
                str = "PreSPSError";
            }
            else if (renderer.numSpsIn > 0 && renderer.numPpsIn == 0) {
                str = "PrePPSError";
            }
            else if (renderer.numPpsIn > 0 && renderer.numFramesIn == 0) {
                str = "PreIFrameError";
            }
            else if (renderer.numFramesIn > 0 && renderer.outputFormat == null) {
                str = "PreOutputConfigError";
            }
            else if (renderer.outputFormat != null && renderer.numFramesOut == 0) {
                str = "PreOutputError";
            }
            else if (renderer.numFramesOut <= renderer.refreshRate * 30) {
                str = "EarlyOutputError";
            }
            else {
                str = "ErrorWhileStreaming";
            }

            str += "Format: "+String.format("%x", renderer.videoFormat)+DELIMITER;
            str += "AVC Decoder: "+((renderer.avcDecoder != null) ? renderer.avcDecoder.getName():"(none)")+DELIMITER;
            str += "HEVC Decoder: "+((renderer.hevcDecoder != null) ? renderer.hevcDecoder.getName():"(none)")+DELIMITER;
            str += "AV1 Decoder: "+((renderer.av1Decoder != null) ? renderer.av1Decoder.getName():"(none)")+DELIMITER;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && renderer.avcDecoder != null) {
                Range<Integer> avcWidthRange = renderer.avcDecoder.getCapabilitiesForType("video/avc").getVideoCapabilities().getSupportedWidths();
                str += "AVC supported width range: "+avcWidthRange+DELIMITER;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        Range<Double> avcFpsRange = renderer.avcDecoder.getCapabilitiesForType("video/avc").getVideoCapabilities().getAchievableFrameRatesFor(renderer.initialWidth, renderer.initialHeight);
                        str += "AVC achievable FPS range: "+avcFpsRange+DELIMITER;
                    } catch (IllegalArgumentException e) {
                        str += "AVC achievable FPS range: UNSUPPORTED!"+DELIMITER;
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && renderer.hevcDecoder != null) {
                Range<Integer> hevcWidthRange = renderer.hevcDecoder.getCapabilitiesForType("video/hevc").getVideoCapabilities().getSupportedWidths();
                str += "HEVC supported width range: "+hevcWidthRange+DELIMITER;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        Range<Double> hevcFpsRange = renderer.hevcDecoder.getCapabilitiesForType("video/hevc").getVideoCapabilities().getAchievableFrameRatesFor(renderer.initialWidth, renderer.initialHeight);
                        str += "HEVC achievable FPS range: " + hevcFpsRange + DELIMITER;
                    } catch (IllegalArgumentException e) {
                        str += "HEVC achievable FPS range: UNSUPPORTED!"+DELIMITER;
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && renderer.av1Decoder != null) {
                Range<Integer> av1WidthRange = renderer.av1Decoder.getCapabilitiesForType("video/av01").getVideoCapabilities().getSupportedWidths();
                str += "AV1 supported width range: "+av1WidthRange+DELIMITER;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        Range<Double> av1FpsRange = renderer.av1Decoder.getCapabilitiesForType("video/av01").getVideoCapabilities().getAchievableFrameRatesFor(renderer.initialWidth, renderer.initialHeight);
                        str += "AV1 achievable FPS range: " + av1FpsRange + DELIMITER;
                    } catch (IllegalArgumentException e) {
                        str += "AV1 achievable FPS range: UNSUPPORTED!"+DELIMITER;
                    }
                }
            }
            str += "Configured format: "+renderer.configuredFormat+DELIMITER;
            str += "Input format: "+renderer.inputFormat+DELIMITER;
            str += "Output format: "+renderer.outputFormat+DELIMITER;
            str += "Adaptive playback: "+renderer.adaptivePlayback+DELIMITER;
            str += "GL Renderer: "+renderer.glRenderer+DELIMITER;
            //str += "Build fingerprint: "+Build.FINGERPRINT+DELIMITER;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                str += "SOC: "+Build.SOC_MANUFACTURER+" - "+Build.SOC_MODEL+DELIMITER;
                str += "Performance class: "+Build.VERSION.MEDIA_PERFORMANCE_CLASS+DELIMITER;
                /*str += "Vendor params: ";
                List<String> params = renderer.videoDecoder.getSupportedVendorParameters();
                if (params.isEmpty()) {
                    str += "NONE";
                }
                else {
                    for (String param : params) {
                        str += param + " ";
                    }
                }
                str += DELIMITER;*/
            }
            str += "Consecutive crashes: "+renderer.consecutiveCrashCount+DELIMITER;
            str += "RFI active: "+renderer.refFrameInvalidationActive+DELIMITER;
            str += "Using modern SPS patching: "+(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)+DELIMITER;
            str += "Fused IDR frames: "+renderer.fusedIdrFrame+DELIMITER;
            str += "Video dimensions: "+renderer.initialWidth+"x"+renderer.initialHeight+DELIMITER;
            str += "FPS target: "+renderer.refreshRate+DELIMITER;
            str += "Bitrate: "+renderer.prefs.bitrate+" Kbps"+DELIMITER;
            str += "CSD stats: "+renderer.numVpsIn+", "+renderer.numSpsIn+", "+renderer.numPpsIn+DELIMITER;
            str += "Frames in-out: "+renderer.numFramesIn+", "+renderer.numFramesOut+DELIMITER;
            str += "Total frames received: "+renderer.globalVideoStats.totalFramesReceived+DELIMITER;
            str += "Total frames rendered: "+renderer.globalVideoStats.totalFramesRendered+DELIMITER;
            str += "Frame losses: "+renderer.globalVideoStats.framesLost+" in "+renderer.globalVideoStats.frameLossEvents+" loss events"+DELIMITER;
            str += "Average end-to-end client latency: "+renderer.getAverageEndToEndLatency()+"ms"+DELIMITER;
            str += "Average hardware decoder latency: "+renderer.getAverageDecoderLatency()+"ms"+DELIMITER;
            str += "Frame pacing mode: "+renderer.prefs.framePacing+DELIMITER;

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                if (originalException instanceof CodecException) {
                    CodecException ce = (CodecException) originalException;

                    str += "Diagnostic Info: "+ce.getDiagnosticInfo()+DELIMITER;
                    str += "Recoverable: "+ce.isRecoverable()+DELIMITER;
                    str += "Transient: "+ce.isTransient()+DELIMITER;

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        str += "Codec Error Code: "+ce.getErrorCode()+DELIMITER;
                    }
                }
            }

            str += originalException.toString();

            return str;
        }
    }


    private void applySurfaceFrameRate(android.view.Surface surface, int targetFps) {
        if (surface == null) return;
        try {
            // API 30+ supports Surface.setFrameRate; for older, attempt View-based call elsewhere.
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                surface.setFrameRate((float) targetFps,
                        android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
                LimeLog.info("Applied Surface frame rate: " + targetFps + " Hz");
            }
        } catch (Throwable t) {
            // best-effort
        }
    }



    private boolean isMTKDecoderName(String name) {
        if (name == null) return false;
        String n = name.toLowerCase();
        return n.startsWith("c2.mtk") || n.startsWith("omx.mtk");
    }

}