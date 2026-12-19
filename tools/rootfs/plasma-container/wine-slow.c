/*
 * 시험용 윈도우 프로그램 (wine-app.sh): 4초 동안 창 없이 있다가 창 slow 를 띄운다. 처음 준비와 x86 번역으로 창이 늦게 뜨는 프로그램의 흉내다.
 * 창이 뜨면 표준 출력에 "window" 를 적고, 창을 닫거나 끝내라는 말(WM_ENDSESSION)을 받으면 "ended" 를 적고 끝난다.
 */
typedef unsigned int UINT, DWORD;
typedef unsigned short WCHAR;
typedef int BOOL;
typedef void *HANDLE, *HWND;
typedef long long LPARAM, LRESULT;
typedef unsigned long long WPARAM;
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
API void Sleep(DWORD);
API void ExitProcess(UINT) __attribute__((noreturn));
API unsigned short RegisterClassExW(const WNDCLASSEXW *);
API HWND CreateWindowExW(DWORD, const WCHAR *, const WCHAR *, DWORD, int, int, int, int, HWND, HANDLE, HANDLE, void *);
API LRESULT DefWindowProcW(HWND, UINT, WPARAM, LPARAM);
API BOOL GetMessageW(MSG *, HWND, UINT, UINT);
API LRESULT DispatchMessageW(const MSG *);

static void say(const char *text) {
    DWORD length = 0, done;
    while (text[length]) length++;
    WriteFile(GetStdHandle((DWORD)-11), text, length, &done, 0);
}

static LRESULT window(HWND hwnd, UINT message, WPARAM w, LPARAM l) {
    if ((message == 0x16 /* WM_ENDSESSION */ && w) || message == 0x10 /* WM_CLOSE */) { say("ended\n"); ExitProcess(0); }
    return DefWindowProcW(hwnd, message, w, l);
}

void start(void) {
    static WNDCLASSEXW class = { .cbSize = sizeof class, .proc = window, .name = L"slow" };
    MSG message;
    Sleep(4000);
    RegisterClassExW(&class);
    CreateWindowExW(0, L"slow", L"slow", 0x10CF0000 /* WS_OVERLAPPEDWINDOW | WS_VISIBLE */, 0, 0, 400, 300, 0, 0, 0, 0);
    say("window\n");
    while (GetMessageW(&message, 0, 0, 0) > 0) DispatchMessageW(&message);
    ExitProcess(0);
}
