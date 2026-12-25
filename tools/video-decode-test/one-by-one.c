/* 실시간 영상(WebRTC)처럼 한 장을 넣고 그 장을 받은 뒤에야 다음 장을 넣는다 (F-189). VA-API 로 풀어 장마다 걸린 시간과 그림의 md5 를 적는다.
 * 파일 재생은 여러 장을 미리 넣으므로, 드라이버가 한 장을 쥐고 다음 장을 기다려도 드러나지 않는다.
 * B 프레임이 있는 영상은 순서를 맞추느라 몇 장 뒤에 나온다. 그때는 나온 것만 받고 다음 장을 넣는다.
 * usage: one-by-one <영상> [cpu]     cpu: libavcodec 의 CPU 해독기로 (견줄 그림). 한 줄에 "밀리초 md5", 끝에 "장 <수>" */
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/hwcontext.h>
#include <libavutil/imgutils.h>
#include <libavutil/md5.h>
#include <libavutil/pixdesc.h>
#include <libavutil/time.h>
#include <stdio.h>
#include <string.h>

static enum AVPixelFormat vaapi(AVCodecContext *c, const enum AVPixelFormat *f) {
  (void)c;
  for (; *f != AV_PIX_FMT_NONE; f++) if (*f == AV_PIX_FMT_VAAPI) return *f;
  return AV_PIX_FMT_NONE;   /* CPU 로 물러난 것을 됐다고 세지 않는다 */
}

/* 밝기 면과 색 면을 이어 md5. CPU 의 YUV420P 도 NV12 처럼 U 와 V 를 엇갈려 읽는다 */
static void sum(const AVFrame *f, char out[33]) {
  struct AVMD5 *m = av_md5_alloc(); uint8_t d[16], row[8192];
  av_md5_init(m);
  for (int y = 0; y < f->height; y++) av_md5_update(m, f->data[0] + y * f->linesize[0], f->width);
  for (int y = 0; y < f->height / 2; y++) {
    if (f->format == AV_PIX_FMT_NV12) memcpy(row, f->data[1] + y * f->linesize[1], f->width);
    else for (int x = 0; x < f->width / 2; x++) { row[2 * x] = f->data[1][y * f->linesize[1] + x]; row[2 * x + 1] = f->data[2][y * f->linesize[2] + x]; }
    av_md5_update(m, row, f->width);
  }
  av_md5_final(m, d); av_free(m);
  for (int i = 0; i < 16; i++) sprintf(out + 2 * i, "%02x", d[i]);
}

int main(int n, char **a) {
  const int cpu = n > 2 && !strcmp(a[2], "cpu");
  AVFormatContext *in = NULL; const AVCodec *k; AVBufferRef *dev = NULL;
  if (n < 2 || avformat_open_input(&in, a[1], NULL, NULL) < 0 || avformat_find_stream_info(in, NULL) < 0) return 2;
  int v = av_find_best_stream(in, AVMEDIA_TYPE_VIDEO, -1, -1, &k, 0);
  if (v < 0) return 2;
  if (!cpu && in->streams[v]->codecpar->codec_id == AV_CODEC_ID_AV1) k = avcodec_find_decoder_by_name("av1");    /* 하드웨어로 푸는 것은 이것뿐이다 */
  if (!cpu && in->streams[v]->codecpar->codec_id == AV_CODEC_ID_VP9) k = avcodec_find_decoder_by_name("vp9");
  AVCodecContext *c = avcodec_alloc_context3(k);
  avcodec_parameters_to_context(c, in->streams[v]->codecpar);
  c->thread_count = 1;   /* 스레드마다 한 장씩 늦어진다 */
  if (!cpu) {
    if (av_hwdevice_ctx_create(&dev, AV_HWDEVICE_TYPE_VAAPI, "/dev/dri/renderD128", NULL, 0) < 0) return 3;
    c->hw_device_ctx = av_buffer_ref(dev); c->get_format = vaapi;
  }
  if (avcodec_open2(c, k, NULL) < 0) return 3;
  AVPacket *p = av_packet_alloc(); AVFrame *f = av_frame_alloc(), *s = av_frame_alloc();
  int count = 0, end = 0;
  while (!end) {
    end = av_read_frame(in, p) < 0;
    if (!end && p->stream_index != v) { av_packet_unref(p); continue; }
    int64_t t = av_gettime_relative();
    int r = avcodec_send_packet(c, end ? NULL : p);
    av_packet_unref(p);
    if (r < 0) { printf("넣기 실패 %s\n", av_err2str(r)); return 1; }
    while ((r = avcodec_receive_frame(c, f)) >= 0) {
      const AVFrame *got = f; char d[33];
      if (!cpu) {
        s->format = AV_PIX_FMT_NV12;
        if ((r = av_hwframe_transfer_data(s, f, 0)) < 0) { printf("받기 실패 %d번째 장, %lld ms\n", count + 1, (long long)(av_gettime_relative() - t) / 1000); return 1; }
        s->width = f->width; s->height = f->height; got = s;
      }
      sum(got, d); printf("%lld %s\n", (long long)(av_gettime_relative() - t) / 1000, d); fflush(stdout);
      av_frame_unref(f); av_frame_unref(s); count++; t = av_gettime_relative();
    }
    if (r != AVERROR(EAGAIN) && r != AVERROR_EOF) { printf("풀기 실패 %s\n", av_err2str(r)); return 1; }
  }
  printf("장 %d\n", count);
  return 0;
}
