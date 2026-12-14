// qt-focus-test.sh 의 흉내 libQt6Gui.so.6 (pocketop#147): 포커스 사건의 줄과 지금 포커스. 이름은 진짜 Qt 의 것과 같다
#define CHANGED _ZN22QWindowSystemInterface24handleFocusWindowChangedINS_15DefaultDeliveryEEEvP7QWindowN2Qt11FocusReasonE
static void *focus, *queue[16];
static int queued;
void CHANGED(void *window, int reason) { (void)reason; queue[queued++] = window; }
void *_ZN15QGuiApplication11focusWindowEv(void) { return focus; }
// Qt 의 이벤트 루프가 줄을 푸는 것. 같은 창이면 거른다 (processFocusWindowEvent). 정말 바뀐 수를 답한다
int flush_queue(void) {
    int changed = 0;
    for (int i = 0; i < queued; i++) {
        if (focus == queue[i]) continue;
        focus = queue[i];
        changed++;
    }
    queued = 0;
    return changed;
}
