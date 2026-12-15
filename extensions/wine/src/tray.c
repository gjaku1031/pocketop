/*
 * 윈도우 프로그램이 트레이에 보내는 것을 받아 표준 출력으로 넘기고, 표준 입력으로 받은 누름을 그 프로그램에 전한다. KDE 쪽은 bin/pocketop-wine 이 맡는다.
 *
 * shell32 의 Shell_NotifyIcon 은 맨 위에 있는 "Shell_TrayWnd" 창에 WM_COPYDATA 를 보낸다. Wine 의 트레이(explorer)는 Wayland 에서 아이콘을
 * 데스크탑의 트레이로 넘기지 못하므로, 같은 이름의 보이지 않는 창을 그 위에 하나 더 둔다.
 *
 *   나감: "<동작> <프로세스> <내용(16진수)>\n"   동작은 NIM_ADD 0 · NIM_MODIFY 1 · NIM_DELETE 2 · NIM_SETVERSION 4. 내용은 Wine 의 struct notify_data 그대로
 *         "ready\n"                              받을 준비가 됐다
 *         "gone <프로세스>\n"                    아이콘을 둔 프로세스가 끝났다
 *         "front <프로세스> <창> <제목(16진수)>\n" 프로그램이 제 창을 앞으로 불렀다 (SetForegroundWindow). 제목은 UTF-16LE
 *   들옴: "<창> <받을 메시지> <wParam> <lParam>\n" (10진수). 그대로 보낸다. 입력이 닫히면 끝난다
 *
 * Wayland 의 Wine 은 프로그램이 창을 앞으로 불러도 KWin 에 알리지 못한다 (xdg-activation 이 없다). 카카오톡에서 이미 열린 채팅방을 다시 열면
 * Wine 안에서는 그 창이 앞인데 화면에서는 뒤에 남는다. 그래서 앞 창이 바뀌는 것(EVENT_SYSTEM_FOREGROUND)을 듣고 넘긴다: KWin 에는 bin/pocketop-wine 이 시킨다.
 *
 * 빌드: src/build.sh. C 런타임 없이 만든다.
 */
typedef unsigned int UINT, DWORD;
typedef unsigned short WCHAR;
typedef int BOOL;
typedef void *HANDLE, *HWND, *HWINEVENTHOOK;
typedef long long LPARAM, LRESULT;
typedef unsigned long long WPARAM, SIZE_T;
typedef struct { LPARAM dwData; DWORD cbData; void *lpData; } COPYDATASTRUCT;
typedef struct { HWND hwnd; UINT message; WPARAM wParam; LPARAM lParam; DWORD time; int x, y; DWORD extra; } MSG;
typedef struct {
    UINT cbSize, style;
    LRESULT (*proc)(HWND, UINT, WPARAM, LPARAM);
    int clsExtra, wndExtra;
    HANDLE instance, icon, cursor, background;
    const WCHAR *menu, *name;
    HANDLE small;
} WNDCLASSEXW;

#define API __declspec(dllimport)
API HANDLE GetStdHandle(DWORD);
API BOOL WriteFile(HANDLE, const void *, DWORD, DWORD *, void *);
API BOOL ReadFile(HANDLE, void *, DWORD, DWORD *, void *);
API HANDLE GetProcessHeap(void);
API void *HeapAlloc(HANDLE, DWORD, SIZE_T);
API BOOL HeapFree(HANDLE, DWORD, void *);
API HANDLE CreateThread(void *, SIZE_T, DWORD (*)(void *), void *, DWORD, DWORD *);
API HANDLE OpenProcess(DWORD, BOOL, DWORD);
API BOOL CloseHandle(HANDLE);
API void ExitProcess(UINT) __attribute__((noreturn));
API unsigned short RegisterClassExW(const WNDCLASSEXW *);
API HWND CreateWindowExW(DWORD, const WCHAR *, const WCHAR *, DWORD, int, int, int, int, HWND, HANDLE, HANDLE, void *);
API LRESULT DefWindowProcW(HWND, UINT, WPARAM, LPARAM);
API BOOL PeekMessageW(MSG *, HWND, UINT, UINT, UINT);
API LRESULT DispatchMessageW(const MSG *);
API DWORD MsgWaitForMultipleObjects(DWORD, const HANDLE *, BOOL, DWORD, DWORD);
API DWORD GetWindowThreadProcessId(HWND, DWORD *);
API UINT RegisterWindowMessageW(const WCHAR *);
API BOOL SendNotifyMessageW(HWND, UINT, WPARAM, LPARAM);
API BOOL AllowSetForegroundWindow(DWORD);
API HWINEVENTHOOK SetWinEventHook(DWORD, DWORD, HANDLE, void (*)(HWINEVENTHOOK, DWORD, HWND, int, int, DWORD, DWORD), DWORD, DWORD, DWORD);
API int InternalGetWindowText(HWND, WCHAR *, int);

enum { WM_COPYDATA = 0x4a, NIM_ADD = 0, MOST = 32, HEAD = 8 /* notify_data 의 hWnd, uID */ };

static HANDLE out;
/* 아이콘을 둔 프로세스. 프로세스마다 하나 */
static HANDLE processes[MOST];
static DWORD pids[MOST], count;

static void say(const char *text, DWORD length) {
    DWORD done;
    while (length && WriteFile(out, text, length, &done, 0) && done) { text += done; length -= done; }
}

static char *number(char *to, DWORD n) {
    char digits[10];
    int i = 0;
    do digits[i++] = '0' + n % 10; while (n /= 10);
    while (i) *to++ = digits[--i];
    return to;
}

static void watch(DWORD pid) {
    HANDLE process;
    for (DWORD i = 0; i < count; i++) if (pids[i] == pid) return;
    if (count == MOST || !(process = OpenProcess(0x100000 /* SYNCHRONIZE */, 0, pid))) return;
    processes[count] = process;
    pids[count++] = pid;
}

/* 앞 창이 바뀌었다. 제목은 InternalGetWindowText 로 읽는다: 메시지를 보내지 않으므로 그 프로그램이 바빠도 기다리지 않는다 */
static void foreground(HWINEVENTHOOK hook, DWORD event, HWND hwnd, int object, int child, DWORD thread, DWORD time) {
    static const char head[] = "front ";
    WCHAR title[256];
    char line[sizeof head + 24 + 4 * sizeof title / sizeof *title], *p = line;
    DWORD pid = 0;
    int length;
    (void)hook; (void)event; (void)child; (void)thread; (void)time;
    if (!hwnd || object != 0 /* OBJID_WINDOW */) return;
    length = InternalGetWindowText(hwnd, title, sizeof title / sizeof *title);
    GetWindowThreadProcessId(hwnd, &pid);
    for (const char *h = head; *h; h++) *p++ = *h;
    p = number(p, pid);
    *p++ = ' ';
    p = number(p, (DWORD)(LPARAM)hwnd);
    *p++ = ' ';
    for (int i = 0; i < length; i++) {   /* UTF-16LE: 작은 바이트 먼저 */
        const unsigned char bytes[2] = { title[i] & 255, title[i] >> 8 };
        for (int j = 0; j < 2; j++) {
            *p++ = "0123456789abcdef"[bytes[j] >> 4];
            *p++ = "0123456789abcdef"[bytes[j] & 15];
        }
    }
    *p++ = '\n';
    say(line, (DWORD)(p - line));
}

static LRESULT window(HWND hwnd, UINT message, WPARAM w, LPARAM l) {
    if (message != WM_COPYDATA) return DefWindowProcW(hwnd, message, w, l);
    const COPYDATASTRUCT *copy = (const COPYDATASTRUCT *)l;
    const unsigned char *data = copy->lpData;
    if (copy->cbData < HEAD || copy->cbData > 1 << 24) return 0;
    DWORD pid = 0;
    GetWindowThreadProcessId((HWND)(LPARAM)*(const int *)data, &pid);
    char *line = HeapAlloc(GetProcessHeap(), 0, 32 + 2 * (SIZE_T)copy->cbData), *p = line;
    if (!line) return 0;
    if (copy->dwData == NIM_ADD) watch(pid);
    p = number(p, (DWORD)copy->dwData);
    *p++ = ' ';
    p = number(p, pid);
    *p++ = ' ';
    for (DWORD i = 0; i < copy->cbData; i++) {
        *p++ = "0123456789abcdef"[data[i] >> 4];
        *p++ = "0123456789abcdef"[data[i] & 15];
    }
    *p++ = '\n';
    say(line, (DWORD)(p - line));
    HeapFree(GetProcessHeap(), 0, line);
    return 1;
}

static DWORD presses(void *unused) {
    HANDLE in = GetStdHandle((DWORD)-10);
    char text[256];
    LPARAM n[4] = { 0 };
    DWORD got, at = 0;
    int minus = 0;
    (void)unused;
    while (ReadFile(in, text, sizeof text, &got, 0) && got) {
        for (DWORD i = 0; i < got; i++) {
            char c = text[i];
            if (c == '-') minus = 1;
            else if (c >= '0' && c <= '9') n[at] = n[at] * 10 + (minus ? '0' - c : c - '0');
            else if (c == ' ' && at < 3) { at++; minus = 0; }
            else if (c == '\n') {
                if (at == 3) {
                    DWORD pid = 0;
                    GetWindowThreadProcessId((HWND)n[0], &pid);
                    AllowSetForegroundWindow(pid);
                    SendNotifyMessageW((HWND)n[0], (UINT)n[1], (WPARAM)n[2], n[3]);
                }
                n[0] = n[1] = n[2] = n[3] = 0;
                at = 0;
                minus = 0;
            }
        }
    }
    ExitProcess(0);
}

void start(void) {
    static const WCHAR name[] = L"Shell_TrayWnd";
    static WNDCLASSEXW class = { .cbSize = sizeof class, .proc = window, .name = name };
    MSG message;
    out = GetStdHandle((DWORD)-11);
    /* 맨 위(WS_EX_TOPMOST)에 두어 explorer 의 것보다 먼저 찾아지게. 보이지 않는 창이라 화면에는 나오지 않는다 */
    if (!RegisterClassExW(&class) || !CreateWindowExW(0x08000088, name, 0, 0x80000000, 0, 0, 0, 0, 0, 0, 0, 0)) ExitProcess(1);
    say("ready\n", 6);
    /* 먼저 떠 있던 프로그램은 이 말을 들으면 아이콘을 다시 보낸다 */
    SendNotifyMessageW((HWND)0xffff, RegisterWindowMessageW(L"TaskbarCreated"), 0, 0);
    /* 0x0003 = EVENT_SYSTEM_FOREGROUND. 0x0002 = WINEVENT_OUTOFCONTEXT | WINEVENT_SKIPOWNPROCESS: 이 스레드의 메시지 고리에서 받는다 */
    SetWinEventHook(3, 3, 0, foreground, 0, 0, 2);
    CreateThread(0, 0, presses, 0, 0, 0);
    for (;;) {
        DWORD which = MsgWaitForMultipleObjects(count, processes, 0, 0xffffffff, 0x1cff /* QS_ALLINPUT */);
        if (which < count) {
            char line[20] = "gone ", *p = number(line + 5, pids[which]);
            *p++ = '\n';
            CloseHandle(processes[which]);
            processes[which] = processes[--count];
            pids[which] = pids[count];
            say(line, (DWORD)(p - line));
        } else if (which == 0xffffffff) ExitProcess(1);
        while (PeekMessageW(&message, 0, 0, 0, 1)) DispatchMessageW(&message);
    }
}
