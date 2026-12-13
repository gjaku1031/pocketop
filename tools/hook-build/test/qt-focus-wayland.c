// qt-focus-test.sh 의 흉내 libQt6WaylandClient.so.6 (pocketop#147): 줄에 넣을지를 정하는 자리만 (qwaylanddisplay.cpp 6.10.2)
#define CHANGED _ZN22QWindowSystemInterface24handleFocusWindowChangedINS_15DefaultDeliveryEEEvP7QWindowN2Qt11FocusReasonE
extern void CHANGED(void *window, int reason);
extern void *_ZN15QGuiApplication11focusWindowEv(void);
void *active_window;
void _ZN15QtWaylandClient15QWaylandDisplay17handleWaylandSyncEv(void *self) {
    (void)self;
    if (active_window != _ZN15QGuiApplication11focusWindowEv()) CHANGED(active_window, 7);
}
// 같은 라이브러리의 다른 자리가 묻는 지금 포커스 (입력기 쪽이 그렇다)
void *ask_focus(void) { void *w = _ZN15QGuiApplication11focusWindowEv(); __asm__ volatile(""); return w; }
