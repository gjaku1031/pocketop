/*
 * 윈도우 프로그램이 트레이에 보내는 것을 받아 표준 출력으로 넘기고, 표준 입력으로 받은 누름을 그 프로그램에 전한다. KDE 쪽은 같은 폴더의 tray.py 가 맡는다.
 * 윈도우 폴더(WINEPREFIX)마다 하나 돈다: 그 폴더의 모든 프로그램이 대상이다. 프로그램 이름은 모른다.
 *
 * shell32 의 Shell_NotifyIcon 은 맨 위에 있는 "Shell_TrayWnd" 창에 WM_COPYDATA 를 보낸다. Wine 의 트레이(explorer)는 Wayland 에서 아이콘을
 * 데스크탑의 트레이로 넘기지 못하므로, 같은 이름의 보이지 않는 창을 그 위에 하나 더 둔다.
 *
 *   나감: "<동작> <프로세스> <내용(16진수)>\n"   동작은 NIM_ADD 0 · NIM_MODIFY 1 · NIM_DELETE 2 · NIM_SETVERSION 4. 내용은 Wine 의 struct notify_data 그대로
 *         "ready\n"                              받을 준비가 됐다
 *         "gone <프로세스>\n"                    아이콘을 둔 프로세스가 끝났다
 *         "front <프로세스> <창> <제목(16진수)>\n" 프로그램이 제 창을 앞으로 불렀다 (SetForegroundWindow). 제목은 UTF-16LE
 *         "name <프로세스> <실행 파일 이름(16진수)>\n" 아이콘을 처음 둔 프로세스의 실행 파일 이름 (경로 없이, UTF-16LE). Wayland 의 창 클래스와 같은 것
 *   들옴: "<창> <받을 메시지> <wParam> <lParam>\n" (10진수). 그대로 보낸다. 입력이 닫히면 끝난다
 *         "<프로세스>\n" 그 프로세스의 최상위 창마다 윈도우를 끌 때처럼 WM_QUERYENDSESSION·WM_ENDSESSION 을 보낸다 (트레이의 '끝내기'):
 *         창을 닫으면 트레이로 숨는 프로그램도 이것으로는 끝난다. 폴더의 다른 프로그램은 그대로다
 *
 * Wayland 의 Wine 은 프로그램이 창을 앞으로 불러도 KWin 에 알리지 못한다 (xdg-activation 이 없다). 메신저에서 이미 열린 대화방을 다시 열면
 * Wine 안에서는 그 창이 앞인데 화면에서는 뒤에 남는다. 그래서 앞 창이 바뀌는 것(EVENT_SYSTEM_FOREGROUND)을 듣고 넘긴다: KWin 에는 tray.py 가 시킨다.
 *
 * Wayland 의 Wine 은 데스크탑에서 복사한 그림(image/png)을 "PNG" 라는 이름의 형식으로만 클립보드에 둔다 (winewayland.drv 의 wayland_data_device.c).
 * 많은 프로그램이 CF_DIB 나 CF_BITMAP 을 찾으므로 붙여넣지 못한다. 그래서 클립보드에 PNG 만 있으면 그것을 풀어 CF_DIB 를 더한다.
 * 클립보드를 비우지 않고 더하기만 한다: 주인이 Wine 의 클립보드 창 그대로라 Wine 이 같은 그림을 Wayland 에 다시 내놓지 않는다 (Klipper 에 두 번 남지 않는다).
 * 그래서 늦게 만들기(SetClipboardData(형식, NULL))는 쓰지 못한다: WM_RENDERFORMAT 은 주인에게 간다. Wine 이 PNG 를 들일 때 바로 푼다.
 * KWin 은 ext-data-control 만 주고 Wine 은 zwlr-data-control 만 알아서, Wine 은 키보드를 가진 프로세스가 Wayland 의 클립보드를 들인다:
 * 프로그램의 창에 들어갈 때마다 다시 들이고, 그때마다 다시 푼다.
 *
 * 빌드: 같은 폴더의 build.sh. C 런타임 없이 만든다.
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
API BOOL QueryFullProcessImageNameW(HANDLE, DWORD, WCHAR *, DWORD *);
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
API BOOL EnumWindows(BOOL (*)(HWND, LPARAM), LPARAM);
API HWND GetWindow(HWND, UINT);
API LRESULT SendMessageTimeoutW(HWND, UINT, WPARAM, LPARAM, UINT, UINT, WPARAM *);
API HANDLE GlobalAlloc(UINT, SIZE_T);
API void *GlobalLock(HANDLE);
API BOOL GlobalUnlock(HANDLE);
API SIZE_T GlobalSize(HANDLE);
API HANDLE GlobalFree(HANDLE);
API BOOL AddClipboardFormatListener(HWND);
API UINT RegisterClipboardFormatW(const WCHAR *);
API BOOL IsClipboardFormatAvailable(UINT);
API BOOL OpenClipboard(HWND);
API BOOL CloseClipboard(void);
API HANDLE GetClipboardData(UINT);
API HANDLE SetClipboardData(UINT, HANDLE);
API DWORD GetClipboardSequenceNumber(void);

/* WIC(windowscodecs) 의 COM 객체: 함수표에서 몇 번째인지로 부른다 (include/wincodec.idl 의 차례) */
typedef int HRESULT;
typedef struct { DWORD a; unsigned short b, c; unsigned char d[8]; } GUID;
typedef struct { void **table; } COM;
typedef struct { int x, y, width, height; } WICRect;
#define CALL(object, slot, type, ...) ((type)(object)->table[slot])((object), ##__VA_ARGS__)
API HRESULT CoInitializeEx(void *, DWORD);
API HRESULT WICCreateImagingFactory_Proxy(UINT, COM **);
API HRESULT WICConvertBitmapSource(const GUID *, COM *, COM **);

enum { WM_COPYDATA = 0x4a, WM_CLIPBOARDUPDATE = 0x31d, CF_DIB = 8, NIM_ADD = 0, MOST = 32, HEAD = 8 /* notify_data 의 hWnd, uID */ };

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

static void hex16(char **to, const WCHAR *text, int length) {   /* UTF-16LE: 작은 바이트 먼저 */
    char *p = *to;
    for (int i = 0; i < length; i++) {
        const unsigned char bytes[2] = { text[i] & 255, text[i] >> 8 };
        for (int j = 0; j < 2; j++) {
            *p++ = "0123456789abcdef"[bytes[j] >> 4];
            *p++ = "0123456789abcdef"[bytes[j] & 15];
        }
    }
    *to = p;
}

/* 처음 아이콘을 둔 프로세스: 끝나는 것을 지켜보고, 실행 파일 이름을 한 번 알린다 */
static void watch(DWORD pid) {
    static const char head[] = "name ";
    HANDLE process;
    WCHAR path[260];
    DWORD size = sizeof path / sizeof *path;
    char line[sizeof head + 12 + 4 * sizeof path / sizeof *path], *p = line;
    for (DWORD i = 0; i < count; i++) if (pids[i] == pid) return;
    /* 0x1000 = PROCESS_QUERY_LIMITED_INFORMATION (이름), 0x100000 = SYNCHRONIZE (끝남) */
    if (count == MOST || !(process = OpenProcess(0x101000, 0, pid))) return;
    processes[count] = process;
    pids[count++] = pid;
    if (!QueryFullProcessImageNameW(process, 0, path, &size) || !size || size >= sizeof path / sizeof *path) return;
    DWORD start = size;
    while (start && path[start - 1] != '\\' && path[start - 1] != '/') start--;
    for (const char *h = head; *h; h++) *p++ = *h;
    p = number(p, pid);
    *p++ = ' ';
    hex16(&p, path + start, (int)(size - start));
    *p++ = '\n';
    say(line, (DWORD)(p - line));
}

/* 윈도우를 끌 때처럼 그 프로세스의 최상위 창(주인이 없는 창)마다 묻고 알린다. 답하지 않는 창은 5초까지 기다린다 */
static BOOL end_window(HWND hwnd, LPARAM pid) {
    DWORD owner = 0;
    WPARAM answer;
    GetWindowThreadProcessId(hwnd, &owner);
    if (owner != (DWORD)pid || GetWindow(hwnd, 4 /* GW_OWNER */)) return 1;
    /* 1 = ENDSESSION_CLOSEAPP, 2 = SMTO_ABORTIFHUNG */
    SendMessageTimeoutW(hwnd, 0x11 /* WM_QUERYENDSESSION */, 0, 1, 2, 5000, &answer);
    SendMessageTimeoutW(hwnd, 0x16 /* WM_ENDSESSION */, 1, 1, 2, 5000, &answer);
    return 1;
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
    hex16(&p, title, length);
    *p++ = '\n';
    say(line, (DWORD)(p - line));
}

static HWND tray;
static UINT png;

static void release(COM *object) {
    if (object) CALL(object, 2, UINT (*)(COM *));
}

/* PNG → CF_DIB: BITMAPINFOHEADER 뒤에 아래 줄부터 32bpp BI_RGB. 투명한 곳은 흰 바탕에 얹고 네 번째 바이트는 255 로 둔다:
 * 그 바이트를 알파로 읽는 프로그램과 버리는 프로그램이 같은 그림을 본다. CF_BITMAP 과 CF_DIBV5 는 Wine 이 CF_DIB 에서 만든다 */
static HANDLE dib(const void *bytes, DWORD size) {
    static const GUID pbgra = { 0x6fddc324, 0x4e03, 0x4bfe, { 0xb1, 0x85, 0x3d, 0x77, 0x76, 0x8d, 0xc9, 0x10 } };   /* GUID_WICPixelFormat32bppPBGRA */
    static COM *factory;
    COM *stream = 0, *decoder = 0, *frame = 0, *pixels = 0;
    HANDLE made = 0;
    unsigned char *to = 0;
    UINT width = 0, height = 0;
    if (!factory && WICCreateImagingFactory_Proxy(0x0236 /* WINCODEC_SDK_VERSION */, &factory) < 0) factory = 0;
    if (!factory
        || CALL(factory, 14, HRESULT (*)(COM *, COM **), &stream) < 0                              /* CreateStream */
        || CALL(stream, 16, HRESULT (*)(COM *, const void *, DWORD), bytes, size) < 0              /* InitializeFromMemory */
        || CALL(factory, 4, HRESULT (*)(COM *, COM *, const GUID *, DWORD, COM **), stream, 0, 0, &decoder) < 0   /* CreateDecoderFromStream */
        || CALL(decoder, 13, HRESULT (*)(COM *, UINT, COM **), 0, &frame) < 0                      /* GetFrame */
        || WICConvertBitmapSource(&pbgra, frame, &pixels) < 0
        || CALL(pixels, 3, HRESULT (*)(COM *, UINT *, UINT *), &width, &height) < 0                /* GetSize */
        /* 머리의 크기는 LONG, 픽셀의 크기는 DWORD 에 들어가야 한다 */
        || !width || !height || width > (0x7fffffff - 40) / 4 / height
        || !(made = GlobalAlloc(2 /* GMEM_MOVEABLE */, 40 + (SIZE_T)width * height * 4)) || !(to = GlobalLock(made)))
        goto done;
    DWORD row = width * 4, *head = (DWORD *)to;
    head[0] = 40;                   /* biSize */
    head[1] = width;
    head[2] = height;               /* 양수: 아래 줄부터 */
    head[3] = 1 | 32 << 16;         /* biPlanes, biBitCount */
    head[4] = 0;                    /* BI_RGB */
    head[5] = row * height;
    head[6] = head[7] = head[8] = head[9] = 0;
    for (UINT y = 0; y < height; y++) {
        const WICRect line = { 0, (int)y, (int)width, 1 };
        unsigned char *p = to + 40 + (SIZE_T)(height - 1 - y) * row;
        if (CALL(pixels, 7, HRESULT (*)(COM *, const WICRect *, UINT, UINT, unsigned char *), &line, row, row, p) < 0) {   /* CopyPixels */
            GlobalUnlock(made);
            GlobalFree(made);
            made = 0;
            goto done;
        }
        /* 알파를 곱한 값이라 흰 바탕에 얹는 것은 255 - 알파를 더하는 것 */
        for (unsigned char *end = p + row; p < end; p += 4) {
            unsigned char clear = 255 - p[3];
            p[0] += clear;
            p[1] += clear;
            p[2] += clear;
            p[3] = 255;
        }
    }
    GlobalUnlock(made);
done:
    if (made && !to) { GlobalFree(made); made = 0; }
    release(pixels);
    release(frame);
    release(decoder);
    release(stream);
    return made;
}

/* 클립보드에 PNG 만 있으면 CF_DIB 를 더한다. 비우지 않으므로 주인과 다른 형식은 그대로다. 글자(CF_UNICODETEXT)만 있을 때는 아무것도 하지 않는다.
 * 더하고 나면 바뀜이 한 번 더 오지만 그때는 CF_DIB 가 있어 멈춘다.
 * 읽기와 더하기는 따로 연다. 클립보드를 연 동안 다른 프로그램은 열지 못하므로 푸는 동안은 닫아 둔다. 또 늦게 만든 형식을 읽은 그 열기에서 더하면
 * Wine 이 바뀜으로 치지 않는다: CF_BITMAP 을 만들지 않고 알리지도 않는다 (wine-paste-test.sh 로 봄) */
static void bridge(void) {
    HANDLE source, made = 0;
    unsigned char *copy = 0;
    const unsigned char *bytes;
    SIZE_T size = 0;
    DWORD seen;
    if (!IsClipboardFormatAvailable(png) || IsClipboardFormatAvailable(CF_DIB) || !OpenClipboard(tray)) return;
    if ((source = GetClipboardData(png)) && (bytes = GlobalLock(source))) {
        size = GlobalSize(source);
        if (size && size <= 0x7fffffff && (copy = HeapAlloc(GetProcessHeap(), 0, size)))
            for (SIZE_T i = 0; i < size; i++) copy[i] = bytes[i];
        GlobalUnlock(source);
    }
    seen = GetClipboardSequenceNumber();
    CloseClipboard();
    if (!copy) return;
    made = dib(copy, (DWORD)size);
    HeapFree(GetProcessHeap(), 0, copy);
    if (!made) return;
    /* 푸는 동안 다른 것이 복사됐으면 그 그림이 아니다 */
    if (!OpenClipboard(tray)) { GlobalFree(made); return; }
    if (GetClipboardSequenceNumber() != seen || IsClipboardFormatAvailable(CF_DIB) || !SetClipboardData(CF_DIB, made)) GlobalFree(made);
    CloseClipboard();
}

static LRESULT window(HWND hwnd, UINT message, WPARAM w, LPARAM l) {
    if (message == WM_CLIPBOARDUPDATE) { bridge(); return 0; }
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
                } else if (at == 0 && n[0] > 0) {
                    EnumWindows(end_window, n[0]);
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
    if (!RegisterClassExW(&class) || !(tray = CreateWindowExW(0x08000088, name, 0, 0x80000000, 0, 0, 0, 0, 0, 0, 0, 0))) ExitProcess(1);
    say("ready\n", 6);
    /* 먼저 떠 있던 프로그램은 이 말을 들으면 아이콘을 다시 보낸다 */
    SendNotifyMessageW((HWND)0xffff, RegisterWindowMessageW(L"TaskbarCreated"), 0, 0);
    /* 0x0003 = EVENT_SYSTEM_FOREGROUND. 0x0002 = WINEVENT_OUTOFCONTEXT | WINEVENT_SKIPOWNPROCESS: 이 스레드의 메시지 고리에서 받는다 */
    SetWinEventHook(3, 3, 0, foreground, 0, 0, 2);
    /* 2 = COINIT_APARTMENTTHREADED: WIC 는 이 스레드에서만 쓴다. 듣기 전에 이미 있던 그림도 한 번 본다 */
    CoInitializeEx(0, 2);
    png = RegisterClipboardFormatW(L"PNG");
    AddClipboardFormatListener(tray);
    bridge();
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
