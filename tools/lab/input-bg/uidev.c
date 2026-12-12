// 시험용 가상 키보드·마우스 (uinput). 셸 uid 로 돈다. 실기에 키보드·마우스가 없을 때 진짜 장치처럼 커널에 사건을 넣는다.
// usage: uidev serve        장치를 만들고 명령을 기다린다 (추상 유닉스 소켓 @lab-uidev, 셸끼리만 붙는다)
//        uidev send         표준 입력의 명령 줄들을 보내고, 다 돌 때까지 기다린다
//   key <코드> <0|1>             키보드 키 누름(1)·뗌(0) (Linux KEY_*)
//   tap <코드> [누른 ms]         누르고 뗀다
//   btn <코드> <0|1>             마우스 버튼 (BTN_LEFT=272 RIGHT=273 MIDDLE=274 SIDE=275 EXTRA=276)
//   rel <dx> <dy>                마우스 이동
//   wheel <세로> [가로]          휠
//   sleep <ms>
//   moves <n> <간격us> <dx> <dy> 마우스 이동 n 번
//   taps <n> <간격us> <코드>     키 n 번 (간격의 반은 누른 채)
//   quit
// 빌드: gcc -static -O2 -o uidev uidev.c   (aarch64 리눅스의 정적 바이너리가 안드로이드 셸에서 그대로 돈다)
#include <fcntl.h>
#include <linux/uinput.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <stddef.h>
#include <time.h>
#include <unistd.h>

static void die(const char *what) { perror(what); exit(1); }

static void emit(int fd, int type, int code, int value) {
    struct input_event e;
    memset(&e, 0, sizeof e);
    e.type = type; e.code = code; e.value = value;
    if (write(fd, &e, sizeof e) != sizeof e) perror("write");
}

static void syn(int fd) { emit(fd, EV_SYN, SYN_REPORT, 0); }

static void sleep_us(long us) {
    struct timespec t = { us / 1000000, (us % 1000000) * 1000 };
    nanosleep(&t, NULL);
}

static int make(const char *name, const char *phys, int product, int keyboard) {
    int fd = open("/dev/uinput", O_WRONLY | O_CLOEXEC);
    if (fd < 0) die("/dev/uinput");
    ioctl(fd, UI_SET_EVBIT, EV_KEY);
    ioctl(fd, UI_SET_EVBIT, EV_SYN);
    if (keyboard) {
        for (int k = 1; k < 249; k++) ioctl(fd, UI_SET_KEYBIT, k);
    } else {
        ioctl(fd, UI_SET_EVBIT, EV_REL);
        for (int b = BTN_LEFT; b <= BTN_EXTRA; b++) ioctl(fd, UI_SET_KEYBIT, b);
        ioctl(fd, UI_SET_RELBIT, REL_X);
        ioctl(fd, UI_SET_RELBIT, REL_Y);
        ioctl(fd, UI_SET_RELBIT, REL_WHEEL);
        ioctl(fd, UI_SET_RELBIT, REL_HWHEEL);
    }
    ioctl(fd, UI_SET_PHYS, phys);
    struct uinput_user_dev d;
    memset(&d, 0, sizeof d);
    snprintf(d.name, sizeof d.name, "%s", name);
    d.id.bustype = BUS_USB;   // 안드로이드는 USB·블루투스 버스를 바깥 장치로 본다
    d.id.vendor = 0x1209;     // pid.codes 의 시험용 제조사 번호
    d.id.product = product;
    d.id.version = 1;
    if (write(fd, &d, sizeof d) != sizeof d) die("uinput_user_dev");
    if (ioctl(fd, UI_DEV_CREATE) < 0) die("UI_DEV_CREATE");
    char sys[64] = "";
    ioctl(fd, UI_GET_SYSNAME(sizeof sys), sys);
    fprintf(stderr, "uidev: %s = %s (phys %s)\n", name, sys, phys);
    return fd;
}

static int ctl(int server) {
    int s = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    struct sockaddr_un a;
    memset(&a, 0, sizeof a);
    a.sun_family = AF_UNIX;
    memcpy(a.sun_path + 1, "lab-uidev", 9);
    socklen_t len = offsetof(struct sockaddr_un, sun_path) + 1 + 9;
    if (server) { if (bind(s, (struct sockaddr *) &a, len) < 0 || listen(s, 4) < 0) die("bind @lab-uidev"); }
    else if (connect(s, (struct sockaddr *) &a, len) < 0) die("connect @lab-uidev (uidev serve 가 떠 있나)");
    return s;
}

int main(int argc, char **argv) {
    if (argc == 2 && !strcmp(argv[1], "send")) {
        int s = ctl(0);
        char buf[4096];
        ssize_t n;
        while ((n = read(0, buf, sizeof buf)) > 0) if (write(s, buf, n) != n) die("send");
        shutdown(s, SHUT_WR);
        while ((n = read(s, buf, sizeof buf)) > 0) fwrite(buf, 1, n, stdout);
        return 0;
    }
    if (argc != 2 || strcmp(argv[1], "serve")) { fprintf(stderr, "usage: uidev serve | send\n"); return 2; }
    int listener = ctl(1);
    int kbd = make("Lab Keyboard", "lab/kbd0", 0xb0b1, 1);
    int mouse = make("Lab Mouse", "lab/mouse0", 0xb0b2, 0);
    fprintf(stderr, "uidev: 준비됨\n");
    for (;;) {
        int c = accept(listener, NULL, NULL);
        if (c < 0) continue;
        FILE *f = fdopen(c, "r+");
        char line[256];
        while (fgets(line, sizeof line, f)) {
            char cmd[32] = "";
            long a = 0, b = 0, c = 0, d = 0;
            int n = sscanf(line, "%31s %ld %ld %ld %ld", cmd, &a, &b, &c, &d);
            if (n < 1) continue;
            if (!strcmp(cmd, "quit")) return 0;
            else if (!strcmp(cmd, "key")) { emit(kbd, EV_KEY, a, b); syn(kbd); }
            else if (!strcmp(cmd, "tap")) { emit(kbd, EV_KEY, a, 1); syn(kbd); sleep_us((n > 2 ? b : 30) * 1000); emit(kbd, EV_KEY, a, 0); syn(kbd); }
            else if (!strcmp(cmd, "btn")) { emit(mouse, EV_KEY, a, b); syn(mouse); }
            else if (!strcmp(cmd, "rel")) { emit(mouse, EV_REL, REL_X, a); emit(mouse, EV_REL, REL_Y, b); syn(mouse); }
            else if (!strcmp(cmd, "wheel")) { if (a) emit(mouse, EV_REL, REL_WHEEL, a); if (b) emit(mouse, EV_REL, REL_HWHEEL, b); syn(mouse); }
            else if (!strcmp(cmd, "sleep")) sleep_us(a * 1000);
            else if (!strcmp(cmd, "moves")) {
                for (long i = 0; i < a; i++) { emit(mouse, EV_REL, REL_X, c); emit(mouse, EV_REL, REL_Y, d); syn(mouse); sleep_us(b); }
            } else if (!strcmp(cmd, "taps")) {
                for (long i = 0; i < a; i++) {
                    emit(kbd, EV_KEY, c, 1); syn(kbd); sleep_us(b / 2);
                    emit(kbd, EV_KEY, c, 0); syn(kbd); sleep_us(b / 2);
                }
            } else fprintf(stderr, "uidev: 모르는 명령 %s\n", cmd);
        }
        fputs("ok\n", f);
        fclose(f);
    }
}
