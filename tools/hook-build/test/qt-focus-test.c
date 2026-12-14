// qt-focus-test.sh 의 게스트 프로그램 (pocketop#147). 흉내 Qt 를 LibreOffice 처럼 실행 중에 올린다.
// usage: qt-focus-test <global|local> <흉내 libQt?WaylandClient 의 이름>
//   "<혼자 숨었다 바로 뜬 뒤> <다른 창을 거쳐 돌아온 뒤> <그 사이 다른 자리가 본 포커스> <천천히> <바뀐 것이 없을 때 바뀐 수>" 를 낸다
#include <dlfcn.h>
#include <stdio.h>
#include <string.h>

static void (*sync_focus)(void *);
static void *(*ask)(void);
static int (*flush)(void);
static void **active;
// 합성기가 포커스를 준 창을 알린다
static void now(void *window) { *active = window; sync_focus(NULL); }

int main(int argc, char **argv) {
    if (argc != 3) return 2;
    void *wl = dlopen(argv[2], RTLD_NOW | (!strcmp(argv[1], "global") ? RTLD_GLOBAL : RTLD_LOCAL));
    if (!wl) { puts(dlerror()); return 1; }
    sync_focus = (void (*)(void *))dlsym(wl, "_ZN15QtWaylandClient15QWaylandDisplay17handleWaylandSyncEv");
    ask = (void *(*)(void))dlsym(wl, "ask_focus");
    active = dlsym(wl, "active_window");
    flush = (int (*)(void))dlsym(wl, "flush_queue");
    if (!sync_focus || !ask || !active || !flush) { puts("이름 없음"); return 1; }
    int first, second;
    now(&first); flush();                                    // 창이 처음 뜬다
    if (ask() != &first) { puts("처음 포커스가 안 옴"); return 1; }
    // 숨었다 뜬 것이 줄이 풀리기 전에 다 온다
    now(NULL);
    int seen = ask() == &first;                              // 줄이 안 풀렸으니 다른 곳에는 아직 이 창이다
    now(&first); flush();
    const char *alone = ask() == &first ? "있음" : "없음";
    now(NULL); flush(); now(&second); flush();               // 둘째 창이 뜬다
    now(&first); now(&second); flush();                      // 둘째를 숨기면 포커스가 먼저 연 창을 거쳐 온다
    const char *other = ask() == &second ? "제창" : ask() == &first ? "다른창" : "없음";
    now(NULL); flush();
    int gone = ask() == NULL;
    now(&first); flush();
    int slow = gone && ask() == &first;
    now(&first);                                             // 바뀐 것이 없다
    printf("%s %s %s %s %d\n", alone, other, seen ? "그대로" : "바뀜", slow ? "맞음" : "틀림", flush());
    return 0;
}
