#pragma once
#include <stdbool.h>
#include <stdint.h>
#include <sys/types.h>
typedef enum { AMEDIA_OK = 0, AMEDIA_ERROR_UNKNOWN = -10000 } media_status_t;
typedef struct AMediaFormat AMediaFormat;
AMediaFormat *AMediaFormat_new(void);
media_status_t AMediaFormat_delete(AMediaFormat *);
void AMediaFormat_setInt32(AMediaFormat *, const char *, int32_t);
void AMediaFormat_setFloat(AMediaFormat *, const char *, float);
void AMediaFormat_setString(AMediaFormat *, const char *, const char *);
bool AMediaFormat_getInt32(AMediaFormat *, const char *, int32_t *);
bool AMediaFormat_getRect(AMediaFormat *, const char *, int32_t *, int32_t *, int32_t *, int32_t *);
bool AMediaFormat_getBuffer(AMediaFormat *, const char *, void **, size_t *);
