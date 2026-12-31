/* 게스트 웹캠의 프레임 변환·보내기 (#420, io.github.gjaku1031.pocketop.camera.FrameSender).
 * Camera2 의 YUV_420_888 세 평면에서 가운데를 자르고, 시계 방향으로 돌리고, 게스트 크기로 맞춰(가까운 점) I420 으로 쓴 뒤
 * 머리(게스트 훅 hook/camera.c 의 struct dcam_head)와 함께 소켓에 보낸다. 좌우는 뒤집지 않는다.
 * 영상은 게스트 프레임 안 상자(box)에 그린다: 쓰는 중에 가로·세로를 바꾸면 장치 크기는 그대로 두고 가운데에 넣고 남는 곳은 검정 (#420).
 * 점마다의 원본 위치는 "줄에 따른 값 + 칸에 따른 값" 으로 나뉜다: 칸 쪽은 한 번 표로 만들고 점마다 더하기 하나로 읽는다. */
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <stdint.h>
#include <string.h>
#include "camera_range.h"
#include "camera_send.h"
#include "pocketop_jni.h"

#define POCKETOPCAM_MAGIC 0x4d414344u /* "DCAM" */
#define POCKETOPCAM_MAX 4096

/* 돌린 그림의 ry 번째 줄이 원본에서 시작하는 자리(바이트). 넘침 확인과 읽기가 같은 셈을 써야 한다: 갈리면 범위 밖을 읽는다 */
static long row_at(int ry, int stride, int pix, int cx, int cy, int cw, int ch, int rot) {
    switch (rot) {
    case 90: return (long)(cx + ry) * pix;
    case 180: return (long)(cy + ch - 1 - ry) * stride;
    case 270: return (long)(cx + cw - 1 - ry) * pix;
    default: return (long)(cy + ry) * stride;
    }
}

/* 한 평면: 원본(src, cap 바이트, stride·pix)의 자르기(cx,cy,cw,ch)를 rot 만큼 돌려 dst(dw×dh, 줄 간격 dstride)에. 원본 밖을 읽게 되면 0 */
static int plane(const uint8_t *src, size_t cap, int stride, int pix, int cx, int cy, int cw, int ch, int rot,
                 uint8_t *dst, int dstride, int dw, int dh) {
    int32_t tab[POCKETOPCAM_MAX];
    int rw = rot % 180 ? ch : cw, rh = rot % 180 ? cw : ch;
    if (dw <= 0 || dh <= 0 || dw > POCKETOPCAM_MAX || cw <= 0 || ch <= 0) return 0;
    long max_tab = 0, max_row = 0;
    for (int x = 0; x < dw; x++) {
        int rx = (int)((long)x * rw / dw);
        long v;
        switch (rot) {
        case 90: v = (long)(cy + ch - 1 - rx) * stride; break;
        case 180: v = (long)(cx + cw - 1 - rx) * pix; break;
        case 270: v = (long)(cy + rx) * stride; break;
        default: v = (long)(cx + rx) * pix; break;
        }
        tab[x] = (int32_t)v;
        if (v > max_tab) max_tab = v;
    }
    for (int y = 0; y < dh; y++) {
        long row = row_at((int)((long)y * rh / dh), stride, pix, cx, cy, cw, ch, rot);
        if (row > max_row) max_row = row;
    }
    if ((size_t)(max_tab + max_row) >= cap) return 0;
    /* 돌리지도 줄이지도 않으면(가로 설정의 흔한 경우) 줄째로 복사 */
    if (rot == 0 && pix == 1 && rw == dw && rh == dh) {
        for (int y = 0; y < dh; y++) memcpy(dst + (size_t)y * dstride, src + (size_t)(cy + y) * stride + cx, (size_t)dw);
        return 1;
    }
    for (int y = 0; y < dh; y++) {
        long row = row_at((int)((long)y * rh / dh), stride, pix, cx, cy, cw, ch, rot);
        const uint8_t *s = src + row;
        uint8_t *d = dst + (size_t)y * dstride;
        for (int x = 0; x < dw; x++) d[x] = s[tab[x]];
    }
    return 1;
}

/* 소켓이 막히지 않는 꼴이면 자리가 나기를 여기서 기다린다. 앱의 fd 는 판마다 다르다 (camera_send.h) */
static jint send_frame(int fd, const uint8_t *p, size_t len) {
    int flags = fcntl(fd, F_GETFL);
    if (flags < 0) return -errno;
    return (jint)pocketopcam_send(fd, p, len, flags & O_NONBLOCK);
}

JNIEXPORT jint JNICALL POCKETOP_JNI(camera_FrameSender_send)(JNIEnv *env, jclass cls, jobject y, jobject u, jobject v,
                                                                 jint y_stride, jint uv_stride, jint uv_pix, jint crop_x,
                                                                 jint crop_y, jint crop_w, jint crop_h, jint rot, jobject out,
                                                                 jint out_w, jint out_h, jint box_x, jint box_y, jint box_w,
                                                                 jint box_h, jboolean limited, jint fd) {
    (void)cls;
    const uint8_t *py = (*env)->GetDirectBufferAddress(env, y), *pu = (*env)->GetDirectBufferAddress(env, u),
                  *pv = (*env)->GetDirectBufferAddress(env, v);
    uint8_t *po = (*env)->GetDirectBufferAddress(env, out);
    jlong cy = (*env)->GetDirectBufferCapacity(env, y), cu = (*env)->GetDirectBufferCapacity(env, u),
          cv = (*env)->GetDirectBufferCapacity(env, v), co = (*env)->GetDirectBufferCapacity(env, out);
    if (!py || !pu || !pv || !po || (out_w & 1) || (out_h & 1) || (crop_x & 1) || (crop_y & 1) || (crop_w & 1) || (crop_h & 1) ||
        (box_x & 1) || (box_y & 1) || (box_w & 1) || (box_h & 1) || box_x < 0 || box_y < 0 || box_w <= 0 || box_h <= 0 ||
        box_x + box_w > out_w || box_y + box_h > out_h)
        return -EINVAL;
    size_t ys = (size_t)out_w * out_h, cs = ys / 4, size = ys + 2 * cs;
    if (co < (jlong)(16 + size)) return -EINVAL;
    uint32_t head[4] = {POCKETOPCAM_MAGIC, (uint32_t)out_w, (uint32_t)out_h, (uint32_t)size};
    memcpy(po, head, sizeof(head));
    uint8_t *dy = po + 16, *du = dy + ys, *dv = du + cs;
    if (box_w != out_w || box_h != out_h) {
        /* 상자 밖은 검정 (full range: 밝기 0, 색차 128) */
        memset(dy, 0, ys);
        memset(du, 128, 2 * cs);
    }
    int ow = out_w / 2;
    if (!plane(py, (size_t)cy, y_stride, 1, crop_x, crop_y, crop_w, crop_h, rot, dy + (size_t)box_y * out_w + box_x, out_w,
               box_w, box_h) ||
        !plane(pu, (size_t)cu, uv_stride, uv_pix, crop_x / 2, crop_y / 2, crop_w / 2, crop_h / 2, rot,
               du + (size_t)(box_y / 2) * ow + box_x / 2, ow, box_w / 2, box_h / 2) ||
        !plane(pv, (size_t)cv, uv_stride, uv_pix, crop_x / 2, crop_y / 2, crop_w / 2, crop_h / 2, rot,
               dv + (size_t)(box_y / 2) * ow + box_x / 2, ow, box_w / 2, box_h / 2))
        return -EINVAL;
    if (limited) pocketopcam_limit(dy, ys, du, 2 * cs);
    return send_frame(fd, po, 16 + size);
}

JNIEXPORT jint JNICALL POCKETOP_JNI(camera_FrameSender_sendRaw)(JNIEnv *env, jclass cls, jobject buf, jint from, jint len, jint fd) {
    (void)cls;
    const uint8_t *p = (*env)->GetDirectBufferAddress(env, buf);
    if (!p || from < 0 || len < 0 || (*env)->GetDirectBufferCapacity(env, buf) < (jlong)from + len) return -EINVAL;
    return send_frame(fd, p + from, (size_t)len);
}
