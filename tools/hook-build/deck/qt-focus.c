// Pocketop: 상류에 없는 우리의 고침 (pocketop#147, F-159). Qt 프로그램이 제 창의 포커스를 놓쳐 한글만 안 쳐지는 것을 막는다.
// build-hook.sh 가 상류 사본의 hook/deck/ 에 넣고, patches/deck-147-qt-focus.patch 가 넣는 줄을 단다.
//
// 왜: Qt 의 Wayland 쪽(QWaylandDisplay::handleWaylandSync)은 포커스가 바뀌면 "포커스 없음"·"이 창" 을 Qt 의 줄에 넣고, 줄은 나중에 풀린다.
//   그런데 넣을지 말지를 **아직 줄이 안 풀린** 지금 포커스와 견줘 정한다. 창이 숨었다 바로 다시 뜨면 "없음" 이 줄에 있는 채로 같은 창이 돌아오고,
//   바뀐 것이 없다고 보아 넣지 않는다. 뒤이어 "없음" 만 풀려 포커스 창이 비고, 입력기가 주는 글(commit_string)은 갈 곳이 없어 버려진다.
//   키는 다른 길로 가서 영문·숫자·빈칸은 쳐진다. LibreOffice 는 파일을 열 때 아이콘을 맞추려고 늘 창을 숨겼다 띄운다 (vcl/qt5/QtFrame.cxx SetIcon).
//   Qt 6.10.1 까지는 받은 것을 풀 때마다 줄도 비워 가려져 있었다. 6.10.2 가 그것을 뺐다 (qtbase 44b6b62d83). dev 의 견주기도 그대로다.
// 어떻게: 마지막으로 줄에 넣은 것이 "없음" 이고 아직 안 풀렸으면, 그 견주기에만 지금 포커스를 "없음" 으로 답한다. 다른 곳이 묻는 답은 그대로다.
// Qt 가 줄에 넣은 것과 견주게 되면 이 파일과 패치를 지운다 (함수 이름이 바뀌면 저절로 아무 일도 안 한다). 시험은 test/qt-focus-test.sh.

#if !defined(DDNATV_HOST_TEST) && defined(__aarch64__)
// "포커스 없음" 을 줄에 넣었고 풀린 것을 아직 못 보았으면, 그것을 넣은 handleWaylandSync 의 자리. 아니면 0. Qt 는 모두 화면 스레드에서 부른다
static uintptr_t g_dqf_sync = 0, g_dqf_sync_end = 0;

// Qt 는 플러그인의 딸린 것으로 늦게 올라와 RTLD_NEXT 에 안 보일 수 있다. 부른 쪽이 이미 올린 것만 찾는다
static void *dqf_real(const char *name) {
    static const char *const libs[] = {"libQt6Gui.so.6", "libQt5Gui.so.5"};
    void *real = dlsym(RTLD_NEXT, name);
    for (size_t i = 0; !real && i < sizeof(libs) / sizeof(libs[0]); i++) {
        void *gui = dlopen(libs[i], RTLD_LAZY | RTLD_NOLOAD);
        if (!gui) continue;
        real = dlsym(gui, name);
        dlclose(gui);
    }
    return real;
}

// void QWindowSystemInterface::handleFocusWindowChanged<QWindowSystemInterface::DefaultDelivery>(QWindow *, Qt::FocusReason)
__attribute__((visibility("default"))) void
_ZN22QWindowSystemInterface24handleFocusWindowChangedINS_15DefaultDeliveryEEEvP7QWindowN2Qt11FocusReasonE(void *window, int reason) {
    static void (*real)(void *, int) = NULL;
    if (!real) real = (void (*)(void *, int))dqf_real(__func__);
    g_dqf_sync = 0;
    Dl_info at;
    const ElfW(Sym) *sym = NULL;
    if (!window && dladdr1(__builtin_return_address(0), &at, (void **)&sym, RTLD_DL_SYMENT) && at.dli_sname && sym
        && !strcmp(at.dli_sname, "_ZN15QtWaylandClient15QWaylandDisplay17handleWaylandSyncEv")) {
        g_dqf_sync = (uintptr_t)at.dli_saddr;
        g_dqf_sync_end = g_dqf_sync + sym->st_size;
    }
    if (real) real(window, reason);
}

// QWindow *QGuiApplication::focusWindow()
__attribute__((visibility("default"))) void *_ZN15QGuiApplication11focusWindowEv(void) {
    static void *(*real)(void) = NULL;
    if (!real) real = (void *(*)(void))dqf_real(__func__);
    void *window = real ? real() : NULL;
    if (!g_dqf_sync) return window;
    if (!window) g_dqf_sync = 0;   // 풀렸다
    uintptr_t from = (uintptr_t)__builtin_return_address(0);
    return g_dqf_sync && from >= g_dqf_sync && from < g_dqf_sync_end ? NULL : window;
}
#endif
