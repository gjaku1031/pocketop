/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 앱의 gui.VideoService 의 짝: 데몬(termux-va + patches/termux-va-target.patch)을 라이브러리로 돌리고, 자원의 메모리를 :gpu 에게 빌린다.
 * 지으면 libpocketopvideo.so (phone/build.sh).
 */
#include <android/log.h>
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#include "pocketop_jni.h"
#include "tva_target.h"

void tva_session_run(int cli, int id);
int tva_library_init(int verbosity);

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static int renderer = -1; /* lock */

static int share(void *user, uint32_t res_id, uint64_t *size)
{
    struct { int32_t status; uint32_t zero; uint64_t size; } reply = { .status = -1 };
    _Alignas(struct cmsghdr) char control[CMSG_SPACE(sizeof(int))];
    struct iovec iov = { &reply, sizeof(reply) };
    struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = control, .msg_controllen = sizeof(control) };
    int fd = -1;

    (void)user;
    pthread_mutex_lock(&lock);
    if (renderer >= 0) {
        if (send(renderer, &res_id, sizeof(res_id), MSG_NOSIGNAL) != sizeof(res_id) ||
            recvmsg(renderer, &msg, MSG_CMSG_CLOEXEC | MSG_WAITALL) != sizeof(reply)) {
            close(renderer);
            renderer = -1;
        } else if (reply.status == 0 && CMSG_FIRSTHDR(&msg)) {
            memcpy(&fd, CMSG_DATA(CMSG_FIRSTHDR(&msg)), sizeof(fd));
            *size = reply.size;
        }
    }
    pthread_mutex_unlock(&lock);
    return fd;
}

/* 데몬은 stderr 에 적는다 */
static void *to_logcat(void *arg)
{
    FILE *in = fdopen((int)(intptr_t)arg, "r");
    char line[512];

    while (in && fgets(line, sizeof(line), in))
        __android_log_write(ANDROID_LOG_INFO, "PocketopVideo", line);
    return NULL;
}

static void once(void)
{
    int p[2];
    pthread_t t;

    if (!pipe(p) && !pthread_create(&t, NULL, to_logcat, (void *)(intptr_t)p[0])) {
        pthread_detach(t);
        dup2(p[1], STDERR_FILENO);
        close(p[1]);
    }
    tva_library_init(1);
    tva_share_set(share, NULL);
}

#define JNI(name) JNIEXPORT void JNICALL POCKETOP_JNI(gui_VideoService_##name)

JNI(nativeShare)(JNIEnv *env, jclass c, jint socket)
{
    static pthread_once_t started = PTHREAD_ONCE_INIT;

    (void)env;
    (void)c;
    pthread_mutex_lock(&lock);
    if (renderer >= 0)
        close(renderer);
    renderer = socket;
    pthread_mutex_unlock(&lock);
    pthread_once(&started, once);
}

JNI(nativeServe)(JNIEnv *env, jclass c, jint socket)
{
    static int ids;
    const int own = dup(socket);

    (void)env;
    (void)c;
    if (own >= 0)
        tva_session_run(own, __atomic_add_fetch(&ids, 1, __ATOMIC_RELAXED));
}
