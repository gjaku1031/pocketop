// Pocketop 이 고친 파일 (modified for Pocketop, 2026-11 ~ 2027-01). 고친 곳은 "Pocketop:" 주석, 목록은 android/moonlight/UPSTREAM.md
// 원본: Artemis (https://github.com/ClassicOldSong/moonlight-android), GPL-3.0
#include <jni.h>

#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#include <Limelight.h>

#include <opus_multistream.h>
#include <android/log.h>

#include <cpu-features.h>

static OpusMSDecoder* Decoder;
static OPUS_MULTISTREAM_CONFIGURATION OpusConfig;

static JavaVM *JVM;
static pthread_key_t JniEnvKey;
static pthread_once_t JniEnvKeyInitOnce = PTHREAD_ONCE_INIT;
static jclass GlobalBridgeClass;
static jmethodID BridgeDrSetupMethod;
static jmethodID BridgeDrStartMethod;
static jmethodID BridgeDrStopMethod;
static jmethodID BridgeDrCleanupMethod;
static jmethodID BridgeDrSubmitDecodeUnitMethod;
static jmethodID BridgeArInitMethod;
static jmethodID BridgeArStartMethod;
static jmethodID BridgeArStopMethod;
static jmethodID BridgeArCleanupMethod;
static jmethodID BridgeArPlaySampleMethod;
static jmethodID BridgeClStageStartingMethod;
static jmethodID BridgeClStageCompleteMethod;
static jmethodID BridgeClStageFailedMethod;
static jmethodID BridgeClConnectionStartedMethod;
static jmethodID BridgeClConnectionTerminatedMethod;
static jmethodID BridgeClRumbleMethod;
static jmethodID BridgeClConnectionStatusUpdateMethod;
static jmethodID BridgeClSetHdrModeMethod;
static jmethodID BridgeClRumbleTriggersMethod;
static jmethodID BridgeClSetMotionEventStateMethod;
static jmethodID BridgeClSetControllerLEDMethod;
static jbyteArray DecodedFrameBuffer;
static jshortArray DecodedAudioBuffer;

static void DetachThread(void* context) {
    (void)context;
    (*JVM)->DetachCurrentThread(JVM);
}

static void JniEnvKeyInit(void) {
    // Create a TLS slot for the JNIEnv. We aren't in
    // a pthread during init, so we must wait until we
    // are to initialize this.
    if (pthread_key_create(&JniEnvKey, DetachThread) != 0) {
        __android_log_print(ANDROID_LOG_FATAL, "moonlight-core", "pthread_key_create failed");
        abort();
    }
}

static JNIEnv* GetThreadEnv(void) {
    JNIEnv* env = NULL;

    // First check if this is already attached to the JVM
    jint status = (*JVM)->GetEnv(JVM, (void**)&env, JNI_VERSION_1_4);
    if (status == JNI_OK) {
        return env;
    }
    if (status != JNI_EDETACHED) {
        __android_log_print(ANDROID_LOG_FATAL, "moonlight-core", "GetEnv failed: %d", status);
        return NULL;
    }

    // Create the TLS slot now that we're safely in a pthread
    pthread_once(&JniEnvKeyInitOnce, JniEnvKeyInit);

    // This is the thread's first JNI call, so attach now
    if ((*JVM)->AttachCurrentThread(JVM, &env, NULL) != JNI_OK) {
        __android_log_print(ANDROID_LOG_FATAL, "moonlight-core", "AttachCurrentThread failed");
        return NULL;
    }

    // Write our JNIEnv to TLS, so we detach before dying
    pthread_setspecific(JniEnvKey, env);

    return env;
}

static bool HandleNativeThreadException(JNIEnv* env) {
    if (!(*env)->ExceptionCheck(env)) {
        return false;
    }

    // Only detach threads that we attached via GetThreadEnv(). Clear the TLS slot
    // before detaching so a surviving thread neither reuses a stale JNIEnv* nor
    // double-detaches in DetachThread() on exit.
    pthread_once(&JniEnvKeyInitOnce, JniEnvKeyInit);
    if (pthread_getspecific(JniEnvKey) != NULL) {
        pthread_setspecific(JniEnvKey, NULL);

        // Detaching with a pending exception dispatches it to the thread's
        // UncaughtExceptionHandler on Android ART (typically crashing the app
        // with a clean Java stack trace).
        (*JVM)->DetachCurrentThread(JVM);
    }
    return true;
}

static void CallStaticVoidPreservingException(JNIEnv* env, jmethodID method) {
    jthrowable pending = (*env)->ExceptionOccurred(env);
    if (pending != NULL) {
        (*env)->ExceptionClear(env);
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, method);

    if (pending != NULL) {
        if ((*env)->ExceptionCheck(env)) {
            (*env)->ExceptionDescribe(env);
            (*env)->ExceptionClear(env);
        }
        (*env)->Throw(env, pending);
        (*env)->DeleteLocalRef(env, pending);
    }
}

void BridgeClLogMessage(const char* format, ...);

JNIEXPORT void JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_init(JNIEnv *env, jclass clazz) {
    LiSetLoggingCallback(BridgeClLogMessage);
    (*env)->GetJavaVM(env, &JVM);
    GlobalBridgeClass = (*env)->NewGlobalRef(env, (*env)->FindClass(env, "com/limelight/nvstream/jni/MoonBridge"));
    BridgeDrSetupMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeDrSetup", "(IIII)I");
    BridgeDrStartMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeDrStart", "()V");
    BridgeDrStopMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeDrStop", "()V");
    BridgeDrCleanupMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeDrCleanup", "()V");
    BridgeDrSubmitDecodeUnitMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeDrSubmitDecodeUnit", "([BIIIICJJ)I");
    BridgeArInitMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeArInit", "(III)I");
    BridgeArStartMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeArStart", "()V");
    BridgeArStopMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeArStop", "()V");
    BridgeArCleanupMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeArCleanup", "()V");
    BridgeArPlaySampleMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeArPlaySample", "([S)V");
    BridgeClStageStartingMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClStageStarting", "(I)V");
    BridgeClStageCompleteMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClStageComplete", "(I)V");
    BridgeClStageFailedMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClStageFailed", "(II)V");
    BridgeClConnectionStartedMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClConnectionStarted", "()V");
    BridgeClConnectionTerminatedMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClConnectionTerminated", "(I)V");
    BridgeClRumbleMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClRumble", "(SSS)V");
    BridgeClConnectionStatusUpdateMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClConnectionStatusUpdate", "(I)V");
    BridgeClSetHdrModeMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClSetHdrMode", "(Z[B)V");
    BridgeClRumbleTriggersMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClRumbleTriggers", "(SSS)V");
    BridgeClSetMotionEventStateMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClSetMotionEventState", "(SBS)V");
    BridgeClSetControllerLEDMethod = (*env)->GetStaticMethodID(env, clazz, "bridgeClSetControllerLED", "(SBBB)V");
}

int BridgeDrSetup(int videoFormat, int width, int height, int redrawRate, void* context, int drFlags) {
    JNIEnv* env = GetThreadEnv();
    int err;

    if (env == NULL || (*env)->ExceptionCheck(env)) {
        return -1;
    }

    err = (*env)->CallStaticIntMethod(env, GlobalBridgeClass, BridgeDrSetupMethod, videoFormat, width, height, redrawRate);
    if ((*env)->ExceptionCheck(env)) {
        // Leave the exception pending; subsequent Java-thread callbacks guard against it
        // or preserve it across teardown until returning to Java.
        return -1;
    }
    else if (err != 0) {
        return err;
    }

    // Use a 32K frame buffer that will increase if needed
    jbyteArray localBuf = (*env)->NewByteArray(env, 32768);
    if (localBuf == NULL) {
        CallStaticVoidPreservingException(env, BridgeDrCleanupMethod);
        return -1;
    }
    DecodedFrameBuffer = (*env)->NewGlobalRef(env, localBuf);
    (*env)->DeleteLocalRef(env, localBuf);
    if (DecodedFrameBuffer == NULL) {
        CallStaticVoidPreservingException(env, BridgeDrCleanupMethod);
        return -1;
    }

    return 0;
}

void BridgeDrStart(void) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL || (*env)->ExceptionCheck(env)) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeDrStartMethod);
}

void BridgeDrStop(void) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    CallStaticVoidPreservingException(env, BridgeDrStopMethod);
}

void BridgeDrCleanup(void) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    (*env)->DeleteGlobalRef(env, DecodedFrameBuffer);
    DecodedFrameBuffer = NULL;

    CallStaticVoidPreservingException(env, BridgeDrCleanupMethod);
}

// Pocketop: 스트림 PC 가 프레임에 찍은 시각(RTP 타임스탬프를 ms 로, PC 의 캡처 시계)을 디코더 쪽 프레임 흐름 기록이
// 읽게 둔다 (#135 끊김 진단). 상류는 이 값을 Java 로 넘기지 않는다. 쓰는 곳도 읽는 곳도 submitDecodeUnit 을
// 부르는 스레드 하나다 (Java 쪽은 그 호출 안에서만 읽는다).
// common-c 는 #363 부터 이 값을 µs(presentationTimeUs)로 준다. Java 쪽은 ms 그대로 받는다.
static uint64_t PocketopPcFrameTimeMs;

// Pocketop: common-c 의 시각(receiveTimeUs·enqueueTimeUs)을 System.nanoTime 과 같은 시계(CLOCK_MONOTONIC, µs)로 옮긴다 (#363).
// common-c 는 #363 부터 CLOCK_MONOTONIC_RAW 를 라이브러리가 처음 시각을 잰 때부터 세서 준다 (전에는 CLOCK_MONOTONIC 그대로의 ms).
// 디코더 타임스탬프·자체 페이서·프레임 흐름 기록은 이 값을 System.nanoTime 과 견준다. 상류 moonlight-android 는 Java 에서
// 첫 프레임 때 uptimeMillis 와의 차를 한 번 잡아 쓰지만(ms 정밀도, 두 시계가 벌어지는 만큼 밀림), 여기서는 프레임마다
// "지금"을 두 시계로 재서 그 프레임이 얼마나 지났는지(µs)만 옮긴다.
static jlong PocketopMonotonicUs(uint64_t commonNowUs, jlong monoNowUs, uint64_t commonUs) {
    return monoNowUs - (jlong)(commonNowUs - commonUs);
}

JNIEXPORT jlong JNICALL
Java_com_limelight_binding_video_MediaCodecDecoderRenderer_pocketopPcFrameTimeMs(JNIEnv *env, jclass clazz) {
    return (jlong)PocketopPcFrameTimeMs;
}

int BridgeDrSubmitDecodeUnit(PDECODE_UNIT decodeUnit) {
    JNIEnv* env = GetThreadEnv();
    int ret;

    // Pocketop: 위 PocketopPcFrameTimeMs
    PocketopPcFrameTimeMs = decodeUnit->presentationTimeUs / 1000;

    // Pocketop: 위 PocketopMonotonicUs. common-c 의 "지금"을 CLOCK_MONOTONIC 두 번 사이에 재고 그 가운데 값을 짝으로 쓴다:
    // 재는 사이에 스레드가 밀려나도 옮긴 시각이 한쪽으로 밀리지 않게 (늦게 잡히면 frameAgeNs 가 커져 페이서가 프레임을 버린다)
    struct timespec pocketopMonoBefore, pocketopMonoAfter;
    clock_gettime(CLOCK_MONOTONIC, &pocketopMonoBefore);
    uint64_t pocketopCommonNowUs = LiGetMicroseconds();
    clock_gettime(CLOCK_MONOTONIC, &pocketopMonoAfter);
    jlong pocketopMonoBeforeUs = (jlong)pocketopMonoBefore.tv_sec * 1000000 + pocketopMonoBefore.tv_nsec / 1000;
    jlong pocketopMonoAfterUs = (jlong)pocketopMonoAfter.tv_sec * 1000000 + pocketopMonoAfter.tv_nsec / 1000;
    jlong pocketopMonoNowUs = pocketopMonoBeforeUs + (pocketopMonoAfterUs - pocketopMonoBeforeUs) / 2;
    jlong receiveTimeUs = PocketopMonotonicUs(pocketopCommonNowUs, pocketopMonoNowUs, decodeUnit->receiveTimeUs);
    jlong enqueueTimeUs = PocketopMonotonicUs(pocketopCommonNowUs, pocketopMonoNowUs, decodeUnit->enqueueTimeUs);

    if (env == NULL) {
        return DR_OK;
    }

    // Increase the size of our frame data buffer if our frame won't fit
    if ((*env)->GetArrayLength(env, DecodedFrameBuffer) < decodeUnit->fullLength) {
        jbyteArray newLocalBuf = (*env)->NewByteArray(env, decodeUnit->fullLength);
        if (newLocalBuf == NULL) {
            HandleNativeThreadException(env);
            return DR_OK;
        }
        jbyteArray newGlobalBuf = (*env)->NewGlobalRef(env, newLocalBuf);
        (*env)->DeleteLocalRef(env, newLocalBuf);
        if (newGlobalBuf == NULL) {
            HandleNativeThreadException(env);
            return DR_OK;
        }
        (*env)->DeleteGlobalRef(env, DecodedFrameBuffer);
        DecodedFrameBuffer = newGlobalBuf;
    }

    PLENTRY currentEntry;
    int offset;

    currentEntry = decodeUnit->bufferList;
    offset = 0;
    while (currentEntry != NULL) {
        // Submit parameter set NALUs separately from picture data
        if (currentEntry->bufferType != BUFFER_TYPE_PICDATA) {
            // Use the beginning of the buffer each time since this is a separate
            // invocation of the decoder each time.
            (*env)->SetByteArrayRegion(env, DecodedFrameBuffer, 0, currentEntry->length, (jbyte*)currentEntry->data);

            ret = (*env)->CallStaticIntMethod(env, GlobalBridgeClass, BridgeDrSubmitDecodeUnitMethod,
                                              DecodedFrameBuffer, currentEntry->length, currentEntry->bufferType,
                                              decodeUnit->frameNumber, decodeUnit->frameType, (jchar)decodeUnit->frameHostProcessingLatency,
                                              receiveTimeUs, enqueueTimeUs); // Pocketop: 위 PocketopMonotonicUs
            if (HandleNativeThreadException(env)) {
                return DR_OK;
            }
            else if (ret != DR_OK) {
                return ret;
            }
        }
        else {
            (*env)->SetByteArrayRegion(env, DecodedFrameBuffer, offset, currentEntry->length, (jbyte*)currentEntry->data);
            offset += currentEntry->length;
        }

        currentEntry = currentEntry->next;
    }

    ret = (*env)->CallStaticIntMethod(env, GlobalBridgeClass, BridgeDrSubmitDecodeUnitMethod,
                                       DecodedFrameBuffer, offset, BUFFER_TYPE_PICDATA,
                                       decodeUnit->frameNumber, decodeUnit->frameType, (jchar)decodeUnit->frameHostProcessingLatency,
                                       receiveTimeUs, enqueueTimeUs); // Pocketop: 위 PocketopMonotonicUs
    if (HandleNativeThreadException(env)) {
        return DR_OK;
    }
    else {
        return ret;
    }
}

int BridgeArInit(int audioConfiguration, POPUS_MULTISTREAM_CONFIGURATION opusConfig, void* context, int flags) {
    JNIEnv* env = GetThreadEnv();
    int err;

    if (env == NULL || (*env)->ExceptionCheck(env)) {
        return -1;
    }

    err = (*env)->CallStaticIntMethod(env, GlobalBridgeClass, BridgeArInitMethod, audioConfiguration, opusConfig->sampleRate, opusConfig->samplesPerFrame);
    if ((*env)->ExceptionCheck(env)) {
        // Leave the exception pending; subsequent Java-thread callbacks guard against it
        // or preserve it across teardown until returning to Java.
        err = -1;
    }
    if (err == 0) {
        memcpy(&OpusConfig, opusConfig, sizeof(*opusConfig));
        Decoder = opus_multistream_decoder_create(opusConfig->sampleRate,
                                                  opusConfig->channelCount,
                                                  opusConfig->streams,
                                                  opusConfig->coupledStreams,
                                                  opusConfig->mapping,
                                                  &err);
        if (Decoder == NULL) {
            CallStaticVoidPreservingException(env, BridgeArCleanupMethod);
            return -1;
        }

        // We know ahead of time what the buffer size will be for decoded audio, so pre-allocate it
        jshortArray localBuf = (*env)->NewShortArray(env, opusConfig->channelCount * opusConfig->samplesPerFrame);
        if (localBuf == NULL) {
            opus_multistream_decoder_destroy(Decoder);
            Decoder = NULL;
            CallStaticVoidPreservingException(env, BridgeArCleanupMethod);
            return -1;
        }
        DecodedAudioBuffer = (*env)->NewGlobalRef(env, localBuf);
        (*env)->DeleteLocalRef(env, localBuf);
        if (DecodedAudioBuffer == NULL) {
            opus_multistream_decoder_destroy(Decoder);
            Decoder = NULL;
            CallStaticVoidPreservingException(env, BridgeArCleanupMethod);
            return -1;
        }
    }

    return err;
}

void BridgeArStart(void) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL || (*env)->ExceptionCheck(env)) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeArStartMethod);
}

void BridgeArStop(void) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    CallStaticVoidPreservingException(env, BridgeArStopMethod);
}

void BridgeArCleanup() {
    JNIEnv* env = GetThreadEnv();

    opus_multistream_decoder_destroy(Decoder);
    Decoder = NULL;

    if (env == NULL) {
        return;
    }

    (*env)->DeleteGlobalRef(env, DecodedAudioBuffer);
    DecodedAudioBuffer = NULL;

    CallStaticVoidPreservingException(env, BridgeArCleanupMethod);
}

void BridgeArDecodeAndPlaySample(char* sampleData, int sampleLength) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    jshort* decodedData = (*env)->GetPrimitiveArrayCritical(env, DecodedAudioBuffer, NULL);
    if (decodedData == NULL) {
        HandleNativeThreadException(env);
        return;
    }

    int decodeLen = opus_multistream_decode(Decoder,
                                            (const unsigned char*)sampleData,
                                            sampleLength,
                                            decodedData,
                                            OpusConfig.samplesPerFrame,
                                            0);
    if (decodeLen > 0) {
        // We must release the array elements before making further JNI calls
        (*env)->ReleasePrimitiveArrayCritical(env, DecodedAudioBuffer, decodedData, 0);

        (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeArPlaySampleMethod, DecodedAudioBuffer);
        HandleNativeThreadException(env);
    }
    else {
        // We can abort here to avoid the copy back since no data was modified
        (*env)->ReleasePrimitiveArrayCritical(env, DecodedAudioBuffer, decodedData, JNI_ABORT);
    }
}

void BridgeClStageStarting(int stage) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL || (*env)->ExceptionCheck(env)) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClStageStartingMethod, stage);
}

void BridgeClStageComplete(int stage) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL || (*env)->ExceptionCheck(env)) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClStageCompleteMethod, stage);
}

void BridgeClStageFailed(int stage, int errorCode) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL || (*env)->ExceptionCheck(env)) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClStageFailedMethod, stage, errorCode);
}

void BridgeClConnectionStarted(void) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL || (*env)->ExceptionCheck(env)) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClConnectionStartedMethod);
}

void BridgeClConnectionTerminated(int errorCode) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClConnectionTerminatedMethod, errorCode);
    HandleNativeThreadException(env);
}

void BridgeClRumble(unsigned short controllerNumber, unsigned short lowFreqMotor, unsigned short highFreqMotor) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    // The seemingly redundant short casts are required in order to convert the unsigned short to a signed short.
    // If we leave it as an unsigned short, CheckJNI will fail when the value exceeds 32767. The cast itself is
    // fine because the Java code treats the value as unsigned even though it's stored in a signed type.
    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClRumbleMethod, (jshort)controllerNumber, (jshort)lowFreqMotor, (jshort)highFreqMotor);
    HandleNativeThreadException(env);
}

void BridgeClConnectionStatusUpdate(int connectionStatus) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClConnectionStatusUpdateMethod, connectionStatus);
    HandleNativeThreadException(env);
}

void BridgeClSetHdrMode(bool enabled) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    jbyteArray hdrMetadataByteArray = NULL;
    SS_HDR_METADATA hdrMetadata;

    // Check if HDR metadata was provided
    if (enabled && LiGetHdrMetadata(&hdrMetadata)) {
        hdrMetadataByteArray = (*env)->NewByteArray(env, sizeof(SS_HDR_METADATA));
        if (hdrMetadataByteArray == NULL) {
            HandleNativeThreadException(env);
            return;
        }
        (*env)->SetByteArrayRegion(env, hdrMetadataByteArray, 0, sizeof(SS_HDR_METADATA), (jbyte*)&hdrMetadata);
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClSetHdrModeMethod, (jboolean)(enabled ? JNI_TRUE : JNI_FALSE), hdrMetadataByteArray);
    if (hdrMetadataByteArray != NULL) {
        (*env)->DeleteLocalRef(env, hdrMetadataByteArray);
    }
    HandleNativeThreadException(env);
}

void BridgeClRumbleTriggers(unsigned short controllerNumber, unsigned short leftTrigger, unsigned short rightTrigger) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    // The seemingly redundant short casts are required in order to convert the unsigned short to a signed short.
    // If we leave it as an unsigned short, CheckJNI will fail when the value exceeds 32767. The cast itself is
    // fine because the Java code treats the value as unsigned even though it's stored in a signed type.
    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClRumbleTriggersMethod, (jshort)controllerNumber, (jshort)leftTrigger, (jshort)rightTrigger);
    HandleNativeThreadException(env);
}

void BridgeClSetMotionEventState(uint16_t controllerNumber, uint8_t motionType, uint16_t reportRateHz) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClSetMotionEventStateMethod, (jshort)controllerNumber, (jbyte)motionType, (jshort)reportRateHz);
    HandleNativeThreadException(env);
}

void BridgeClSetControllerLED(uint16_t controllerNumber, uint8_t r, uint8_t g, uint8_t b) {
    JNIEnv* env = GetThreadEnv();

    if (env == NULL) {
        return;
    }

    // These jbyte casts are necessary to satisfy CheckJNI
    (*env)->CallStaticVoidMethod(env, GlobalBridgeClass, BridgeClSetControllerLEDMethod, (jshort)controllerNumber, (jbyte)r, (jbyte)g, (jbyte)b);
    HandleNativeThreadException(env);
}

void BridgeClLogMessage(const char* format, ...) {
    va_list va;
    va_start(va, format);
    __android_log_vprint(ANDROID_LOG_INFO, "moonlight-common-c", format, va);
    va_end(va);
}

static DECODER_RENDERER_CALLBACKS BridgeVideoRendererCallbacks = {
        .setup = BridgeDrSetup,
        .start = BridgeDrStart,
        .stop = BridgeDrStop,
        .cleanup = BridgeDrCleanup,
        .submitDecodeUnit = BridgeDrSubmitDecodeUnit,
};

static AUDIO_RENDERER_CALLBACKS BridgeAudioRendererCallbacks = {
        .init = BridgeArInit,
        .start = BridgeArStart,
        .stop = BridgeArStop,
        .cleanup = BridgeArCleanup,
        .decodeAndPlaySample = BridgeArDecodeAndPlaySample,
        .capabilities = CAPABILITY_SUPPORTS_ARBITRARY_AUDIO_DURATION
};

static CONNECTION_LISTENER_CALLBACKS BridgeConnListenerCallbacks = {
        .stageStarting = BridgeClStageStarting,
        .stageComplete = BridgeClStageComplete,
        .stageFailed = BridgeClStageFailed,
        .connectionStarted = BridgeClConnectionStarted,
        .connectionTerminated = BridgeClConnectionTerminated,
        .rumble = BridgeClRumble,
        .connectionStatusUpdate = BridgeClConnectionStatusUpdate,
        .setHdrMode = BridgeClSetHdrMode,
        .rumbleTriggers = BridgeClRumbleTriggers,
        .setMotionEventState = BridgeClSetMotionEventState,
        .setControllerLED = BridgeClSetControllerLED,
};

static bool
hasFastAes() {
    if (android_getCpuCount() <= 2) {
        return false;
    }

    switch (android_getCpuFamily()) {
        case ANDROID_CPU_FAMILY_ARM:
            return !!(android_getCpuFeatures() & ANDROID_CPU_ARM_FEATURE_AES);
        case ANDROID_CPU_FAMILY_ARM64:
            return !!(android_getCpuFeatures() & ANDROID_CPU_ARM64_FEATURE_AES);
        case ANDROID_CPU_FAMILY_X86:
        case ANDROID_CPU_FAMILY_X86_64:
            return !!(android_getCpuFeatures() & ANDROID_CPU_X86_FEATURE_AES_NI);
        case ANDROID_CPU_FAMILY_MIPS:
        case ANDROID_CPU_FAMILY_MIPS64:
            return false;
        default:
            // Assume new architectures will all have crypto acceleration (RISC-V will)
            return true;
    }
}

JNIEXPORT jint JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_startConnection(JNIEnv *env, jclass clazz,
                                                           jstring address, jstring appVersion, jstring gfeVersion,
                                                           jstring rtspSessionUrl, jint serverCodecModeSupport,
                                                           jint width, jint height, jint fps,
                                                           jint bitrate, jint packetSize, jint streamingRemotely,
                                                           jint audioConfiguration, jint supportedVideoFormats,
                                                           jint clientRefreshRateX100,
                                                           jbyteArray riAesKey, jbyteArray riAesIv,
                                                           jint videoCapabilities,
                                                           jint colorSpace, jint colorRange) {
    SERVER_INFORMATION serverInfo = {
            .address = (*env)->GetStringUTFChars(env, address, 0),
            .serverInfoAppVersion = (*env)->GetStringUTFChars(env, appVersion, 0),
            .serverInfoGfeVersion = gfeVersion ? (*env)->GetStringUTFChars(env, gfeVersion, 0) : NULL,
            .rtspSessionUrl = rtspSessionUrl ? (*env)->GetStringUTFChars(env, rtspSessionUrl, 0) : NULL,
            .serverCodecModeSupport = serverCodecModeSupport,
    };
    STREAM_CONFIGURATION streamConfig = {
            .width = width,
            .height = height,
            .fps = fps,
            .bitrate = bitrate,
            .packetSize = packetSize,
            .streamingRemotely = streamingRemotely,
            .audioConfiguration = audioConfiguration,
            .supportedVideoFormats = supportedVideoFormats,
            .clientRefreshRateX100 = clientRefreshRateX100,
            .encryptionFlags = ENCFLG_AUDIO,
            .colorSpace = colorSpace,
            .colorRange = colorRange
    };

    jbyte* riAesKeyBuf = (*env)->GetByteArrayElements(env, riAesKey, NULL);
    memcpy(streamConfig.remoteInputAesKey, riAesKeyBuf, sizeof(streamConfig.remoteInputAesKey));
    (*env)->ReleaseByteArrayElements(env, riAesKey, riAesKeyBuf, JNI_ABORT);

    jbyte* riAesIvBuf = (*env)->GetByteArrayElements(env, riAesIv, NULL);
    memcpy(streamConfig.remoteInputAesIv, riAesIvBuf, sizeof(streamConfig.remoteInputAesIv));
    (*env)->ReleaseByteArrayElements(env, riAesIv, riAesIvBuf, JNI_ABORT);

    BridgeVideoRendererCallbacks.capabilities = videoCapabilities;

    // Enable all encryption features if the platform has fast AES support
    if (hasFastAes()) {
        streamConfig.encryptionFlags = ENCFLG_ALL;
    }

    int ret = LiStartConnection(&serverInfo,
                                &streamConfig,
                                &BridgeConnListenerCallbacks,
                                &BridgeVideoRendererCallbacks,
                                &BridgeAudioRendererCallbacks,
                                NULL, 0,
                                NULL, 0);

    (*env)->ReleaseStringUTFChars(env, address, serverInfo.address);
    (*env)->ReleaseStringUTFChars(env, appVersion, serverInfo.serverInfoAppVersion);
    if (gfeVersion != NULL) {
        (*env)->ReleaseStringUTFChars(env, gfeVersion, serverInfo.serverInfoGfeVersion);
    }
    if (rtspSessionUrl != NULL) {
        (*env)->ReleaseStringUTFChars(env, rtspSessionUrl, serverInfo.rtspSessionUrl);
    }

    return ret;
}