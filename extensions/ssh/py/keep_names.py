"""셸에 이름만 쳐서 붙던 홈에서 그 이름들을 사람의 alias 로 한 번 남긴다 (install.sh). 1.1 이 남긴 것은 없어진 goto 를 부르므로 글이 그대로인 줄만 한 번 바꾼다.

저절로 만들던 것은 둘이다: 이 확장의 1.0.2 까지(~/.bashrc 의 pocketop:ssh 블록)와 앱(Deck 블록, 이 설치가 끝나면 앱이 거둔다).
새로 깐 홈에는 아무것도 쓰지 않는다. ~/.bashrc 를 선언하지 않았으므로 옮긴 사람의 결과 화면에는 바꾼 파일로 보인다: 남은 줄을 알려 주는 것이라 맞다.
1.0.2 와 앱의 것을 쓰는 홈이 없어지면 (guest/assets/linux 의 deck-herdr 를 거둘 때) 이 파일도 지운다."""
import os
import re
import subprocess

import machines
from paths import GOTO_LEFT, HOME, LIB
from words import t

RC = os.path.join(HOME, ".bashrc")
# 첫 줄의 끝. 이것이 있으면 이미 남긴 것이다: 설치가 끊겨 다시 돌아도 두 번 쓰지 않는다
MARK = "[pocketop-ssh]"
# alias 가 부르는 것. 사람의 셸의 PATH 에는 /opt/pocketop/bin 이 없다
APP_SSH = "/opt/pocketop/bin/pocketop-ssh"
IF = "if [ -x %s ]; then" % APP_SSH
# 1.1 이 적은 그대로의 줄
OLD_IF, OLD_ALIAS = "if command -v goto >/dev/null; then", re.compile(r"  alias ([A-Za-z0-9_.-]+)='goto \1'")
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


def alias(name):
    return "  alias %s='%s connect %s'" % (name, APP_SSH, name)


def renew(text):
    """1.1 이 남긴 자리(첫 줄부터 fi 까지)에서 그때의 글 그대로인 줄만 새 명령으로"""
    out, inside = [], False
    for line in text.split("\n"):
        if line.startswith("#") and line.endswith(MARK):
            inside = True
        elif line == "fi":
            inside = False
        elif inside and line == OLD_IF:
            line = IF
        elif inside and (m := OLD_ALIAS.fullmatch(line)):
            line = alias(m[1])
        out.append(line)
    return "\n".join(out)


def goto_left(text):
    """없어진 goto 로 아는 서버에 붙는 줄의 서버들. 사람이 goto 라는 이름을 따로 만들어 쓰면 그것은 우리 것이 아니다"""
    body = re.sub(r"(?m)^\s*#.*", "", text)
    if re.search(r"(?m)^\s*(function\s+goto\b|goto\s*\(|alias\s+goto=)", body):
        return []
    known = set(machines.every())
    return sorted({n for n in re.findall(r"""\bgoto\s+["']?([A-Za-z0-9_.-]+)""", body) if n in known})


def lines(text, updating):
    """남길 줄들. 남길 것이 없으면 빈 글"""
    rest = OURS.sub("", APP.sub("", text))
    body = [alias(n) for n in free(machines.every(), rest + "\n" + read(os.path.join(HOME, ".bash_aliases")))]
    # ~/.local/bin 을 PATH 앞에 두는 홈: 1.0.2 의 블록은 그보다 앞에 확장의 herdr 를 두었다. 그것이 없으면 채비 없는 실행 파일이 바로 뜬다
    if updating and ".local/bin" in rest and os.path.exists(HOME + "/.local/bin/herdr"):
        body.append("  PATH=%s/bin:$PATH   # herdr" % LIB)
    if not body:
        return ""
    return "\n".join([t("# 서버 이름만 쳐서 붙는 alias. 저절로 되던 것을 서버 연결 확장이 한 번 적어 두었어요. 이제 직접 고치거나 지우세요 ",
                        "# Aliases that connect to a server by its name. The Server connections extension wrote these once; they are yours to edit or delete ") + MARK,
                      IF] + body + ["fi"]) + "\n"


def settled(text):
    """이 판에 맞는 ~/.bashrc"""
    text = renew(text)
    ours = OURS.search(text)
    if not ours and not APP.search(text):
        return text
    kept = "" if MARK in text else lines(text, bool(ours))
    if not ours:
        return text + ("\n" if kept and not text.endswith("\n") else "") + kept
    if not kept and os.environ.get("POCKETOP_ACTION") == "update":
        return text   # 남길 것이 없으면 옛 판이 선언했던 그 블록은 엔진이 걷는다: 결과 화면에 바꾼 파일로 보일 까닭이 없다
    return OURS.sub(lambda m: kept, text, count=1)


def main():
    text = read(RC)
    new = settled(text)
    if new != text:
        machines.replace(new, RC)
    left = goto_left(new + "\n" + read(os.path.join(HOME, ".bash_aliases")))
    if left:
        with open(GOTO_LEFT, "w", encoding="utf-8") as f:
            f.write("\n".join(left) + "\n")
