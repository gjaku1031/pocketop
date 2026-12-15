/*
 * 시험용 윈도우 프로그램 (wine-paste.sh): 창 paste 를 띄우고, Z:\tmp\in 에서 글자 c 를 읽을 때마다 카카오톡처럼 클립보드를 열어 본 것을 한 줄로 적는다.
 * 창이 있어야 한다: KWin 이 ext-data-control 만 주고 Wine 은 zwlr 만 알아서, Wine 은 키보드를 가진 프로세스에서만 Wayland 의 클립보드를 받는다.
 *   "clip <있는 형식> <CF_DIB> <CF_BITMAP> <CF_UNICODETEXT>\n"
 *   있는 형식: CF_UNICODETEXT·CF_DIB·CF_BITMAP·CF_DIBV5·"PNG" 차례로 1 또는 0
 *   CF_DIB: "dib=<너비>,<높이>,<bpp>,<압축>,<처음 픽셀 여섯>,<끝 픽셀>" (픽셀은 메모리 차례의 BGRA 16진수), 없으면 "dib=-"
 *   CF_BITMAP: "bmp=<너비>,<높이>", 없으면 "bmp=-"
 *   CF_UNICODETEXT: "text=<UTF-16LE 16진수>", 없으면 "text=-"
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
typedef struct { int type, width, height, widthBytes; unsigned short planes, bitsPixel; void *bits; } BITMAP;

#define API __declspec(dllimport)
API HANDLE CreateFileW(const WCHAR *, DWORD, DWORD, void *, DWORD, DWORD, HANDLE);
API HANDLE GetStdHandle(DWORD);
API BOOL ReadFile(HANDLE, void *, DWORD, DWORD *, void *);
API BOOL WriteFile(HANDLE, const void *, DWORD, DWORD *, void *);
API void ExitProcess(UINT) __attribute__((noreturn));
API void *GlobalLock(HANDLE);
API BOOL GlobalUnlock(HANDLE);
API SIZE_T GlobalSize(HANDLE);
API BOOL OpenClipboard(HWND);
API BOOL CloseClipboard(void);
API HANDLE GetClipboardData(UINT);
API BOOL IsClipboardFormatAvailable(UINT);
API UINT RegisterClipboardFormatW(const WCHAR *);
API int GetObjectW(HANDLE, int, void *);
API HANDLE CreateThread(void *, SIZE_T, DWORD (*)(void *), void *, DWORD, DWORD *);
API unsigned short RegisterClassExW(const WNDCLASSEXW *);
API HWND CreateWindowExW(DWORD, const WCHAR *, const WCHAR *, DWORD, int, int, int, int, HWND, HANDLE, HANDLE, void *);
API LRESULT DefWindowProcW(HWND, UINT, WPARAM, LPARAM);
API BOOL GetMessageW(MSG *, HWND, UINT, UINT);
API LRESULT DispatchMessageW(const MSG *);
API BOOL PostMessageW(HWND, UINT, WPARAM, LPARAM);

enum { CF_BITMAP = 2, CF_DIB = 8, CF_UNICODETEXT = 13, CF_DIBV5 = 17, LOOK = 0x8000 /* WM_APP */ };
static HWND window;
static char line[4096];
static int at;

static void put(const char *text) { while (*text && at < (int)sizeof line - 1) line[at++] = *text++; }
static void number(long long n) {
    char digits[24];
    int i = 0;
    if (n < 0) { put("-"); n = -n; }
    do digits[i++] = '0' + n % 10; while (n /= 10);
    while (i && at < (int)sizeof line - 1) line[at++] = digits[--i];
}
static void hex(const unsigned char *bytes, SIZE_T length) {
    for (SIZE_T i = 0; i < length && at < (int)sizeof line - 2; i++) {
        line[at++] = "0123456789abcdef"[bytes[i] >> 4];
        line[at++] = "0123456789abcdef"[bytes[i] & 15];
    }
}

static void look(void) {
    static const UINT formats[] = { CF_UNICODETEXT, CF_DIB, CF_BITMAP, CF_DIBV5, 0 };
    UINT png = RegisterClipboardFormatW(L"PNG");
    HANDLE h;
    const unsigned char *p;
    DWORD done;
    at = 0;
    put("clip ");
    if (!OpenClipboard(0)) { put("open-fail\n"); WriteFile(GetStdHandle((DWORD)-11), line, at, &done, 0); return; }
    for (int i = 0; i < 5; i++) put(IsClipboardFormatAvailable(formats[i] ? formats[i] : png) ? "1" : "0");
    put(" dib=");
    if ((h = GetClipboardData(CF_DIB)) && (p = GlobalLock(h))) {
        const int *head = (const int *)p;
        const unsigned short *bits = (const unsigned short *)(p + 14);
        SIZE_T size = GlobalSize(h), pixels = (size - 40) / 4, first = pixels < 6 ? pixels : 6;
        number(head[1]); put(","); number(head[2]); put(","); number(*bits); put(","); number(head[4]);
        for (SIZE_T i = 0; i < first; i++) { put(","); hex(p + 40 + i * 4, 4); }
        put(","); hex(p + 40 + (pixels - 1) * 4, 4);
        GlobalUnlock(h);
    } else put("-");
    put(" bmp=");
    BITMAP bm;
    if ((h = GetClipboardData(CF_BITMAP)) && GetObjectW(h, sizeof bm, &bm)) { number(bm.width); put(","); number(bm.height); }
    else put("-");
    put(" text=");
    if ((h = GetClipboardData(CF_UNICODETEXT)) && (p = GlobalLock(h))) {
        SIZE_T n = 0;
        while (((const WCHAR *)p)[n]) n++;
        hex(p, n * 2);
        GlobalUnlock(h);
    } else put("-");
    CloseClipboard();
    put("\n");
    WriteFile(GetStdHandle((DWORD)-11), line, at, &done, 0);
}

static LRESULT proc(HWND hwnd, UINT message, WPARAM w, LPARAM l) {
    if (message != LOOK) return DefWindowProcW(hwnd, message, w, l);
    look();
    return 0;
}

static DWORD commands(void *unused) {
    HANDLE in = CreateFileW(L"Z:\\tmp\\in", 0x80000000 /* GENERIC_READ */, 3, 0, 3 /* OPEN_EXISTING */, 0, 0);
    char c;
    DWORD got;
    (void)unused;
    while (ReadFile(in, &c, 1, &got, 0) && got)
        if (c == 'c') PostMessageW(window, LOOK, 0, 0);
    ExitProcess(0);
}

void start(void) {
    static WNDCLASSEXW class = { .cbSize = sizeof class, .proc = proc, .name = L"paste" };
    MSG message;
    DWORD done;
    RegisterClassExW(&class);
    /* WS_OVERLAPPEDWINDOW | WS_VISIBLE */
    window = CreateWindowExW(0, L"paste", L"paste", 0x10CF0000, 0, 0, 400, 300, 0, 0, 0, 0);
    WriteFile(GetStdHandle((DWORD)-11), "ready\n", 6, &done, 0);
    CreateThread(0, 0, commands, 0, 0, 0);
    while (GetMessageW(&message, 0, 0, 0) > 0) DispatchMessageW(&message);
    ExitProcess(0);
}
