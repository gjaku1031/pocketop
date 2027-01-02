/* 서버 시험용 MediaCodec: libavcodec 으로 정말 푼다 (CPU, 한 스레드씩).
 * LAVC_LAYOUT 은 출력 버퍼의 꼴: 비우면 빈틈없는 NV12, pad 는 줄과 면 사이가 뜬 NV12. 나머지는 color-format 이 Flexible 이고 image-data 로만 알 수 있는 것:
 * s26 은 NV12 (먼저 알리는 줄 간격이 실제 버퍼와 다르다. 엑시노스가 그렇다), i420, nv21. LAVC_MAX 는 함께 열 수 있는 수 */
#include <media/NdkMediaCodec.h>
#include <errno.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <stdio.h>
#include <time.h>
#include <libavcodec/avcodec.h>
#include <libavutil/opt.h>
enum { SLOTS = 8, IN = 8 << 20, CONFIG = 2, END = 4, OUTS = 64 };
struct AMediaFormat { int32_t w, h, row, slice, color, bitrate, fps, profile, sync; uint32_t image[6 + 4 * 5]; int at[3], crow, step, size; };
struct AMediaCodec {
  pthread_mutex_t m; pthread_cond_t c; int cpu, lost, fed, many, w, h, busy[SLOTS]; uint8_t *in[SLOTS];
  AVCodecContext *av; AVPacket *pkt; AVFrame *fr; FILE *dump; uint8_t *head; int headlen;
  int enc, sync; AMediaFormat in_shape; /* 인코더 */
  struct { AMediaCodecBufferInfo i; uint8_t *p; int w, h; } q[OUTS]; unsigned rd, wr; int told_w, told_h;
};
static int is(const char *k) { const char *e = getenv("LAVC_LAYOUT"); return e && !strcmp(e, k); }
/* w x h 의 버퍼가 어떤 꼴인가. announced 는 버퍼보다 먼저 알리는 것 */
static void shape(AMediaFormat *f, int w, int h, int announced) {
  const int pad = is("pad") || (is("s26") && announced), flex = is("s26") || is("i420") || is("nv21"); f->w = w; f->h = h;
  f->row = pad ? (w + 255) & ~255 : w; f->slice = pad ? (h + 15) & ~15 : h; f->color = flex ? 0x7f420888 : 21;
  const int y = f->row * f->slice; f->step = is("i420") ? 1 : 2; f->crow = is("i420") ? f->row / 2 : f->row;
  f->at[1] = y + is("nv21"); f->at[2] = is("i420") ? y + f->crow * ((f->slice + 1) / 2) : y + !is("nv21"); f->size = y + f->row * ((f->slice + 1) / 2);
  const uint32_t image[] = { 1, 3, w, h, 8, 8, 0, 1, f->row, 1, 1, f->at[1], f->step, f->crow, 2, 2, f->at[2], f->step, f->crow, 2, 2 }; if (flex) memcpy(f->image, image, sizeof image); }
AMediaFormat *AMediaFormat_new(void) { return calloc(1, sizeof(AMediaFormat)); }
media_status_t AMediaFormat_delete(AMediaFormat *f) { free(f); return AMEDIA_OK; }
void AMediaFormat_setFloat(AMediaFormat *f, const char *k, float v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setString(AMediaFormat *f, const char *k, const char *v) { (void)f; (void)k; (void)v; }
void AMediaFormat_setInt32(AMediaFormat *f, const char *k, int32_t v) { if (!strcmp(k, "width")) f->w = v; if (!strcmp(k, "height")) f->h = v;
  if (!strcmp(k, "bitrate") || !strcmp(k, "video-bitrate")) f->bitrate = v;
  if (!strcmp(k, "frame-rate")) f->fps = v;
  if (!strcmp(k, "profile")) f->profile = v;
  if (!strcmp(k, "request-sync")) f->sync = 1; }
bool AMediaFormat_getInt32(AMediaFormat *f, const char *k, int32_t *v) {
  if (!strcmp(k, "width")) *v = f->w; else if (!strcmp(k, "height")) *v = f->h; else if (!strcmp(k, "stride")) *v = f->row;
  else if (!strcmp(k, "slice-height")) *v = f->slice; else if (!strcmp(k, "color-format")) *v = f->color; else { return false; }
  return true; }
bool AMediaFormat_getBuffer(AMediaFormat *f, const char *k, void **p, size_t *n) { *p = f->image; *n = sizeof f->image; return !strcmp(k, "image-data") && f->image[0]; }
bool AMediaFormat_getRect(AMediaFormat *f, const char *k, int32_t *l, int32_t *t, int32_t *r, int32_t *b) { (void)k; *l = *t = 0; *r = f->w - 1; *b = f->h - 1; return true; }
static int codecs;
AMediaCodec *AMediaCodec_createDecoderByType(const char *mime) {
  if (getenv("LAVC_MAX") && __atomic_load_n(&codecs, __ATOMIC_RELAXED) >= atoi(getenv("LAVC_MAX"))) { fprintf(stderr, "lavc: %d 개까지\n", codecs); return NULL; }
  __atomic_add_fetch(&codecs, 1, __ATOMIC_RELAXED);
  AMediaCodec *c = calloc(1, sizeof *c); pthread_mutex_init(&c->m, NULL); pthread_cond_init(&c->c, NULL);
  for (int i = 0; i < SLOTS; i++) c->in[i] = malloc(IN);
  const char *n = strstr(mime, "avc") ? "h264" : strstr(mime, "hevc") ? "hevc" : strstr(mime, "vp9") ? "vp9" : "libdav1d";
  const AVCodec *k = avcodec_find_decoder_by_name(n); fprintf(stderr, "lavc: %s -> %s\n", mime, k ? k->name : "없음"); if (!k) return NULL;
  c->av = avcodec_alloc_context3(k); c->av->thread_count = 1; c->av->flags |= AV_CODEC_FLAG_COPY_OPAQUE; c->pkt = av_packet_alloc(); c->fr = av_frame_alloc();
  if (avcodec_open2(c->av, k, NULL) < 0) return NULL;
  static int opened; char path[256]; snprintf(path, sizeof path, "%s/units-%d.bin", getenv("LAVC_OUT") ? getenv("LAVC_OUT") : ".", ++opened); if (getenv("LAVC_DUMP")) c->dump = fopen(path, "wb");
  return c;
}
AMediaCodec *AMediaCodec_createCodecByName(const char *n) { AMediaCodec *c = AMediaCodec_createDecoderByType(n); if (c && strstr(n, "android")) c->cpu = 1; return c; }
/* 칩이 안 지켜진 입력에 하는 그대로 한다 (S26 의 Exynos 에서 잰 것, F-208. LAVC_LAX=1 이면 끈다): 한 단위 안에서 장 뒤에 붙은 show_existing_frame(OBU 3)을 칩이 못 본 척한다. 그림을 내지 않는 AV1 단위는 자리를 먹고 돌려주지 않는다 (칩 16, 폰의 CPU 6).
 * 닫을 때 그런 입력의 수를 적는다: test-qemu.sh 의 av1_units 가 본다. LAVC_STOP=<장>: 칩이 그만큼 내고 멎는다. LAVC_DUMP 는 받은 단위를 $LAVC_OUT/units-<번호>.bin 에 [길이][바이트]로 남긴다 */
static size_t exynos(const uint8_t *d, size_t n) {
  for (size_t p = 0, seen = 0; p < n;) { size_t at = p, size = 0; int type = d[p] >> 3 & 15; p += d[p] & 4 ? 2 : 1;
    for (int s = 0; p < n && s < 56; s += 7) { size |= (size_t)(d[p] & 127) << s; if (!(d[p++] & 128)) break; }
    if (type == 3 && seen) return at;
    seen |= type == 6; p += size; }
  return n; }
/* 인코더: libx264, 그림 하나에 답 하나. 첫 답은 SPS·PPS 만 든 것이다 (안드로이드가 그런다). 입력의 꼴은 LAVC_LAYOUT=pad 면 줄과 면 사이가 뜬 NV12. LAVC_ENC=none 이면 없고, LAVC_ENC_STOP=<장> 이면 그만큼 내고 멎는다. LAVC_ENC_HANG=<장> 이면 그 뒤로 꺼내는 함수가 한도를 지나도 돌아오지 않는다 */
AMediaCodec *AMediaCodec_createEncoderByType(const char *m) {
  const AVCodec *k = strstr(m, "avc") ? avcodec_find_encoder_by_name("libx264") : NULL; if (!k || (getenv("LAVC_ENC") && !strcmp(getenv("LAVC_ENC"), "none"))) return NULL;
  AMediaCodec *c = calloc(1, sizeof *c); pthread_mutex_init(&c->m, NULL); pthread_cond_init(&c->c, NULL); for (int i = 0; i < SLOTS; i++) c->in[i] = malloc(IN);
  c->enc = 1; c->av = avcodec_alloc_context3(k); c->pkt = av_packet_alloc(); c->fr = av_frame_alloc(); __atomic_add_fetch(&codecs, 1, __ATOMIC_RELAXED); return c; }
static void rate(AMediaCodec *c, int bps) { c->av->bit_rate = c->av->rc_max_rate = bps; c->av->rc_buffer_size = bps / 2; }
static media_status_t enc_open(AMediaCodec *c, const AMediaFormat *f) {
  AVCodecContext *a = c->av; a->width = c->w = f->w; a->height = c->h = f->h; a->pix_fmt = AV_PIX_FMT_NV12; a->time_base = (AVRational){ 1, 1000000 }; a->framerate = (AVRational){ f->fps ? f->fps : 30, 1 };
  a->max_b_frames = 0; a->gop_size = 1 << 20; a->thread_count = 1; a->flags |= AV_CODEC_FLAG_GLOBAL_HEADER; rate(c, f->bitrate);
  av_opt_set(a->priv_data, "preset", "superfast", 0); av_opt_set(a->priv_data, "tune", "zerolatency", 0); av_opt_set(a->priv_data, "forced-idr", "1", 0);
  av_opt_set(a->priv_data, "profile", f->profile == 8 ? "high" : f->profile == 2 ? "main" : "baseline", 0);
  a->color_range = AVCOL_RANGE_MPEG; a->color_primaries = AVCOL_PRI_BT709; a->color_trc = AVCOL_TRC_BT709; a->colorspace = AVCOL_SPC_BT709; a->level = 52;   // S26 의 인코더가 아무도 말하지 않아도 이렇게 적는다
  shape(&c->in_shape, f->w, f->h, 0); c->in_shape.color = 21; if (avcodec_open2(a, a->codec, NULL) < 0) return -1;
  fprintf(stderr, "lavc: 인코더 %dx%d %d bps %d fps profile 0x%x\n", f->w, f->h, f->bitrate, f->fps, f->profile); return AMEDIA_OK; }
static void enc_put(AMediaCodec *c, const uint8_t *d, size_t n, int64_t pts, uint32_t flags) { uint8_t *p = malloc(n); memcpy(p, d, n);
  c->q[c->wr % OUTS].i = (AMediaCodecBufferInfo){ 0, n, pts, flags }; c->q[c->wr % OUTS].p = p; c->q[c->wr % OUTS].w = c->told_w = c->w; c->q[c->wr % OUTS].h = c->told_h = c->h; c->wr++; }
static void enc_take(AMediaCodec *c, const uint8_t *d, int64_t pts) {
  AVFrame *f = c->fr; f->format = AV_PIX_FMT_NV12; f->width = c->w; f->height = c->h; f->pts = pts; f->pict_type = c->sync ? AV_PICTURE_TYPE_I : AV_PICTURE_TYPE_NONE; c->sync = 0;
  f->data[0] = (uint8_t *)d; f->data[1] = (uint8_t *)d + c->in_shape.at[1]; f->linesize[0] = f->linesize[1] = c->in_shape.row;
  if (!c->fed++) enc_put(c, c->av->extradata, c->av->extradata_size, 0, CONFIG);
  if (getenv("LAVC_ENC_STOP") && c->fed > atoi(getenv("LAVC_ENC_STOP"))) return;
  if (avcodec_send_frame(c->av, f) < 0) fprintf(stderr, "lavc: 인코더가 그림을 받지 않음\n");
  while (avcodec_receive_packet(c->av, c->pkt) == 0) { enc_put(c, c->pkt->data, c->pkt->size, c->pkt->pts, c->pkt->flags & AV_PKT_FLAG_KEY ? 1 : 0); av_packet_unref(c->pkt); } }
media_status_t AMediaCodec_setParameters(AMediaCodec *c, const AMediaFormat *f) { pthread_mutex_lock(&c->m);
  if (f->bitrate) { rate(c, f->bitrate); fprintf(stderr, "lavc: 인코더의 비트레이트 %d\n", f->bitrate); } if (f->sync) c->sync = 1; pthread_mutex_unlock(&c->m); return AMEDIA_OK; }
media_status_t AMediaCodec_delete(AMediaCodec *c) { if (c->fed && !strcmp(c->av->codec->name, "libdav1d")) fprintf(stderr, "lavc: av1 입력 %d, 그림 없는 입력 %d, 둘 넘는 입력 %d\n", c->fed, c->lost, c->many); __atomic_sub_fetch(&codecs, 1, __ATOMIC_RELAXED); for (int i = 0; i < SLOTS; i++) free(c->in[i]); if (c->dump) fclose(c->dump); avcodec_free_context(&c->av); av_packet_free(&c->pkt); av_frame_free(&c->fr); free(c); return AMEDIA_OK; }
media_status_t AMediaCodec_configure(AMediaCodec *c, const AMediaFormat *f, void *s, void *d, uint32_t g) { (void)s; (void)d; (void)g; c->w = f->w; c->h = f->h; return c->enc ? enc_open(c, f) : AMEDIA_OK; }
media_status_t AMediaCodec_start(AMediaCodec *c) { (void)c; return AMEDIA_OK; }
media_status_t AMediaCodec_stop(AMediaCodec *c) { (void)c; return AMEDIA_OK; }
media_status_t AMediaCodec_flush(AMediaCodec *c) { pthread_mutex_lock(&c->m); avcodec_flush_buffers(c->av); c->rd = c->wr; memset(c->busy, 0, sizeof c->busy); pthread_mutex_unlock(&c->m); return AMEDIA_OK; }
static struct timespec after(int64_t us) { struct timespec t; clock_gettime(CLOCK_REALTIME, &t); int64_t n = t.tv_nsec + us * 1000; t.tv_sec += n / 1000000000; t.tv_nsec = n % 1000000000; return t; }
static int waits(AMediaCodec *c, struct timespec *u) { return pthread_cond_timedwait(&c->c, &c->m, u) != ETIMEDOUT; }
ssize_t AMediaCodec_dequeueInputBuffer(AMediaCodec *c, int64_t us) {
  struct timespec u = after(us); ssize_t got = AMEDIACODEC_INFO_TRY_AGAIN_LATER; pthread_mutex_lock(&c->m);
  do { if (c->wr - c->rd < 12 && c->lost < (c->cpu ? 6 : 16)) for (int i = 0; i < SLOTS && got < 0; i++) if (!c->busy[i]) { c->busy[i] = 1; got = i; } } while (got < 0 && waits(c, &u));
  pthread_mutex_unlock(&c->m); return got; }
uint8_t *AMediaCodec_getInputBuffer(AMediaCodec *c, size_t i, size_t *cap) { *cap = IN; return c->in[i]; }
static void take(AMediaCodec *c) {
  while (avcodec_receive_frame(c->av, c->fr) == 0 && c->wr - c->rd < OUTS) {
    AVFrame *f = c->fr; int w = f->width, h = f->height; AMediaFormat s = { 0 }; shape(&s, w, h, 0); uint8_t *p = calloc(1, s.size);
    c->w = w; c->h = h; c->q[c->wr % OUTS].w = w; c->q[c->wr % OUTS].h = h;
    for (int y = 0; y < h; y++) memcpy(p + y * s.row, f->data[0] + y * f->linesize[0], w);
    for (int y = 0; y < h / 2; y++) for (int x = 0; x < w / 2; x++) { p[s.at[1] + y * s.crow + x * s.step] = f->data[1][y * f->linesize[1] + x]; p[s.at[2] + y * s.crow + x * s.step] = f->data[2][y * f->linesize[2] + x]; }
    c->q[c->wr % OUTS].i = (AMediaCodecBufferInfo){0, s.size, f->pts, 0}; c->q[c->wr % OUTS].p = p; c->wr++; av_frame_unref(f);
  } }
media_status_t AMediaCodec_queueInputBuffer(AMediaCodec *c, size_t i, off_t o, size_t size, uint64_t pts, uint32_t fl) {
  (void)o; pthread_mutex_lock(&c->m);
  if (c->enc) { if (size) enc_take(c, c->in[i], pts); if (fl & END) enc_put(c, NULL, 0, pts, END); }
  else if (fl & CONFIG) { c->head = realloc(c->head, c->headlen + size); memcpy(c->head + c->headlen, c->in[i], size); c->headlen += size; }
  else { const bool strict = !getenv("LAVC_LAX") && !strcmp(c->av->codec->name, "libdav1d"); const unsigned had = c->wr;
    if (c->dump && size) { const uint32_t n = size; fwrite(&n, 4, 1, c->dump); fwrite(c->in[i], 1, size, c->dump); fflush(c->dump); }
    if (strict && !c->cpu) size = exynos(c->in[i], size);
    if (!c->cpu && getenv("LAVC_STOP") && c->wr >= atoi(getenv("LAVC_STOP"))) size = 0;
    if (size) { av_new_packet(c->pkt, c->headlen + size); memcpy(c->pkt->data, c->head, c->headlen); memcpy(c->pkt->data + c->headlen, c->in[i], size); c->headlen = 0;
      c->pkt->pts = pts; int r = avcodec_send_packet(c->av, c->pkt); if (r < 0) fprintf(stderr, "lavc: send %d\n", r); av_packet_unref(c->pkt); take(c); c->fed++; c->lost += strict && c->wr == had; c->many += strict && c->wr - had > 1; }
    if (fl & END) { avcodec_send_packet(c->av, NULL); take(c); c->q[c->wr % OUTS].i = (AMediaCodecBufferInfo){0, 0, (int64_t)pts, END}; c->q[c->wr % OUTS].p = NULL; c->q[c->wr % OUTS].w = c->w; c->q[c->wr % OUTS].h = c->h; c->wr++; } }
  c->busy[i] = 0; pthread_cond_broadcast(&c->c); pthread_mutex_unlock(&c->m); return AMEDIA_OK; }
ssize_t AMediaCodec_dequeueOutputBuffer(AMediaCodec *c, AMediaCodecBufferInfo *info, int64_t us) {
  if (c->enc && getenv("LAVC_ENC_HANG") && c->fed > atoi(getenv("LAVC_ENC_HANG"))) for (;;) pause();
  struct timespec u = after(us); ssize_t got = AMEDIACODEC_INFO_TRY_AGAIN_LATER; pthread_mutex_lock(&c->m);
  while (c->rd == c->wr && waits(c, &u)) { }
  if (c->rd != c->wr) { got = c->rd % OUTS; if (c->told_w != c->q[got].w || c->told_h != c->q[got].h) { c->told_w = c->q[got].w; c->told_h = c->q[got].h; got = AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED; } else { *info = c->q[got].i; c->rd++; pthread_cond_broadcast(&c->c); } }
  pthread_mutex_unlock(&c->m); return got; }
uint8_t *AMediaCodec_getOutputBuffer(AMediaCodec *c, size_t i, size_t *s) { if (c->enc) { *s = c->q[i].i.size; return c->q[i].p; } AMediaFormat f = { 0 }; shape(&f, c->q[i].w, c->q[i].h, 0); *s = f.size; return c->q[i].p; }
media_status_t AMediaCodec_releaseOutputBuffer(AMediaCodec *c, size_t i, bool r) { (void)r; pthread_mutex_lock(&c->m); free(c->q[i].p); c->q[i].p = NULL; pthread_mutex_unlock(&c->m); return AMEDIA_OK; }
AMediaFormat *AMediaCodec_getOutputFormat(AMediaCodec *c) { AMediaFormat *f = AMediaFormat_new(); shape(f, c->told_w, c->told_h, 1); return f; }
AMediaFormat *AMediaCodec_getBufferFormat(AMediaCodec *c, size_t i) { AMediaFormat *f = AMediaFormat_new(); shape(f, c->q[i].w, c->q[i].h, 0); return f; }
AMediaFormat *AMediaCodec_getInputFormat(AMediaCodec *c) { if (!c->enc) return AMediaCodec_getOutputFormat(c); AMediaFormat *f = AMediaFormat_new(); *f = c->in_shape; return f; }
media_status_t AMediaCodec_getName(AMediaCodec *c, char **n) { *n = strdup(c->enc ? "lavc.encoder" : "lavc.decoder"); return AMEDIA_OK; }
void AMediaCodec_releaseName(AMediaCodec *c, char *n) { (void)c; free(n); }
