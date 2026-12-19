"""윈도우 폴더(WINEPREFIX) 하나에서 도는 것을 /proc 에서 찾는다. tray.py 와 opening.py 가 쓴다.

Wine 의 프로세스는 명령줄 첫 칸이 윈도우의 경로(C:\\windows\\system32\\services.exe)이고, 환경에 그 폴더의 WINEPREFIX 가 있다:
감싸개(wine)가 늘 넣고, Wine 이 띄우는 자식은 그것을 물려받는다. 그래서 프로그램 이름을 모른 채로 "사람이 띄운 프로그램이 남았나" 를 안다.
Wine 자신이 띄우는 것(아래 WINE_OWN)은 세지 않는다.
"""
import os

PROC = os.environ.get("POCKETOP_WINE_PROC", "/proc")   # 시험은 흉내를 준다

# Wine 이 폴더마다 띄우는 제 프로그램과 우리 도우미. 사람이 띄운 프로그램이 아니다
WINE_OWN = frozenset(("services.exe", "winedevice.exe", "plugplay.exe", "svchost.exe", "explorer.exe", "rpcss.exe", "conhost.exe",
                      "start.exe", "wineboot.exe", "winemenubuilder.exe", "tray.exe"))


def _read(path):
    try:
        with open(path, "rb") as f:
            return f.read()
    except OSError:
        return b""


def _in(pid, prefix):
    want = b"WINEPREFIX=" + os.fsencode(prefix)
    return want in _read("%s/%s/environ" % (PROC, pid)).split(b"\0")


def processes(prefix):
    """그 폴더의 Wine 프로세스마다 (번호, 실행 파일 이름 소문자). wineserver 와 아직 윈도우 프로그램이 되지 않은 것은 뺀다"""
    out = []
    for pid in os.listdir(PROC):
        if not pid.isdigit():
            continue
        first = _read("%s/%s/cmdline" % (PROC, pid)).split(b"\0")[0].decode("utf-8", "replace")
        name = first.replace("\\", "/").rsplit("/", 1)[-1].lower()
        if name.endswith(".exe") and _in(pid, prefix):
            out.append((int(pid), name))
    return out


def programs(prefix):
    """사람이 띄운 프로그램만 (Wine 의 제 프로그램을 뺀 것)"""
    return [(pid, name) for pid, name in processes(prefix) if name not in WINE_OWN]


def server(prefix):
    """그 폴더의 wineserver 가 돌고 있나"""
    for pid in os.listdir(PROC):
        if pid.isdigit() and _read("%s/%s/comm" % (PROC, pid)).strip() == b"wineserver" and _in(pid, prefix):
            return True
    return False
