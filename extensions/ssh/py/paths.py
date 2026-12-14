"""이 확장이 쓰는 자리. 환경이 아니라 규격 4.1 의 약속으로 짓는다: 사람의 셸이 바로 부른 프로그램(lib/go)도 같은 자리를 본다"""
import json
import os

HOME = os.path.expanduser("~")
STATE = os.path.join(HOME, ".local/state/pocketop/ext/ssh")
SETTINGS = os.path.join(HOME, ".config/pocketop/ext/ssh/settings.json")
LIB = os.environ.get("POCKETOP_SSH_LIB", "/usr/local/lib/pocketop-ssh")
SSH_CONFIG = os.path.join(HOME, ".ssh/config")
KEY = os.path.join(HOME, ".ssh/pocketop_ed25519")
# 붙은 셸마다 파일 하나: 이름이 그 셸의 pid, 내용이 "<머신> <터미널>" (lib/go 가 쓰고 지운다)
ATTACHED = os.path.join(STATE, "attached")
# 앱이 준비해 주던 우분투에서 옮겨 왔다 (install.sh 가 남긴다)
MOVED = os.path.join(STATE, "moved")

# ~/.bashrc 에 남은, 없어진 goto 를 부르는 줄의 서버 이름들 (keep_names 가 적고 watch 가 한 번 알린다)
GOTO_LEFT = os.path.join(STATE, "goto-left")


def setting(name, default):
    try:
        with open(SETTINGS, encoding="utf-8") as f:
            return json.load(f).get(name, default)
    except (OSError, ValueError, AttributeError):
        return default


def attached():
    """지금 붙은 것 가운데 마지막으로 붙은 머신 (우분투 안의 herdr 면 "@local", 없으면 None). 셸이 죽어 남은 표시는 지운다"""
    found = []
    try:
        names = os.listdir(ATTACHED)
    except OSError:
        return None
    for pid in names:
        path = os.path.join(ATTACHED, pid)
        try:
            if not pid.isdigit() or not os.path.isdir("/proc/" + pid):
                os.unlink(path)
                continue
            with open(path, encoding="utf-8") as f:
                machine = f.read().split(" ")[0].strip()
            if machine:
                found.append((os.stat(path).st_mtime_ns, machine))
        except (OSError, ValueError):
            pass
    return max(found)[1] if found else None
