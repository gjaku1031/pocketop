// qt-focus-test.sh 의 게스트 프로그램 (pocketop#147). 흉내 Qt 를 LibreOffice 처럼 실행 중에 올린다.
// usage: qt-focus-test <global|local> <5|6>   "<숨었다 바로 뜬 뒤의 포커스> <다른 곳이 본 포커스> <천천히> <넣은 수>" 를 낸다
#include <dlfcn.h>
#include <stdio.h>
#include <string.h>

int main(int argc, char **argv) {
    int scope = argc > 2 && !strcmp(argv[1], "global") ? RTLD_GLOBAL : RTLD_LOCAL;
    void *wl = dlopen(argc > 2 && argv[2][0] == '5' ? "libQt5WaylandClient.so.5" : "libQt6WaylandClient.so.6", RTLD_NOW | scope);
    if (!wl) { puts(dlerror()); return 1; }
    void (*sync)(void *) = (void (*)(void *))dlsym(wl, "_ZN15QtWaylandClient15QWaylandDisplay17handleWaylandSyncEv");
    void *(*ask)(void) = (void *(*)(void))dlsym(wl, "ask_focus");
    void **active = dlsym(wl, "active_window");
    int (*flush)(void) = (int (*)(void))dlsym(wl, "flush_queue");
    if (!sync || !ask || !active || !flush) { puts("이름 없음"); return 1; }
    int window;
    *active = &window; sync(NULL); flush();                  // 창이 처음 뜬다
    if (ask() != &window) { puts("처음 포커스가 안 옴"); return 1; }
    // 숨었다 뜬 것이 줄이 풀리기 전에 다 온다
    *active = NULL; sync(NULL);
    int seen = ask() == &window;                             // 줄이 안 풀렸으니 다른 곳에는 아직 이 창이다
    *active = &window; sync(NULL); flush();
    int fast = ask() == &window;
    *active = &window; sync(NULL); flush();                  // 사이사이 줄이 풀린다. 앞의 것이 빠졌어도 다시 맞춘다
    *active = NULL; sync(NULL); flush();
    int gone = ask() == NULL;
    *active = &window; sync(NULL); flush();
    int slow = gone && ask() == &window;
    sync(NULL);                                              // 바뀐 것이 없으면 넣지 않는다
    printf("%s %s %s %d\n", fast ? "있음" : "없음", seen ? "그대로" : "바뀜", slow ? "맞음" : "틀림", flush());
    return 0;
}
