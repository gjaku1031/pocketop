// Pocketop: 상류에 없는 우리의 고침 (F-159). Qt 프로그램이 제 창의 포커스를 놓쳐 한글만 안 쳐지는 것을 막는다.
// 목록: docs/UPSTREAM.md U-07 (왜 있고 상류의 무엇이 바뀌면 지우는지)
// build-hook.sh 가 상류 사본의 hook/pocketop/ 에 넣고, patches/pocketop-147-qt-focus.patch 가 넣는 줄을 단다.
//
// 왜: Qt 의 Wayland 쪽(QWaylandDisplay::handleWaylandSync)은 포커스가 바뀌면 바뀐 창(또는 "없음")을 Qt 의 줄에 넣고, 줄은 나중에 풀린다.
//   그런데 넣을지 말지를 **아직 줄이 안 풀린** 지금 포커스와 견줘 정한다. 창이 숨었다 바로 다시 뜨면 "없음" 이나 같은 프로그램의 다른 창이
//   줄에 있는 채로 같은 창이 돌아오고, 바뀐 것이 없다고 보아 넣지 않는다. 뒤이어 앞의 것만 풀려 포커스 창이 비거나 다른 창이 되고,
//   입력기가 주는 글(commit_string)은 버려지거나 그 창으로 간다. 키는 다른 길로 가서 영문·숫자·빈칸은 쳐진다.
//   LibreOffice 는 파일을 열 때 아이콘을 맞추려고 늘 창을 숨겼다 띄운다 (vcl/qt5/QtFrame.cxx SetIcon).
//   Qt 6.10.1 까지는 받은 것을 풀 때마다 줄도 비워 가려져 있었다. 6.10.2 가 그것을 뺐다 (qtbase 44b6b62d83). dev 의 견주기도 그대로다.
// 어떻게: 그 견주기에만 어느 창과도 같지 않은 값을 답해 늘 줄에 넣게 한다. 줄에는 합성기가 알린 차례가 그대로 남고, 정말 바뀐 것이 없으면
//   Qt 가 줄을 풀 때 거른다 (QGuiApplicationPrivate::processFocusWindowEvent 의 첫 견주기). 다른 곳이 묻는 답은 그대로다.
// Qt 가 줄에 넣은 것과 견주게 되면 이 파일과 패치를 지운다 (함수 이름이 바뀌면 저절로 아무 일도 안 한다). 시험은 test/qt-focus-test.sh.

#if !defined(DDNATV_HOST_TEST) && defined(__aarch64__)
// handleWaylandSync 의 자리. 포커스를 처음 줄에 넣을 때 안다: 그 전에는 줄에 아무것도 없어 견주기가 맞다. Qt 는 모두 화면 스레드에서 부른다
static uintptr_t g_dqf_sync = 0, g_dqf_sync_end = 0;

// 진짜 함수. Qt 가 플러그인에 딸려 늦게 올라오면 RTLD_NEXT 에 안 보이므로, 부른 라이브러리와 그것에 딸린 것에서 찾는다 (Qt 의 판과 파일 이름을 안 따진다)
static void *dqf_real(const char *name, void *caller) {
    void *real = dlsym(RTLD_NEXT, name);
    Dl_info at;
    if (real || !dladdr(caller, &at)) return real;
    void *lib = dlopen(at.dli_fname, RTLD_LAZY | RTLD_NOLOAD);
    if (!lib) return NULL;
    real = dlsym(lib, name);
    dlclose(lib);
    return real;
}

// void QWindowSystemInterface::handleFocusWindowChanged<QWindowSystemInterface::DefaultDelivery>(QWindow *, Qt::FocusReason)
__attribute__((visibility("default"))) void
_ZN22QWindowSystemInterface24handleFocusWindowChangedINS_15DefaultDeliveryEEEvP7QWindowN2Qt11FocusReasonE(void *window, int reason) {
    static void (*real)(void *, int) = NULL;
    void *caller = __builtin_return_address(0);
    if (!real) real = (void (*)(void *, int))dqf_real(__func__, caller);
    Dl_info at;
    const ElfW(Sym) *sym = NULL;
    if (!g_dqf_sync && dladdr1(caller, &at, (void **)&sym, RTLD_DL_SYMENT) && at.dli_sname && sym
        && !strcmp(at.dli_sname, "_ZN15QtWaylandClient15QWaylandDisplay17handleWaylandSyncEv")) {
        g_dqf_sync = (uintptr_t)at.dli_saddr;
        g_dqf_sync_end = g_dqf_sync + sym->st_size;
    }
    if (real) real(window, reason);
}

// QWindow *QGuiApplication::focusWindow()
__attribute__((visibility("default"))) void *_ZN15QGuiApplication11focusWindowEv(void) {
    static void *(*real)(void) = NULL;
    static char no_window;   // 어느 창의 자리도 아니다. 그 함수는 견주기만 한다 (6.10.2~6.12.1 의 소스)
    uintptr_t from = (uintptr_t)__builtin_return_address(0);
    if (g_dqf_sync && from >= g_dqf_sync && from < g_dqf_sync_end) return &no_window;
    if (!real) real = (void *(*)(void))dqf_real(__func__, (void *)from);
    return real ? real() : NULL;
}
#endif
