/*
 * 시험용 윈도우 프로그램 (wine-raise.sh): 창 raise-A 와 raise-B 를 띄우고, Z:\tmp\in 에서 읽은 글자마다 그 창을 SetForegroundWindow 로 부른다.
 * 카카오톡에서 이미 열린 채팅방을 다시 열 때 하는 일이다. 표준 출력에 "set ok|fail" 과 Wine 이 그 창을 앞으로 쳤는지("fg yes|no")를 적는다.
 */
typedef unsigned int UINT, DWORD;
typedef unsigned short WCHAR;
typedef int BOOL;
typedef void *HANDLE, *HWND;
typedef long long LPARAM, LRESULT;
typedef unsigned long long WPARAM, SIZE_T;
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
API HANDLE CreateFileW(const WCHAR *, DWORD, DWORD, void *, DWORD, DWORD, HANDLE);
API HANDLE GetStdHandle(DWORD);
API BOOL ReadFile(HANDLE, void *, DWORD, DWORD *, void *);
API BOOL WriteFile(HANDLE, const void *, DWORD, DWORD *, void *);
API HANDLE CreateThread(void *, SIZE_T, DWORD (*)(void *), void *, DWORD, DWORD *);
API void ExitProcess(UINT) __attribute__((noreturn));
API unsigned short RegisterClassExW(const WNDCLASSEXW *);
API HWND CreateWindowExW(DWORD, const WCHAR *, const WCHAR *, DWORD, int, int, int, int, HWND, HANDLE, HANDLE, void *);
API LRESULT DefWindowProcW(HWND, UINT, WPARAM, LPARAM);
API BOOL GetMessageW(MSG *, HWND, UINT, UINT);
API LRESULT DispatchMessageW(const MSG *);
API BOOL SetForegroundWindow(HWND);
API BOOL ShowWindow(HWND, int);
API BOOL PostMessageW(HWND, UINT, WPARAM, LPARAM);
API HWND GetForegroundWindow(void);

enum { CALL = 0x8000 /* WM_APP */, SW_RESTORE = 9 };
static HWND a, b;

static void say(const char *text) {
    DWORD length = 0, done;
    while (text[length]) length++;
    WriteFile(GetStdHandle((DWORD)-11), text, length, &done, 0);
}

static LRESULT window(HWND hwnd, UINT message, WPARAM w, LPARAM l) {
    if (message != CALL) return DefWindowProcW(hwnd, message, w, l);
    HWND to = w ? b : a;
    ShowWindow(to, SW_RESTORE);
    say(SetForegroundWindow(to) ? "set ok\n" : "set fail\n");
    say(GetForegroundWindow() == to ? "fg yes\n" : "fg no\n");
    return 0;
}

static DWORD commands(void *unused) {
    HANDLE in = CreateFileW(L"Z:\\tmp\\in", 0x80000000 /* GENERIC_READ */, 3, 0, 3 /* OPEN_EXISTING */, 0, 0);
    char c;
    DWORD got;
    (void)unused;
    while (ReadFile(in, &c, 1, &got, 0) && got)
        if (c == 'a' || c == 'b') PostMessageW(a, CALL, c == 'b', 0);
    ExitProcess(0);
}

void start(void) {
    static WNDCLASSEXW class = { .cbSize = sizeof class, .proc = window, .name = L"raise" };
    MSG message;
    RegisterClassExW(&class);
    /* WS_OVERLAPPEDWINDOW | WS_VISIBLE */
    a = CreateWindowExW(0, L"raise", L"raise-A", 0x10CF0000, 0, 0, 400, 300, 0, 0, 0, 0);
    b = CreateWindowExW(0, L"raise", L"raise-B", 0x10CF0000, 100, 100, 400, 300, 0, 0, 0, 0);
    say("ready\n");
    CreateThread(0, 0, commands, 0, 0, 0);
    while (GetMessageW(&message, 0, 0, 0) > 0) DispatchMessageW(&message);
    ExitProcess(0);
}
