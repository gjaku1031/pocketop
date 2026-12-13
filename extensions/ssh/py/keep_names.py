"""셸에 이름만 쳐서 붙던 홈에서 그 이름들을 사람의 alias 로 한 번 남긴다 (install.sh). 그 뒤로 확장은 ~/.bashrc 를 다시 보지 않는다.

저절로 만들던 것은 둘이다: 이 확장의 1.0.2 까지(~/.bashrc 의 pocketop:ssh 블록)와 앱(Deck 블록, 이 설치가 끝나면 앱이 거둔다).
새로 깐 홈에는 아무것도 쓰지 않는다. ~/.bashrc 를 선언하지 않았으므로 옮긴 사람의 결과 화면에는 바꾼 파일로 보인다: 남은 줄을 알려 주는 것이라 맞다.
1.0.2 와 앱의 것을 쓰는 홈이 없어지면 (guest/assets/linux 의 deck-herdr 를 거둘 때) 이 파일도 지운다."""
import os
import re
import subprocess

import machines
from paths import HOME, LIB
from words import t

RC = os.path.join(HOME, ".bashrc")
# 첫 줄의 끝. 이것이 있으면 이미 남긴 것이다: 설치가 끊겨 다시 돌아도 두 번 쓰지 않는다
MARK = "[pocketop-ssh]"
APP = re.compile(r"(?ms)^# >>> Deck: herdr .*?^# <<< Deck: herdr [^\n]*(\n|\Z)")
OURS = re.compile(r"(?ms)^%s\n.*?^%s(\n|\Z)" % (re.escape(machines.START), re.escape(machines.END)))


def read(path):
    try:
        with open(path, encoding="utf-8", errors="surrogateescape") as f:
            return f.read()
    except OSError:
        return ""


def free(names, text):
    """셸에서 비어 있는 이름만: 명령, 셸의 낱말, 사람이 만든 alias 와 함수는 그대로 둔다 (저절로 만들던 때와 같은 규칙)"""
    path = HOME + "/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    out = subprocess.run(["bash", "--norc", "-c", 'for n; do type -t -- "$n" >/dev/null || echo "$n"; done', "_", *names],
                         env={"PATH": path}, stdout=subprocess.PIPE, text=True, check=True).stdout.split()
    return [n for n in out if not re.search(r"(?m)^[^#\n]*\balias\s+([^#\n]*\s)?%s=|^\s*(function\s+)?%s\s*\(\s*\)" % ((re.escape(n),) * 2), text)]


def lines(text, updating):
    """남길 줄들. 남길 것이 없으면 빈 글"""
    rest = OURS.sub("", APP.sub("", text))
    body = ["  alias %s='goto %s'" % (n, n) for n in free(machines.every(), rest + "\n" + read(os.path.join(HOME, ".bash_aliases")))]
    # ~/.local/bin 을 PATH 앞에 두는 홈: 1.0.2 의 블록은 그보다 앞에 확장의 herdr 를 두었다. 그것이 없으면 채비 없는 실행 파일이 바로 뜬다
    if updating and ".local/bin" in rest and os.path.exists(HOME + "/.local/bin/herdr"):
        body.append("  PATH=%s/bin:$PATH   # herdr" % LIB)
    if not body:
        return ""
    return "\n".join([t("# 서버 이름만 쳐서 붙는 alias. 저절로 되던 것을 서버 연결 확장이 한 번 적어 두었어요. 이제 직접 고치거나 지우세요 ",
                        "# Aliases that connect to a server by its name. The Server connections extension wrote these once; they are yours to edit or delete ") + MARK,
                      "if command -v goto >/dev/null; then"] + body + ["fi"]) + "\n"


def main():
    text = read(RC)
    ours = OURS.search(text)
    if not ours and not APP.search(text):
        return
    kept = "" if MARK in text else lines(text, bool(ours))
    if ours:
        if not kept and os.environ.get("POCKETOP_ACTION") == "update":
            return   # 남길 것이 없으면 옛 판이 선언했던 그 블록은 엔진이 걷는다: 결과 화면에 바꾼 파일로 보일 까닭이 없다
        new = OURS.sub(lambda m: kept, text, count=1)
    else:
        new = text + ("\n" if kept and not text.endswith("\n") else "") + kept
    if new != text:
        machines.replace(new, RC)
