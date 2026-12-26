// Pocketop: 화면이 뭉개지거나 소리가 튄 까닭을 기록에서 가르려고 common-c 의 수를 Java 로 넘긴다. 상류에 없는 파일이다.
#include <Limelight.h>

#include <jni.h>
#include <stdatomic.h>

extern atomic_uint PocketopIdrFrameRequests;   // ControlStream.c

// {PC 에 키프레임을 청한 수, 잃었다가 오류 정정(FEC)으로 되살린 영상 패킷 수}. 둘 다 연결을 시작할 때 0 이 된다
JNIEXPORT jlongArray JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_pocketopVideoCounters(JNIEnv *env, jclass clazz) {
    (void)clazz;
    RTP_VIDEO_STATS stats;
    LiGetRTPVideoStats(&stats);
    jlong v[2] = { atomic_load_explicit(&PocketopIdrFrameRequests, memory_order_relaxed), stats.packetCountFecRecovered };
    jlongArray out = (*env)->NewLongArray(env, 2);
    if (out != NULL) (*env)->SetLongArrayRegion(env, out, 0, 2, v);
    return out;
}

// {오류 정정(FEC)으로 되살린 소리 패킷 수, 되살리지 못하고 넘어간 소리 블록(20ms) 수}. 둘 다 연결을 시작할 때 0 이 된다
JNIEXPORT jlongArray JNICALL
Java_com_limelight_nvstream_jni_MoonBridge_pocketopAudioCounters(JNIEnv *env, jclass clazz) {
    (void)clazz;
    RTP_AUDIO_STATS stats;
    LiGetRTPAudioStats(&stats);
    jlong v[2] = { stats.packetCountFecRecovered, stats.packetCountFecFailed };
    jlongArray out = (*env)->NewLongArray(env, 2);
    if (out != NULL) (*env)->SetLongArrayRegion(env, out, 0, 2, v);
    return out;
}
