"""~/.ssh/config 의 머신들. 고치는 것은 우리 블록뿐이고 사람이 쓴 줄은 읽기만 한다."""
import os
import re
import tempfile

from paths import HOME, KEY, SSH_CONFIG
from words import t

START, END = "# >>> pocketop:ssh >>>", "# <<< pocketop:ssh <<<"
# 셸에 그대로 쳐도 되는 이름 (lib/go 가 받는 꼴)
NAME = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}")
HOST = re.compile(r"[A-Za-z0-9_:][A-Za-z0-9_.:-]{0,252}")
USER = re.compile(r"[^\s\"'#%\-=][^\s\"'#%=]{0,63}")
# 거쳐 갈 서버 하나: [사용자@]이름이나 주소[:포트]. IPv6 는 대괄호로 감싼다. ssh 가 셸에 넘기는 글이라 셸에 뜻이 있는 글자는 받지 않는다
JUMP = re.compile(r"(?:[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}@)?(\[[0-9A-Fa-f:]{2,45}\]|[A-Za-z0-9_][A-Za-z0-9_.-]{0,252})(?::[0-9]{1,5})?")
# 머신 하나의 꼴이자 명령 add 의 차례
EMPTY = {"name": "", "host": "", "user": "", "port": "", "jump": ""}
WORDS = {"HostName": "host", "User": "user", "Port": "port", "ProxyJump": "jump"}


class Bad(Exception):
    """사람에게 보일 까닭"""


def read():
    try:
        with open(SSH_CONFIG, encoding="utf-8", errors="surrogateescape") as f:
            return f.read()
    except FileNotFoundError:
        return ""


def split(text):
    """(블록 앞, 블록 안의 줄들, 블록 뒤). 블록이 없으면 안은 None. 끝 표시가 없으면 사람의 줄을 우리 것으로 보지 않게 그만둔다"""
    lines = text.splitlines(keepends=True)
    starts = [i for i, l in enumerate(lines) if l.strip() == START]
    if not starts:
        return "", None, text
    for j in range(starts[0] + 1, len(lines)):
        if lines[j].strip() == END:
            return "".join(lines[:starts[0]]), lines[starts[0] + 1:j], "".join(lines[j + 1:])
    raise Bad(t("~/.ssh/config 에 '%s' 줄이 없어요. 그 줄을 되살리거나 '%s' 줄을 지운 뒤 다시 해 주세요",
                "~/.ssh/config is missing the line “%s”. Put it back or delete the line “%s”, then try again") % (END, START))


def hosts(lines):
    """Host 줄들의 이름, 나온 차례대로. 와일드카드와 부정, 셸에 칠 수 없는 이름은 뺀다. Include 한 파일은 읽지 않는다"""
    out = []
    for line in lines:
        m = re.match(r"\s*host(?:\s*=\s*|\s+)(.*)", line.split("#")[0].rstrip(), re.I)
        for name in m.group(1).split() if m else ():
            if NAME.fullmatch(name) and name not in out:
                out.append(name)
    return out


def ours():
    """우리 블록의 머신들, EMPTY 의 꼴로"""
    out = []
    for line in split(read())[1] or ():
        word, _, value = line.strip().partition(" ")
        value = value.strip()
        if word == "Host" and NAME.fullmatch(value):
            out.append(dict(EMPTY, name=value))
        elif out and word in WORDS:
            out[-1][WORDS[word]] = value
    return out


def theirs():
    """사람이 쓴 줄의 머신 이름들"""
    before, _, after = split(read())
    return hosts((before + after).splitlines())


def every():
    """모든 이름: 사람의 것 먼저 (예전부터 쓰던 차례 그대로), 그다음 우리 것"""
    names = theirs()
    return names + [m["name"] for m in ours() if m["name"] not in names]


def check(m):
    if not NAME.fullmatch(m["name"]):
        raise Bad(t("이름에는 영문·숫자와 _ . - 만 쓸 수 있어요", "A name can have letters, digits and _ . - only"))
    if not HOST.fullmatch(m["host"]):
        raise Bad(t("주소는 IP 나 호스트 이름이어야 해요", "The address must be an IP address or a host name"))
    if m["user"] and not USER.fullmatch(m["user"]):
        raise Bad(t("쓸 수 없는 글자가 든 사용자 이름이에요", "The user name has characters that cannot be used"))
    if m["port"] and not (m["port"].isascii() and m["port"].isdigit() and 0 < int(m["port"]) < 65536):
        raise Bad(t("포트는 1부터 65535 까지예요", "The port must be 1 to 65535"))


def jumps(text):
    """거쳐 갈 서버들의 이름이나 주소"""
    return [g.group(1) for g in map(JUMP.fullmatch, text.split(",")) if g]


def check_jump(m, others):
    """거쳐 갈 서버: 꼴이 맞고, 따라가도 제자리로 돌아오지 않는다. ssh 는 돌아오는 길을 끝없이 따라가다 실패한다"""
    if not m["jump"]:
        return
    if not all(JUMP.fullmatch(j) for j in m["jump"].split(",")):
        raise Bad(t("거쳐 갈 서버는 목록의 이름이나 사용자@주소:포트 예요. 여럿이면 쉼표로 나누세요",
                    "A jump server is a name from the list or user@address:port. Separate several with commas"))
    via, seen, todo = {o["name"]: o["jump"] for o in others}, set(), jumps(m["jump"])
    while todo:
        name = todo.pop()
        if name == m["name"]:
            raise Bad(t("거쳐 가는 길이 %s (으)로 되돌아와요", "The jump servers lead back to %s") % name)
        if name not in seen:
            seen.add(name)
            todo += jumps(via.get(name, ""))


def render(machines):
    """블록의 글. 맨 끝의 Host * 는 블록 뒤에 오는 사람의 줄이 우리 마지막 머신의 것이 되지 않게 한다"""
    if not machines:
        return ""
    # 키를 적으면 ssh 가 기본 키를 보지 않는다: 이미 있는 기본 키도 함께 적는다
    keys = [KEY] + [os.path.join(HOME, ".ssh", k) for k in ("id_ed25519", "id_ecdsa", "id_rsa")]
    keys = ["~" + k[len(HOME):] for k in keys if os.path.exists(k)] if os.path.exists(KEY) else []
    out = [START, t("# Pocketop 의 서버 연결 확장이 쓰는 줄이에요. 폰의 '서버' 에서 고치세요", "# Written by Pocketop’s Server connections extension. Edit these in Servers on the phone")]
    for m in machines:
        out.append("Host " + m["name"])
        for word, key in WORDS.items():
            if m[key]:
                out.append("  %s %s" % (word, m[key]))
        out += ["  IdentityFile " + k for k in keys]
    return "\n".join(out + ["Host *", END]) + "\n"


def write(machines):
    """블록을 바꾼다. 블록은 맨 앞이다: ssh 는 먼저 나온 값을 쓰므로 사람의 Host * 뒤에 있으면 User 같은 것이 밀린다"""
    before, _, after = split(read())
    replace(render(machines) + before + after)


def restore(saved):
    """지우며 남긴 블록(파일 saved)을 다시 넣는다 (install.sh). 블록이 맨 앞이라 이기므로, 그 사이에 사람이 직접 쓴 이름은 뺀다"""
    text = read()
    if any(l.strip() == START for l in text.splitlines()):
        return
    with open(saved, encoding="utf-8", errors="surrogateescape") as f:
        lines = f.read().splitlines(keepends=True)
    taken, out, keep = theirs(), [], True
    for line in lines:
        names = hosts([line])
        if names or line.lower().split()[:1] == ["host"] or line.strip() == END:
            keep = not any(n in taken for n in names)
        if keep:
            out.append(line)
    if hosts(out):
        replace("".join(out) + text)


def replace(text, path=SSH_CONFIG):
    """파일을 이 글로: 옆에 쓰고 바꾼다"""
    path = os.path.realpath(path)   # 링크로 관리하는 설정이면 그 끝을 고친다
    os.makedirs(os.path.dirname(path), mode=0o700, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=os.path.dirname(path), prefix=".config.")   # 0600 으로 생긴다
    try:
        with os.fdopen(fd, "w", encoding="utf-8", errors="surrogateescape") as f:
            f.write(text)
        if os.path.exists(path):
            os.chmod(tmp, os.stat(path).st_mode & 0o7777)
        os.replace(tmp, path)
    except BaseException:
        os.unlink(tmp)
        raise


def put(m, old=None):
    """더하거나(old 없이) 고친다"""
    check(m)
    now = ours()
    check_jump(m, [o for o in now if o["name"] != old])
    if m["name"] in theirs() or any(o["name"] == m["name"] and m["name"] != old for o in now):
        raise Bad(t("%s 은(는) 이미 있는 이름이에요", "%s already exists") % m["name"])
    if old and old != m["name"]:   # 이것을 거쳐 가던 머신들도 새 이름으로
        for o in now:
            o["jump"] = ",".join(j[:g.start(1)] + m["name"] + j[g.end(1):] if g and g.group(1) == old else j
                                 for j in o["jump"].split(",") for g in [JUMP.fullmatch(j)])
    write([m if o["name"] == old else o for o in now] + ([] if old else [m]))


def drop(name):
    now = ours()
    if not any(o["name"] == name for o in now):
        raise Bad(t("%s 은(는) 여기서 더한 서버가 아니에요. ~/.ssh/config 에서 직접 고치세요", "%s was not added here. Edit ~/.ssh/config yourself") % name
                  if name in theirs() else t("%s 이(가) 없어요", "There is no %s") % name)
    through = [o["name"] for o in now if name in jumps(o["jump"])]
    if through:
        raise Bad(t("%s 을(를) 거쳐 가는 서버가 있어요: %s. 그 서버부터 고치세요", "Servers connect through %s: %s. Edit those first") % (name, ", ".join(through)))
    write([o for o in now if o["name"] != name])
