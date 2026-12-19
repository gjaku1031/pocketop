/*
 * 시험용 x64 윈도우 콘솔 프로그램 (wine-app.sh): arm64 Wine 에서는 x86 번역기(FEX)로 돈다. 조금 일하고 "x64 <값>" 을 적고 끝난다.
 * FEX 가 번역을 디스크 캐시에 남기는지 본다.
 */
typedef unsigned int UINT, DWORD;
typedef int BOOL;
typedef void *HANDLE;

#define API __declspec(dllimport)
API HANDLE GetStdHandle(DWORD);
API BOOL WriteFile(HANDLE, const void *, DWORD, DWORD *, void *);
API void ExitProcess(UINT) __attribute__((noreturn));

void start(void) {
    char line[] = "x64 00000000\n";
    DWORD done, h = 2166136261u;
    for (DWORD i = 0; i < 3000000; i++) h = (h ^ (i & 255)) * 16777619u;
    for (int i = 0; i < 8; i++) line[4 + i] = "0123456789abcdef"[h >> (28 - 4 * i) & 15];
    WriteFile(GetStdHandle((DWORD)-11), line, sizeof line - 1, &done, 0);
    ExitProcess(0);
}
