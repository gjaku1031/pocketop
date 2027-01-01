#pragma once
#include "NdkMediaFormat.h"
#define AMEDIACODEC_INFO_TRY_AGAIN_LATER -1
#define AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED -2
#define AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED -3
typedef struct AMediaCodec AMediaCodec;
typedef struct { int32_t offset, size; int64_t presentationTimeUs; uint32_t flags; } AMediaCodecBufferInfo;
AMediaCodec *AMediaCodec_createCodecByName(const char *);
AMediaCodec *AMediaCodec_createDecoderByType(const char *);
AMediaCodec *AMediaCodec_createEncoderByType(const char *);
media_status_t AMediaCodec_delete(AMediaCodec *);
media_status_t AMediaCodec_configure(AMediaCodec *, const AMediaFormat *, void *, void *, uint32_t);
media_status_t AMediaCodec_start(AMediaCodec *);
media_status_t AMediaCodec_stop(AMediaCodec *);
media_status_t AMediaCodec_flush(AMediaCodec *);
ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *, int64_t);
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *, size_t, size_t *);
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *, size_t, off_t, size_t, uint64_t, uint32_t);
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *, AMediaCodecBufferInfo *, int64_t);
uint8_t *AMediaCodec_getOutputBuffer(AMediaCodec *, size_t, size_t *);
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *, size_t, bool);
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *);
AMediaFormat *AMediaCodec_getBufferFormat(AMediaCodec *, size_t);
AMediaFormat *AMediaCodec_getInputFormat(AMediaCodec *);
media_status_t AMediaCodec_getName(AMediaCodec *, char **);
void AMediaCodec_releaseName(AMediaCodec *, char *);
