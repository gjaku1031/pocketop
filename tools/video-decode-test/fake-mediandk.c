/* link-test.sh 의 MediaCodec 흉내: 넣은 장마다 한 가지 색(Y 90, U 60, V 200)의 NV12 한 장을 같은 PTS 로 낸다.
 * 영상의 속은 보지 않는다. 나온 그림이 이 색이면 프로그램 → 드라이버 → 소켓 → 데몬을 지나온 것이다 */
#include <media/NdkMediaCodec.h>
#include <errno.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

enum { SLOTS = 16, IN = 4 << 20, CONFIG = 2, END = 4 };
struct AMediaFormat { int32_t w, h; };
struct AMediaCodec {
  pthread_mutex_t m; pthread_cond_t c;
  int32_t w, h; int told, busy[SLOTS], head, count;
  AMediaCodecBufferInfo out[SLOTS];
  uint8_t *in[SLOTS], *picture;
};

AMediaFormat *AMediaFormat_new(void) { return calloc(1, sizeof(AMediaFormat)); }
media_status_t AMediaFormat_delete(AMediaFormat *f) { free(f); return AMEDIA_OK; }
void AMediaFormat_setFloat(AMediaFormat *f, const char *k, float v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setString(AMediaFormat *f, const char *k, const char *v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setInt32(AMediaFormat *f, const char *k, int32_t v) {
  if (!strcmp(k, "width")) f->w = v;
  if (!strcmp(k, "height")) f->h = v;
}
bool AMediaFormat_getInt32(AMediaFormat *f, const char *k, int32_t *v) {
  if (!strcmp(k, "width") || !strcmp(k, "stride")) *v = f->w;
  else if (!strcmp(k, "height") || !strcmp(k, "slice-height")) *v = f->h;
  else if (!strcmp(k, "color-format")) *v = 21;   /* COLOR_FormatYUV420SemiPlanar */
  else return false;
  return true;
}
bool AMediaFormat_getRect(AMediaFormat *f, const char *k, int32_t *l, int32_t *t, int32_t *r, int32_t *b) {
  (void)k; *l = *t = 0; *r = f->w - 1; *b = f->h - 1;
  return true;
}

AMediaCodec *AMediaCodec_createDecoderByType(const char *mime) {
  (void)mime;
  AMediaCodec *c = calloc(1, sizeof *c);
  pthread_mutex_init(&c->m, NULL); pthread_cond_init(&c->c, NULL);
  for (int i = 0; i < SLOTS; i++) c->in[i] = malloc(IN);
  return c;
}
AMediaCodec *AMediaCodec_createCodecByName(const char *name) { return AMediaCodec_createDecoderByType(name); }
AMediaCodec *AMediaCodec_createEncoderByType(const char *mime) { (void)mime; return NULL; }
media_status_t AMediaCodec_delete(AMediaCodec *c) {
  for (int i = 0; i < SLOTS; i++) free(c->in[i]);
  free(c->picture); free(c);
  return AMEDIA_OK;
}
media_status_t AMediaCodec_configure(AMediaCodec *c, const AMediaFormat *f, void *s, void *d, uint32_t flags) {
  (void)s; (void)d; (void)flags;
  c->w = f->w; c->h = f->h;
  size_t y = (size_t)c->w * c->h;
  c->picture = malloc(y * 3 / 2);
  memset(c->picture, 90, y);
  for (size_t i = 0; i < y / 2; i++) c->picture[y + i] = i % 2 ? 200 : 60;
  return AMEDIA_OK;
}
media_status_t AMediaCodec_start(AMediaCodec *c) { (void)c; return AMEDIA_OK; }
media_status_t AMediaCodec_stop(AMediaCodec *c) { (void)c; return AMEDIA_OK; }
media_status_t AMediaCodec_flush(AMediaCodec *c) {
  pthread_mutex_lock(&c->m); c->count = 0; memset(c->busy, 0, sizeof c->busy); pthread_mutex_unlock(&c->m);
  return AMEDIA_OK;
}
/* us 만큼 기다린다. 잠근 채로 부른다 */
static int waits(AMediaCodec *c, struct timespec *until) { return pthread_cond_timedwait(&c->c, &c->m, until) != ETIMEDOUT; }
static struct timespec after(int64_t us) {
  struct timespec t; clock_gettime(CLOCK_REALTIME, &t);
  int64_t n = t.tv_nsec + us * 1000; t.tv_sec += n / 1000000000; t.tv_nsec = n % 1000000000;
  return t;
}
ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *c, int64_t us) {
  struct timespec until = after(us);
  ssize_t got = AMEDIACODEC_INFO_TRY_AGAIN_LATER;
  pthread_mutex_lock(&c->m);
  do {
    if (c->count < SLOTS) for (int i = 0; i < SLOTS && got < 0; i++) if (!c->busy[i]) { c->busy[i] = 1; got = i; }
  } while (got < 0 && waits(c, &until));
  pthread_mutex_unlock(&c->m);
  return got;
}
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t i, size_t *cap) { *cap = IN; return c->in[i]; }
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t i, off_t o, size_t size, uint64_t pts, uint32_t flags) {
  (void)o;
  pthread_mutex_lock(&c->m);
  c->busy[i] = 0;
  if (!(flags & CONFIG) && (size || flags & END) && c->count < SLOTS)
    c->out[(c->head + c->count++) % SLOTS] = (AMediaCodecBufferInfo){0, size ? c->w * c->h * 3 / 2 : 0, (int64_t)pts, flags & END};
  pthread_cond_broadcast(&c->c); pthread_mutex_unlock(&c->m);
  return AMEDIA_OK;
}
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, int64_t us) {
  struct timespec until = after(us);
  ssize_t got = AMEDIACODEC_INFO_TRY_AGAIN_LATER;
  pthread_mutex_lock(&c->m);
  while (!c->count && waits(c, &until)) { }
  if (c->count && !c->told) { c->told = 1; got = AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED; }
  else if (c->count) { *info = c->out[c->head]; c->head = (c->head + 1) % SLOTS; c->count--; got = 0; pthread_cond_broadcast(&c->c); }
  pthread_mutex_unlock(&c->m);
  return got;
}
uint8_t *AMediaCodec_getOutputBuffer(AMediaCodec *c, size_t i, size_t *size) { (void)i; *size = (size_t)c->w * c->h * 3 / 2; return c->picture; }
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t i, bool r) { (void)c; (void)i; (void)r; return AMEDIA_OK; }
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c) { AMediaFormat *f = AMediaFormat_new(); f->w = c->w; f->h = c->h; return f; }
AMediaFormat *AMediaCodec_getInputFormat(AMediaCodec *c) { return AMediaCodec_getOutputFormat(c); }
media_status_t AMediaCodec_getName(AMediaCodec *c, char **n) { (void)c; *n = strdup("fake.decoder"); return AMEDIA_OK; }
void AMediaCodec_releaseName(AMediaCodec *c, char *n) { (void)c; free(n); }
