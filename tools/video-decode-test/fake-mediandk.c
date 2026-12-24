/* link-test.sh 의 MediaCodec 흉내: 넣은 장마다 한 가지 색(Y 90, U 60, V 200)의 NV12 한 장을 같은 PTS 로 낸다.
 * 영상의 속은 보지 않는다. 나온 그림이 이 색이면 프로그램 → 드라이버 → 소켓 → 데몬을 지나온 것이다.
 * -DREAL 로 지으면 libavcodec 으로 정말 푼다: 드라이버가 다시 만든 머리(SPS·슬라이스)가 틀리면 그림이 CPU 재생과 달라진다.
 * HEVC 는 폰의 칩처럼 푼 순서로 낸다 (데몬이 vendor.qti-ext-dec-picture-order 로 청하는 것). H.264 는 보이는 순서로 나온다 */
#include <media/NdkMediaCodec.h>
#include <errno.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#ifdef REAL
#include <libavcodec/avcodec.h>
#endif

enum { SLOTS = 16, OUTS = 64, IN = 4 << 20, CONFIG = 2, END = 4 };
struct AMediaFormat { int32_t w, h; };
struct AMediaCodec {
  pthread_mutex_t m; pthread_cond_t c;
  int32_t w, h; int told, busy[SLOTS], first, count;
  AMediaCodecBufferInfo out[OUTS];
  uint8_t *in[SLOTS], *picture;
#ifdef REAL
  AVCodecContext *av; uint8_t *pictures[OUTS + 1];   /* 마지막 칸은 데몬이 읽고 있는 것 */
  uint8_t head[4096]; size_t head_len;                          /* 다음 장 앞에 붙일 머리 */
#endif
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

#ifdef REAL
/* HEVC 의 SPS 에서 sps_max_num_reorder_pics 를 0 으로: libavcodec 이 푼 순서로 낸다. 드라이버가 만드는 SPS 의 앞부분만 읽는다 */
static size_t in_decoding_order(const uint8_t *d, size_t n, uint8_t *out) {
  size_t start = 0;
  while (start + 5 < n && !(d[start] == 0 && d[start + 1] == 0 && d[start + 2] == 1 && (d[start + 3] >> 1 & 63) == 33)) start++;
  if (start + 5 >= n) { memcpy(out, d, n); return n; }
  start += 5;   /* 시작 표시와 NAL 머리 */
  uint8_t raw[1024]; size_t end = 0, bits = 0, len = start; unsigned zeros = 0, acc = 0, have = 0;
  size_t rest = start;
  for (; rest < n && end < sizeof raw; rest++) {
    const size_t i = rest;
    if (zeros >= 2 && d[i] == 3) { zeros = 0; continue; }
    if (zeros >= 2 && d[i] == 1) { end -= 2; rest -= 2; break; }
    raw[end++] = d[i]; zeros = d[i] ? 0 : zeros + 1;
  }
#define BIT(p) (raw[(p) >> 3] >> (7 - ((p) & 7)) & 1)
#define UE() ({ unsigned k = 0, v = 0; while (!BIT(bits)) { bits++; k++; } for (unsigned j = 0; j <= k; j++) v = v << 1 | BIT(bits + j); bits += k + 1; v - 1; })
  unsigned layers = raw[0] >> 1 & 7;
  bits = 8 + 96 + (layers ? 16 : 0);
  UE(); if (UE() == 3) bits++;           /* sps_id, chroma_format_idc */
  UE(); UE(); bits++; UE(); UE(); UE();  /* 너비, 높이, 자르기 없음, 비트 수 둘, POC 자릿수 */
  bits++; UE();                          /* sub_layer_ordering_info_present, 버퍼 수 */
  size_t keep = bits; UE(); size_t from = bits;
  memcpy(out, d, start); zeros = 0;
#define PUT(b) do { acc = acc << 1 | (b); if (++have == 8) { if (zeros >= 2 && acc <= 3) { out[len++] = 3; zeros = 0; } out[len++] = acc; zeros = acc ? 0 : zeros + 1; acc = have = 0; } } while (0)
  size_t last = end * 8; while (!BIT(last - 1)) last--;   /* 끝의 1 까지 */
  for (size_t i = 0; i < keep; i++) PUT(BIT(i));
  PUT(1);
  for (size_t i = from; i < last; i++) PUT(BIT(i));
  while (have) PUT(0);
  memcpy(out + len, d + rest, n - rest);   /* 뒤에 이어진 PPS */
  return len + n - rest;
}
static void take(AMediaCodec *c);
#endif

AMediaCodec *AMediaCodec_createDecoderByType(const char *mime) {
  (void)mime;
  AMediaCodec *c = calloc(1, sizeof *c);
#ifdef REAL
  const AVCodec *k = avcodec_find_decoder_by_name(strstr(mime, "avc") ? "h264" : strstr(mime, "hevc") ? "hevc" : strstr(mime, "vp9") ? "vp9" : "libdav1d");
  c->av = avcodec_alloc_context3(k); c->av->thread_count = 1;
  if (k->id == AV_CODEC_ID_AV1) c->av->flags |= AV_CODEC_FLAG_LOW_DELAY;
  if (avcodec_open2(c->av, k, NULL) < 0) abort();
#endif
  pthread_mutex_init(&c->m, NULL); pthread_cond_init(&c->c, NULL);
  for (int i = 0; i < SLOTS; i++) c->in[i] = malloc(IN);
  return c;
}
AMediaCodec *AMediaCodec_createCodecByName(const char *name) { return AMediaCodec_createDecoderByType(name); }
AMediaCodec *AMediaCodec_createEncoderByType(const char *mime) { (void)mime; return NULL; }
media_status_t AMediaCodec_delete(AMediaCodec *c) {
  for (int i = 0; i < SLOTS; i++) free(c->in[i]);
#ifdef REAL
  for (int i = 0; i <= OUTS; i++) free(c->pictures[i]);
  avcodec_free_context(&c->av);
#endif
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
  pthread_mutex_lock(&c->m); c->count = 0;
#ifdef REAL
  avcodec_flush_buffers(c->av);
#endif
  memset(c->busy, 0, sizeof c->busy); pthread_mutex_unlock(&c->m);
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
    if (c->count < 12) for (int i = 0; i < SLOTS && got < 0; i++) if (!c->busy[i]) { c->busy[i] = 1; got = i; }
  } while (got < 0 && waits(c, &until));
  pthread_mutex_unlock(&c->m);
  return got;
}
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t i, size_t *cap) { *cap = IN; return c->in[i]; }
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t i, off_t o, size_t size, uint64_t pts, uint32_t flags) {
  (void)o;
  pthread_mutex_lock(&c->m);
  c->busy[i] = 0;
#ifdef REAL
  if (size) {
    AVPacket *p = av_packet_alloc();
    if (flags & CONFIG) {
      if (c->head_len + size + 64 > sizeof c->head) abort();
      c->head_len += c->av->codec_id == AV_CODEC_ID_HEVC ? in_decoding_order(c->in[i], size, c->head + c->head_len) : (memcpy(c->head + c->head_len, c->in[i], size), size);
    } else {
      av_new_packet(p, c->head_len + size);
      memcpy(p->data, c->head, c->head_len); memcpy(p->data + c->head_len, c->in[i], size); c->head_len = 0; p->pts = pts;
      int r = avcodec_send_packet(c->av, p);
      if (r < 0) fprintf(stderr, "MediaCodec 흉내: 넣기 %s\n", av_err2str(r));
      take(c);
    }
    av_packet_free(&p);
  }
  if (flags & END) { avcodec_send_packet(c->av, NULL); take(c); c->out[(c->first + c->count++) % OUTS] = (AMediaCodecBufferInfo){0, 0, (int64_t)pts, END}; }
#else
  if (!(flags & CONFIG) && (size || flags & END) && c->count < OUTS)
    c->out[(c->first + c->count++) % OUTS] = (AMediaCodecBufferInfo){0, size ? c->w * c->h * 3 / 2 : 0, (int64_t)pts, flags & END};
#endif
  pthread_cond_broadcast(&c->c); pthread_mutex_unlock(&c->m);
  return AMEDIA_OK;
}
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, int64_t us) {
  struct timespec until = after(us);
  ssize_t got = AMEDIACODEC_INFO_TRY_AGAIN_LATER;
  pthread_mutex_lock(&c->m);
  while (!c->count && waits(c, &until)) { }
  if (c->count && !c->told) { c->told = 1; got = AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED; }
  else if (c->count) {
    *info = c->out[c->first];
#ifdef REAL
    uint8_t *old = c->pictures[OUTS]; c->pictures[OUTS] = c->pictures[c->first]; c->pictures[c->first] = old;
#endif
    c->first = (c->first + 1) % OUTS; c->count--; got = 0; pthread_cond_broadcast(&c->c); }
  pthread_mutex_unlock(&c->m);
  return got;
}
#ifdef REAL
/* 풀린 그림을 줄에 세운다. 잠근 채로 부른다 */
static void take(AMediaCodec *c) {
  AVFrame *f = av_frame_alloc();
  while (avcodec_receive_frame(c->av, f) == 0) {
    if (c->count == OUTS - 1) abort();
    const int w = f->width, h = f->height, at = (c->first + c->count++) % OUTS;
    uint8_t *p = c->pictures[at] = realloc(c->pictures[at], (size_t)w * h * 3 / 2);
    c->w = w; c->h = h;
    for (int y = 0; y < h; y++) memcpy(p + y * w, f->data[0] + y * f->linesize[0], w);
    for (int y = 0; y < h / 2; y++) for (int x = 0; x < w / 2; x++)
      for (int k = 0; k < 2; k++) p[(h + y) * w + 2 * x + k] = f->data[1 + k][y * f->linesize[1 + k] + x];
    c->out[at] = (AMediaCodecBufferInfo){0, w * h * 3 / 2, f->pts, 0};
    av_frame_unref(f);
  }
  av_frame_free(&f);
}
#endif
uint8_t *AMediaCodec_getOutputBuffer(AMediaCodec *c, size_t i, size_t *size) {
  (void)i; *size = (size_t)c->w * c->h * 3 / 2;
#ifdef REAL
  return c->pictures[OUTS];
#else
  return c->picture;
#endif
}
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t i, bool r) { (void)c; (void)i; (void)r; return AMEDIA_OK; }
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c) { AMediaFormat *f = AMediaFormat_new(); f->w = c->w; f->h = c->h; return f; }
AMediaFormat *AMediaCodec_getInputFormat(AMediaCodec *c) { return AMediaCodec_getOutputFormat(c); }
media_status_t AMediaCodec_getName(AMediaCodec *c, char **n) { (void)c; *n = strdup("fake.decoder"); return AMEDIA_OK; }
void AMediaCodec_releaseName(AMediaCodec *c, char *n) { (void)c; free(n); }
