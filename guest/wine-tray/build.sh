#!/bin/bash
# tray.c → guest/rootfs/usr/local/lib/pocketop/wine/tray.exe. clang·lld·llvm 이 있어야 한다 (우분투 26.04 의 21.1.8). 같은 판이면 늘 같은 파일이 나온다: tools/rootfs/wine-tray-test.sh 가 본다
# usage: build.sh <나올 파일>
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd); to=$(realpath -m "$1"); work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
library() { printf 'LIBRARY %s.dll\nEXPORTS\n' "$1" > "$work/$1.def"; printf '%s\n' "${@:2}" >> "$work/$1.def"; llvm-dlltool -m arm64 -d "$work/$1.def" -l "$work/$1.lib"; }
library kernel32 CloseHandle CreateThread ExitProcess GetProcessHeap GetStdHandle GlobalAlloc GlobalFree GlobalLock GlobalSize GlobalUnlock HeapAlloc HeapFree \
  OpenProcess QueryFullProcessImageNameW ReadFile WriteFile
library user32 AddClipboardFormatListener AllowSetForegroundWindow CloseClipboard CreateWindowExW DefWindowProcW DispatchMessageW EnumWindows GetClipboardData \
  GetClipboardSequenceNumber GetWindow GetWindowThreadProcessId InternalGetWindowText IsClipboardFormatAvailable MsgWaitForMultipleObjects OpenClipboard PeekMessageW \
  RegisterClassExW RegisterClipboardFormatW RegisterWindowMessageW SendMessageTimeoutW SendNotifyMessageW SetClipboardData SetWinEventHook
library ole32 CoInitializeEx
library windowscodecs WICConvertBitmapSource WICCreateImagingFactory_Proxy
clang --target=aarch64-pc-windows-msvc -std=c11 -fshort-wchar -ffreestanding -fno-stack-protector -fno-builtin -Os -Wall -Wextra -Werror -c "$here/tray.c" -o "$work/tray.obj"
lld-link /nologo /entry:start /subsystem:windows /nodefaultlib /Brepro /out:"$to" "$work/tray.obj" "$work/kernel32.lib" "$work/user32.lib" "$work/ole32.lib" "$work/windowscodecs.lib"
