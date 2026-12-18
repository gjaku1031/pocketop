#!/usr/bin/python3
"""Pocketop: 기본 데스크탑에 넣었는데 지금 없는 앱을 apt 가 다시 깔지 않게 한다 (결정 104).

없는 앱은 둘이다. 사람이 지운 것과, Pocketop 의 우분투에서 돌지 않아 처음부터 넣지 않은 것(LEFT_OUT).
 - 적는 곳: /var/lib/pocketop/removed-apps (이름 한 줄씩). 그 이름을 /etc/apt/preferences.d/pocketop-removed 에 Pin-Priority -1 로 적는다.
   apt 는 갱신으로도, 다른 패키지의 의존성으로도 그것을 깔지 않는다. 깔린 채 파일만 지운 앱(Kate 의 폴더를 지운 것)은 새 판을 받지 않는다.
 - 후보: 팩이 넣은 앱(desktop-apps.list ∩ 푼 팩의 이름)과 LEFT_OUT. 라이브러리는 적지 않는다: 막으면 사람이 나중에 까는 프로그램의 의존성이 깨진다.
 - 사람이 apt install <이름> 으로 깔면 풀린다. Pin -1 은 이름만 준 설치도 막아(판을 적으면 깔린다), apt·apt-get 앞의 껍데기가
   부르는 'apt' 가 apt 가 고르기 전에 그 이름을 목록에서 뺀다. 다른 길로 깔아도 다음 apt 실행 뒤의 sync 가 깔린 것을 목록에서 뺀다.
 - 데스크탑을 다시 깔 때(desktop_pack.py merge) 목록의 패키지는 상태에 더하지 않고, 팩에서 풀린 그 파일을 걷는다 (skipped, drop).

명령 (rootfs 는 기본 /):
  sync [rootfs]     지금 상태를 보고 목록과 apt 규칙을 맞춘다. 데스크탑이 깔려 있지 않으면 아무것도 하지 않는다.
  apt <apt 인자…>    apt·apt-get 껍데기가 부른다. sync 뒤 install·reinstall 로 이름을 준 것을 목록에서 뺀다.
"""
import fnmatch
import os
import sys

KO = next((v for v in map(os.environ.get, ("POCKETOP_LANG", "LC_ALL", "LC_MESSAGES", "LANG")) if v), "").startswith("ko")


def t(ko, en):
    return ko if KO else en


STATE = "var/lib/pocketop/removed-apps"
PIN = "etc/apt/preferences.d/pocketop-removed"
MARK = "var/lib/pocketop/desktop-installed"
APPS = "usr/local/share/pocketop/desktop-apps.list"
PACK_NAMES = "var/lib/pocketop/desktop-pack-names"
PACK_LIST = "usr/local/share/pocketop/desktop-pack.list"
INFO = "var/lib/dpkg/info"
# 이것이 없으면 데스크탑이 뜨지 않는다. 없을 때는 무엇을 지웠는지 가리지 않는다 (데스크탑째 지우다 끊긴 것일 수 있다)
SESSION = ("plasma-workspace", "kwin-wayland")
# 새로 까는 데스크탑에 넣지 않는 것: Pocketop 의 우분투에서 누구에게나 돌지 않는다. 게스트에는 시스템 D-Bus·systemd·root 데몬이 없고
# (데스크탑은 dbus-run-session 의 세션 버스만 쓴다, pocketop-desktop.sh), 장치는 앱의 컴포지터가 주는 것뿐이다.
LEFT_OUT = (
    "plasma-discover", "plasma-discover-common", "plasma-discover-notifier",  # PackageKit 데몬(시스템 버스)으로 깐다
    "plasma-discover-backend-snap", "snapd",                                  # snapd 는 systemd 와 root 로 돈다 (결정 60)
    "plasma-discover-backend-flatpak",                                        # Discover 가 없으면 쓸 데가 없다
    "partitionmanager",                                                       # 디스크는 root 도우미(시스템 버스)와 블록 장치로 다룬다
    "bluedevil",                                                              # bluetoothd(시스템 버스)에 붙는다
    "kde-config-tablet",                                                      # 컴포지터가 KWin 에 태블릿을 넘기지 않는다
    "firefox",                                                                # 공유 메모리 봉인을 끄는 감싸개 없이는 탭이 모두 바로 죽는다 (F-58)
)
INSTALLS = ("install", "reinstall")
# 값을 하나 받는 apt 옵션: 그 값을 패키지 이름으로 읽지 않는다
VALUED = {"-o", "--option", "-c", "--config-file", "-t", "--target-release", "--default-release", "-a", "--host-architecture"}


def path(root, rel):
    return os.path.join(root, rel)


def read_names(file):
    try:
        with open(file, encoding="utf-8", errors="replace") as f:
            return [l.strip() for l in f if l.strip() and not l.startswith("#")]
    except FileNotFoundError:
        return []


def write_atomic(file, text):
    os.makedirs(os.path.dirname(file), exist_ok=True)
    tmp = file + ".pocketop-new"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(text)
    os.replace(tmp, file)


def present(root):
    """깔린(풀렸거나 설정 중인 것 포함) 패키지 이름. 지웠어도 설정 파일이 남은 것은 없는 것이다"""
    out = set()
    try:
        with open(path(root, "var/lib/dpkg/status"), encoding="utf-8", errors="replace") as f:
            blocks = f.read().split("\n\n")
    except FileNotFoundError:
        return out
    for block in blocks:
        name = status = None
        for line in block.split("\n"):
            if line.startswith("Package: "):
                name = line[9:].strip()
            elif line.startswith("Status: "):
                status = line[8:].split()
        if name and status and len(status) == 3 and status[0] in ("install", "hold") and status[2] not in ("not-installed", "config-files"):
            out.add(name)
    return out


def list_file(root, name, info=INFO):
    """dpkg 의 파일 목록 (이름.list 또는 이름:아키텍처.list). 없으면 None"""
    plain = path(root, "%s/%s.list" % (info, name))
    if os.path.exists(plain):
        return plain
    try:
        for f in sorted(os.listdir(path(root, info))):
            if f.startswith(name + ":") and f.endswith(".list"):
                return path(root, "%s/%s" % (info, f))
    except FileNotFoundError:
        pass
    return None


def listed(root, name, info=INFO):
    """패키지의 파일 경로들 (bytes, '/' 로 시작). UTF-8 이 아닌 이름도 그대로 다룬다 (F-30)"""
    f = list_file(root, name, info)
    if not f:
        return []
    with open(f, "rb") as fh:
        return [l for l in fh.read().split(b"\n") if l.startswith(b"/")]


def gone_by_hand(root, name):
    """dpkg 는 깔렸다는데 사람이 파일을 지운 앱: 실행 항목과 /usr/bin 의 것이 모두 없다"""
    paths = listed(root, name)
    entries = [p for p in paths if fnmatch.fnmatch(p.decode("utf-8", "surrogateescape"), "/usr/share/applications/*.desktop")]
    bins = [p for p in paths if p.startswith(b"/usr/bin/")]
    return bool(entries) and not any(os.path.lexists(os.fsencode(root) + p) for p in entries + bins)


def candidates(root):
    """우리가 기본으로 넣은 앱 (+ 넣지 않은 LEFT_OUT). 푼 팩에 든 이름만: 예전 팩에 없던 앱을 지운 것으로 적지 않는다"""
    pack = set(read_names(path(root, PACK_NAMES)) or read_names(path(root, PACK_LIST)))
    return (set(read_names(path(root, APPS))) | set(LEFT_OUT)) & pack


def recorded(root):
    return set(read_names(path(root, STATE)))


def skipped(root):
    """데스크탑을 다시 깔 때 들이지 않을 이름"""
    return recorded(root) | set(LEFT_OUT)


def save(root, names):
    """목록과 apt 규칙을 쓴다 (바뀌었을 때만). 비면 규칙 파일을 지운다"""
    state, pin = path(root, STATE), path(root, PIN)
    if names != recorded(root) or not os.path.exists(state):
        write_atomic(state, "".join(n + "\n" for n in sorted(names)))
    if not names:
        if os.path.exists(pin):
            os.remove(pin)
        return
    text = t("# Pocketop: 기본 데스크탑에 넣었는데 지금 없는 앱 (사람이 지웠거나, Pocketop 의 우분투에서 돌지 않아 넣지 않은 것).\n"
             "# apt 가 갱신이나 의존성으로 다시 깔지 않는다. 'apt install <이름>' 으로 직접 깔면 여기서 빠진다.\n"
             "# /var/lib/pocketop/removed-apps 로 다시 만드는 파일이다. 여기를 고치지 말고 그 파일에서 이름을 지운다.\n",
             "# Pocketop: apps the desktop came with that are gone now (removed by you, or left out because they can't run in Pocketop's Ubuntu).\n"
             "# apt won't bring them back with updates or as dependencies. 'apt install <name>' takes a name off this list.\n"
             "# Made from /var/lib/pocketop/removed-apps: remove a name there, not here.\n")
    text += "Package: %s\nPin: version *\nPin-Priority: -1\n" % " ".join(sorted(names))
    try:
        with open(pin, encoding="utf-8") as f:
            if f.read() == text:
                return
    except FileNotFoundError:
        pass
    write_atomic(pin, text)


def sync(root):
    if not os.path.exists(path(root, MARK)):
        return 0
    have = present(root)
    if not all(s in have for s in SESSION):
        return 0
    before = recorded(root)
    names = set(before)
    for n in candidates(root):
        if n not in have or gone_by_hand(root, n):
            names.add(n)
        else:
            names.discard(n)
    save(root, names)
    new = sorted(names - before - set(LEFT_OUT))
    if new:
        print(t("pocketop: 지운 앱으로 적음 (apt 가 다시 깔지 않음): %s", "pocketop: noted as removed (apt won't bring them back): %s") % " ".join(new))
    return 0


def asked(argv):
    """apt 인자에서 install·reinstall 로 이름을 준 패키지들"""
    words, skip = [], False
    for a in argv:
        if skip:
            skip = False
        elif a in VALUED:
            skip = True
        elif not a.startswith("-"):
            words.append(a)
    if not words or words[0] not in INSTALLS:
        return set()
    out = set()
    for w in words[1:]:
        if (w.endswith("-") and "=" not in w) or w.startswith((".", "/")) or w.endswith(".deb"):
            continue   # 'foo-' 는 지우기, ./x.deb 는 파일
        out.add(w.split("=", 1)[0].split("/", 1)[0].split(":", 1)[0].rstrip("+"))
    return out


def want(root, argv):
    sync(root)
    names = recorded(root)
    back = names & asked(argv)
    if back:
        save(root, names - back)
        print(t("pocketop: 다시 깔 수 있게 풂: %s", "pocketop: allowed again: %s") % " ".join(sorted(back)), file=sys.stderr)
    return 0


def drop(root, names, info, keep_etc=False):
    """팩에서 풀린 패키지의 파일을 걷는다. 무엇이 그 패키지의 것인지는 팩의 파일 목록(info 폴더, rootfs 기준)에서 읽는다.
    깔린 다른 패키지도 가진 경로와 폴더는 남긴다 (빈 폴더만 지운다).
    keep_etc: dpkg 가 아직 아는 패키지(깔린 채 사람이 지운 앱, 지우고 설정만 남은 앱)면 /etc 의 설정은 남긴다"""
    names = set(names)
    if not names:
        return 0
    others = set()
    for n in present(root) - names:
        others.update(listed(root, n))
    gone, dirs = 0, []
    rootb = os.fsencode(root)
    for n in sorted(names):
        for p in listed(root, n, info):
            if p in (b"/.", b"/") or p in others or (keep_etc and p.startswith(b"/etc/")):
                continue
            full = rootb + p
            if os.path.isdir(full) and not os.path.islink(full):
                dirs.append(full)
            elif os.path.lexists(full):
                os.remove(full)
                gone += 1
    for d in sorted(set(dirs), key=len, reverse=True):
        try:
            os.rmdir(d)
        except OSError:
            pass
    return gone


def drop_info(root, names):
    """dpkg 가 모르는 패키지의 관리 파일(이름.list·.md5sums·스크립트…)을 지운다: 팩에서 함께 풀렸다"""
    try:
        files = os.listdir(path(root, INFO))
    except FileNotFoundError:
        return
    def owner(f):
        # '이름.확장자' 나 '이름:아키텍처.확장자'. 확장자와 아키텍처에는 점이 없다 (python3 이 python3.12.list 를 집지 않게)
        base = f.rsplit(".", 1)[0] if "." in f else f
        return base.split(":", 1)[0]

    for f in files:
        if owner(f) in names:
            os.remove(path(root, "%s/%s" % (INFO, f)))


def main(argv):
    cmd = argv[1] if len(argv) > 1 else ""
    if cmd == "sync":
        return sync(argv[2] if len(argv) > 2 else "/")
    if cmd == "apt":
        return want("/", argv[2:])
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv))
