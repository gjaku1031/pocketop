/* tools/video-decode-test/fake-ndk 에 없는 NDK 의 함수. vm/video/build.sh host 가 모든 파일에 먼저 읽힌다 */
#pragma once
#include <media/NdkMediaCodec.h>
media_status_t AMediaCodec_setParameters(AMediaCodec *, const AMediaFormat *);
