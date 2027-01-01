/* 서버 시험용 MediaCodec: libavcodec 으로 정말 푼다 (CPU, 한 스레드씩) */
#include <media/NdkMediaCodec.h>
#include <errno.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <time.h>
#include <libavcodec/avcodec.h>
enum { SLOTS = 8, IN = 8 << 20, CONFIG = 2, END = 4, OUTS = 64 };
struct AMediaFormat { int32_t w, h; };
struct AMediaCodec {
  pthread_mutex_t m; pthread_cond_t c; int w, h, told, busy[SLOTS]; uint8_t *in[SLOTS];
  AVCodecContext *av; AVPacket *pkt; AVFrame *fr; uint8_t *head; int headlen;
  struct { AMediaCodecBufferInfo i; uint8_t *p; int out; } q[OUTS]; unsigned rd, wr;
};
AMediaFormat *AMediaFormat_new(void) { return calloc(1, sizeof(AMediaFormat)); }
media_status_t AMediaFormat_delete(AMediaFormat *f) { free(f); return AMEDIA_OK; }
void AMediaFormat_setFloat(AMediaFormat *f, const char *k, float v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setString(AMediaFormat *f, const char *k, const char *v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setInt32(AMediaFormat *f, const char *k, int32_t v) { if (!strcmp(k, "width")) f->w = v; if (!strcmp(k, "height")) f->h = v; }
bool AMediaFormat_getInt32(AMediaFormat *f, const char *k, int32_t *v) {
  if (!strcmp(k, "width") || !strcmp(k, "stride")) *v = f->w; else if (!strcmp(k, "height") || !strcmp(k, "slice-height")) *v = f->h;
  else if (!strcmp(k, "color-format")) *v = 21; else return false; return true; }
bool AMediaFormat_getRect(AMediaFormat *f, const char *k, int32_t *l, int32_t *t, int32_t *r, int32_t *b) { (void)k; *l = *t = 0; *r = f->w - 1; *b = f->h - 1; return true; }
AMediaCodec *AMediaCodec_createDecoderByType(const char *mime) {
  AMediaCodec *c = calloc(1, sizeof *c); pthread_mutex_init(&c->m, NULL); pthread_cond_init(&c->c, NULL);
  for (int i = 0; i < SLOTS; i++) c->in[i] = malloc(IN);
  const char *n = strstr(mime, "avc") ? "h264" : strstr(mime, "hevc") ? "hevc" : strstr(mime, "vp9") ? "vp9" : "libdav1d";
  const AVCodec *k = avcodec_find_decoder_by_name(n); fprintf(stderr, "lavc: %s -> %s\n", mime, k ? k->name : "없음"); if (!k) return NULL;
  c->av = avcodec_alloc_context3(k); c->av->thread_count = 1; c->av->flags |= AV_CODEC_FLAG_COPY_OPAQUE; c->pkt = av_packet_alloc(); c->fr = av_frame_alloc();
  if (avcodec_open2(c->av, k, NULL) < 0) return NULL;
  return c;
}
AMediaCodec *AMediaCodec_createCodecByName(const char *n) { return AMediaCodec_createDecoderByType(n); }
AMediaCodec *AMediaCodec_createEncoderByType(const char *m) { (void)m; return NULL; }
media_status_t AMediaCodec_delete(AMediaCodec *c) { for (int i = 0; i < SLOTS; i++) free(c->in[i]); avcodec_free_context(&c->av); av_packet_free(&c->pkt); av_frame_free(&c->fr); free(c); return AMEDIA_OK; }
media_status_t AMediaCodec_configure(AMediaCodec *c, const AMediaFormat *f, void *s, void *d, uint32_t g) { (void)s; (void)d; (void)g; c->w = f->w; c->h = f->h; return AMEDIA_OK; }
media_status_t AMediaCodec_start(AMediaCodec *c) { (void)c; return AMEDIA_OK; }
media_status_t AMediaCodec_stop(AMediaCodec *c) { (void)c; return AMEDIA_OK; }
media_status_t AMediaCodec_flush(AMediaCodec *c) { pthread_mutex_lock(&c->m); avcodec_flush_buffers(c->av); c->rd = c->wr; memset(c->busy, 0, sizeof c->busy); pthread_mutex_unlock(&c->m); return AMEDIA_OK; }
static struct timespec after(int64_t us) { struct timespec t; clock_gettime(CLOCK_REALTIME, &t); int64_t n = t.tv_nsec + us * 1000; t.tv_sec += n / 1000000000; t.tv_nsec = n % 1000000000; return t; }
static int waits(AMediaCodec *c, struct timespec *u) { return pthread_cond_timedwait(&c->c, &c->m, u) != ETIMEDOUT; }
ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *c, int64_t us) {
  struct timespec u = after(us); ssize_t got = AMEDIACODEC_INFO_TRY_AGAIN_LATER; pthread_mutex_lock(&c->m);
  do { if (c->wr - c->rd < 12) for (int i = 0; i < SLOTS && got < 0; i++) if (!c->busy[i]) { c->busy[i] = 1; got = i; } } while (got < 0 && waits(c, &u));
  pthread_mutex_unlock(&c->m); return got; }
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t i, size_t *cap) { *cap = IN; return c->in[i]; }
static void take(AMediaCodec *c) {
  while (avcodec_receive_frame(c->av, c->fr) == 0 && c->wr - c->rd < OUTS) {
    AVFrame *f = c->fr; int w = f->width, h = f->height; uint8_t *p = malloc(w * h * 3 / 2 + 2 * w);
    c->w = w; c->h = h;
    for (int y = 0; y < h; y++) memcpy(p + y * w, f->data[0] + y * f->linesize[0], w);
    for (int y = 0; y < h / 2; y++) for (int x = 0; x < w / 2; x++) { p[(h + y) * w + 2 * x] = f->data[1][y * f->linesize[1] + x]; p[(h + y) * w + 2 * x + 1] = f->data[2][y * f->linesize[2] + x]; }
    c->q[c->wr % OUTS].i = (AMediaCodecBufferInfo){0, w * h * 3 / 2, f->pts, 0}; c->q[c->wr % OUTS].p = p; c->wr++; av_frame_unref(f);
  } }
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t i, off_t o, size_t size, uint64_t pts, uint32_t fl) {
  (void)o; pthread_mutex_lock(&c->m);
  if (fl & CONFIG) { c->head = realloc(c->head, c->headlen + size); memcpy(c->head + c->headlen, c->in[i], size); c->headlen += size; }
  else { if (size) { av_new_packet(c->pkt, c->headlen + size); memcpy(c->pkt->data, c->head, c->headlen); memcpy(c->pkt->data + c->headlen, c->in[i], size); c->headlen = 0;
      c->pkt->pts = pts; int r = avcodec_send_packet(c->av, c->pkt); if (r < 0) fprintf(stderr, "lavc: send %d\n", r); av_packet_unref(c->pkt); take(c); }
    if (fl & END) { avcodec_send_packet(c->av, NULL); take(c); c->q[c->wr % OUTS].i = (AMediaCodecBufferInfo){0, 0, (int64_t)pts, END}; c->q[c->wr % OUTS].p = NULL; c->wr++; } }
  c->busy[i] = 0; pthread_cond_broadcast(&c->c); pthread_mutex_unlock(&c->m); return AMEDIA_OK; }
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, int64_t us) {
  struct timespec u = after(us); ssize_t got = AMEDIACODEC_INFO_TRY_AGAIN_LATER; pthread_mutex_lock(&c->m);
  while (c->rd == c->wr && waits(c, &u)) { }
  if (c->rd != c->wr) { if (!c->told) { c->told = 1; got = AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED; } else { got = c->rd % OUTS; *info = c->q[got].i; c->rd++; pthread_cond_broadcast(&c->c); } }
  pthread_mutex_unlock(&c->m); return got; }
uint8_t *AMediaCodec_getOutputBuffer(AMediaCodec *c, size_t i, size_t *s) { *s = (size_t)c->w * c->h * 3 / 2; return c->q[i].p; }
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t i, bool r) { (void)r; pthread_mutex_lock(&c->m); free(c->q[i].p); c->q[i].p = NULL; pthread_mutex_unlock(&c->m); return AMEDIA_OK; }
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c) { AMediaFormat *f = AMediaFormat_new(); f->w = c->w; f->h = c->h; return f; }
AMediaFormat *AMediaCodec_getInputFormat(AMediaCodec *c) { return AMediaCodec_getOutputFormat(c); }
media_status_t AMediaCodec_getName(AMediaCodec *c, char **n) { (void)c; *n = strdup("lavc.decoder"); return AMEDIA_OK; }
void AMediaCodec_releaseName(AMediaCodec *c, char *n) { (void)c; free(n); }
