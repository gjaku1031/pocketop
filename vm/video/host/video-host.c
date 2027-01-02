/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 앱의 :video 프로세스 노릇: 게스트의 relay(7004)에 "video" 를 받는 빈 연결을 걸어 두고, 부름이 오면 그 연결로 해독 세션을 연다.
 * 자원의 메모리는 렌더러(:gpu, 여기서는 venus-host 의 PV_SHARE)에게 파일로 빌린다.
 *   video-host <게스트 CID> <PV_SHARE 의 이름>      PV_ENCODE=1 이면 인코더도 연다. SIGTERM 이면 tva_status 를 적고 끝난다
 */
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <linux/vm_sockets.h>

#include "tva_target.h"

void tva_session_start(int cli, int id);
int tva_library_init(int verbosity);

static pthread_mutex_t share_lock = PTHREAD_MUTEX_INITIALIZER;
static int share_sock = -1;

static int share_connect(const char *name)
{
    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    const size_t len = strlen(name);
    int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    memcpy(addr.sun_path + 1, name, len);
    if (connect(s, (struct sockaddr *)&addr, offsetof(struct sockaddr_un, sun_path) + 1 + len)) {
        close(s);
        return -1;
    }
    return s;
}

static int share(void *user, uint32_t res_id, uint64_t *size)
{
    struct { int32_t status; uint32_t pad; uint64_t size; } reply = { .status = -1 };
    char control[CMSG_SPACE(sizeof(int))];
    struct iovec iov = { &reply, sizeof(reply) };
    struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = control, .msg_controllen = sizeof(control) };
    int fd = -1;

    pthread_mutex_lock(&share_lock);
    if (share_sock < 0)
        share_sock = share_connect(user);
    if (share_sock >= 0) {
        if (send(share_sock, &res_id, 4, MSG_NOSIGNAL) != 4 || recvmsg(share_sock, &msg, MSG_CMSG_CLOEXEC | MSG_WAITALL) != sizeof(reply)) {
            close(share_sock);
            share_sock = -1;
        } else if (reply.status == 0 && CMSG_FIRSTHDR(&msg)) {
            memcpy(&fd, CMSG_DATA(CMSG_FIRSTHDR(&msg)), sizeof(fd));
            *size = reply.size;
        }
    }
    pthread_mutex_unlock(&share_lock);
    return fd;
}

static unsigned cid;

/* 빈 연결 하나를 걸고 부름을 기다린다 */
static int park(void)
{
    static const char serve[] = "{\"serve\":[\"video\"]}\n";
    const struct sockaddr_vm addr = { .svm_family = AF_VSOCK, .svm_cid = cid, .svm_port = 7004 };
    int s = socket(AF_VSOCK, SOCK_STREAM | SOCK_CLOEXEC, 0);
    char c = 0;

    if (connect(s, (const struct sockaddr *)&addr, sizeof(addr)) || write(s, serve, sizeof(serve) - 1) < 0)
        goto fail;
    while (c != '\n')
        if (read(s, &c, 1) != 1)
            goto fail;
    fcntl(s, F_SETFL, O_NONBLOCK);   /* 앱이 받는 소켓의 꼴 (relay.FdLink) */
    return s;
fail:
    close(s);
    return -1;
}

static void *line(void *arg)
{
    static int ids = 1;
    for (;;) {
        const int s = park();
        if (s < 0) {
            usleep(200 * 1000);
            continue;
        }
        tva_session_start(s, __atomic_fetch_add(&ids, 1, __ATOMIC_RELAXED));
    }
    return NULL;
}

int main(int argc, char **argv)
{
    pthread_t t;

    if (argc != 3) {
        fprintf(stderr, "usage: %s <cid> <share socket>\n", argv[0]);
        return 2;
    }
    sigset_t term;
    sigemptyset(&term);
    sigaddset(&term, SIGTERM);
    pthread_sigmask(SIG_BLOCK, &term, NULL);
    cid = (unsigned)strtoul(argv[1], NULL, 0);
    setvbuf(stdout, NULL, _IOLBF, 0);
    tva_library_init(1);
    tva_share_set(share, argv[2]);
    tva_encode_allow(getenv("PV_ENCODE") != NULL);
    for (int i = 0; i < 4; i++)
        pthread_create(&t, NULL, line, NULL);
    /* 시험이 끝낼 때: 앱이 보일 상태를 남긴다 */
    sigset_t end;
    int which;
    sigemptyset(&end);
    sigaddset(&end, SIGTERM);
    sigwait(&end, &which);
    char text[1024];
    tva_status(text, sizeof(text));
    printf("status:\n%s", text);
    return 0;
}
