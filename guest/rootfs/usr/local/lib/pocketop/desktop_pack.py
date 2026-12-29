#!/usr/bin/python3
"""Pocketop: 데스크탑 팩의 상태 파일을 지금 rootfs 것에 합친다 (#230, ADR-0024). pocketop-desktop-install 이 부른다.

팩은 DroidDeck 런타임 위에서 만든 것이고 Pocketop 의 rootfs 는 공식 Ubuntu base 에서 만든다. 앱은 팩을 풀 때 이미 있는 파일을
덮지 않고, 아래 상태 파일은 /var/lib/pocketop/pack/ 으로 따로 꺼내 둔다 (앱의 guest/DesktopPack.java). 이 스크립트가 합친다.

  status         팩이 새로 넣은 패키지만 더한다 (런타임 상태는 orig-status, 없으면 rootfs 의 originals/). 지금 있는 패키지는 지금 것이 이긴다 (파일도 덮지 않았다).
                 런타임에 원래 있던 패키지(팩 안에 파일이 없다)는 더하지 않는다 → 필요한 것은 뒤의 apt-get -f install 이 깐다.
                 droiddeck-* 패키지는 더하지 않는다 (런타임 패키지에 기대는 묶음 패키지. 그 파일들은 주인 없는 파일로 남는다).
  diversions     더한 패키지와 droiddeck-desktop 이 돌려 둔 것만 더한다 (돌려진 파일이 팩에 그 모양으로 들어 있다).
  triggers-File  (경로, 패키지 이름)이 없는 줄만 더한다 (더한 패키지의 파일 트리거가 살아 있게. 아키텍처 표기만 다른 줄은 같은 것).
  passwd, group  없는 이름만 더한다 (패키지가 만든 시스템 계정). 번호가 겹치면 더하는 쪽이 빈 번호를 받는다.

합치는 동안 dpkg 의 잠금 둘을 쥔다: 도는 apt·dpkg 는 제가 읽어 둔 장부로 덮어써 방금 더한 것이 사라진다. 다른 것이 쥐고 있으면 아무것도 바꾸지 않고
실패한다 (기다리는 것은 부르는 쪽의 wait_apt).

  lists          팩의 dpkg 파일 목록. 이미 있는 것은 두고 옮긴다 (앱이 다른 파일을 풀 때와 같다).

들이지 않는 것 (결정 104, /usr/local/lib/pocketop/removed_apps.py): Pocketop 의 우분투에서 돌지 않아 기본에서 뺀 것(LEFT_OUT)과
사람이 지운 앱. 상태에 더하지 않고, 앱이 팩에서 푼 그 파일을 팩의 파일 목록대로 걷는다. dpkg 가 아직 아는 것(깔린 채 파일을 지운 앱,
설정만 남은 앱)은 상태를 두고 /etc 밖의 다시 풀린 것만 걷는다.

팩이 들여온 패키지의 이름은 /var/lib/pocketop/desktop-packages 에 적는다: pocketop-desktop-remove 가 이것을 보고 지운다 (#17).
팩에 든 이름 전부는 /var/lib/pocketop/desktop-pack-names 에 적는다: 지운 앱 걷기(removed_apps.py)가 먼저 있던 데스크탑의 것을 알아본다 (#167).

사용법: desktop_pack.py merge [rootfs 폴더, 기본 /]
        desktop_pack.py take <폴더> <파일 이름>...   표준 입력의 런타임 묶음(tar)에서 var/lib/droiddeck/apt/ 의 그 deb 들을 폴더에 꺼낸다.
                                                     다 꺼내면 거기서 끝내고, 묶음이 도중에 잘려 있어도 된다 (앞부분만 받은 것, GuestManifest.DEBS)
"""
import errno
import fcntl
import importlib.util
import os
import shutil
import sys
import tarfile


# 글의 언어 (기획서 결정 128): 앱이 돌리면 앱이 넘기는 POCKETOP_LANG (출력이 폰 화면의 설치 로그 칸에 보인다), 터미널에서 돌리면 영어
KO = os.environ.get("POCKETOP_LANG", "").startswith("ko")


def t(ko, en, args=()):
    """앱이 한국어로 돌리면 한 줄에 두 언어 (한국어 U+001F 영어): 앱이 화면에는 한국어, 터미널에는 영어를 고른다 (GuestInstall.SEP).
    끼울 값(args)은 두 쪽에 따로 끼운다"""
    if args != ():
        ko, en = ko % args, en % args
    return ko + "\x1f" + en if KO else en


# 앱이 팩의 dpkg 파일 목록(var/lib/dpkg/info/*.list)을 따로 꺼내 두는 곳 (DesktopPack.LISTS)
LISTS = "var/lib/pocketop/pack/lists"


def put_lists(root, skip):
    """꺼내 둔 팩의 파일 목록을 dpkg 자리로 옮긴다. 이미 있는 것은 두고(앱이 다른 파일을 풀 때와 같다), 들이지 않는 패키지(skip)의 것은 옮기지 않는다"""
    src = os.path.join(root, LISTS)
    if not os.path.isdir(src):
        return
    info = os.path.join(root, "var/lib/dpkg/info")
    for f in sorted(os.listdir(src)):
        if f.rsplit(".", 1)[0].split(":", 1)[0] in skip or os.path.lexists(os.path.join(info, f)):
            continue
        os.replace(os.path.join(src, f), os.path.join(info, f))


def load_removed_apps():
    """사람이 지운 앱을 다루는 모듈 (같은 rootfs 의 /usr/local/lib/pocketop/). 게스트에 __pycache__ 를 남기지 않는다"""
    sys.dont_write_bytecode = True
    here = os.path.dirname(os.path.abspath(__file__))
    spec = importlib.util.spec_from_file_location("removed_apps", os.path.join(here, "../pocketop/removed_apps.py"))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


DROP_PREFIX = "droiddeck-"
KEEP_DIVERSIONS_OF = {"droiddeck-desktop"}


def parse_status(path):
    """{(이름, 아키텍처): (버전, 문단)} — 문단은 원문 그대로"""
    out = {}
    with open(path, encoding="utf-8", errors="replace") as f:
        text = f.read()
    for block in text.split("\n\n"):
        block = block.strip("\n")
        if not block:
            continue
        name = arch = ver = None
        for line in block.split("\n"):
            if line.startswith("Package: "):
                name = line[9:]
            elif line.startswith("Architecture: "):
                arch = line[14:]
            elif line.startswith("Version: "):
                ver = line[9:]
        if name:
            out[(name, arch)] = (ver, block)
    return out


def merge_status(cur, pack, orig, skip=()):
    """(합친 것, 더한 패키지 이름들, 더하지 않은 런타임 패키지 이름들, 들이지 않은 이름들). skip 은 지금 없으면 들이지 않을 이름"""
    merged = dict(cur)
    added, runtime, left = [], [], []
    for key, (ver, block) in pack.items():
        name = key[0]
        if name.startswith(DROP_PREFIX) or key in cur:
            continue
        if name in skip:
            left.append(name)
            continue
        if key in orig and orig[key][0] == ver:
            runtime.append(name)
            continue
        merged[key] = (ver, block)
        added.append(name)
    return merged, added, runtime, left


def desktop_names(pack, orig, before):
    """팩이 이 rootfs 에 들여온 패키지 이름. 이미 합친 게스트에 다시 깔 때도 같은 답이 나오게, 지금 상태가 아니라
    데스크탑을 처음 깔기 전의 상태(before)와 견준다"""
    had = {name for name, _ in before}
    return sorted({key[0] for key, (ver, _) in pack.items()
                   if not key[0].startswith(DROP_PREFIX) and key[0] not in had and not (key in orig and orig[key][0] == ver)})


def write_pack_names(root, pack):
    """팩에 든 이름을 모두 적는다 (먼저 있던 것과 런타임의 것도). 앞서 푼 다른 판의 이름도 남긴다: 있던 파일은 덮지 않아 그때의 것이 섞여 있다.
    이것을 적지 않던 앱이 이미 합친 게스트면 적지 않는다: 그때의 팩에 무엇이 있었는지 여기서는 모른다"""
    path = os.path.join(root, "var/lib/pocketop/desktop-pack-names")
    if os.path.exists(path) or not os.path.exists(os.path.join(root, "var/lib/pocketop/desktop-packages")):
        names = {name for name, _ in pack if not name.startswith(DROP_PREFIX)} | set(read_lines(path))
        write_atomic(path, "".join(n + "\n" for n in sorted(names)))


def parse_diversions(text):
    """[(원래 경로, 돌린 경로, 패키지)] — 파일은 세 줄씩"""
    lines = [l for l in text.split("\n") if l != ""]
    return [tuple(lines[i:i + 3]) for i in range(0, len(lines) - len(lines) % 3, 3)]


def merge_diversions(cur, pack, added):
    have = {d[0] for d in cur}
    owners = set(added) | KEEP_DIVERSIONS_OF
    extra = [d for d in pack if d[0] not in have and d[2] in owners]
    return cur + extra, extra


def trigger_key(line):
    """triggers/File 한 줄 '<경로> <패키지>[:아키텍처][/noawait]' 의 (경로, 패키지 이름).
    dpkg 는 한 아키텍처뿐이면 ':arm64' 없이 다시 쓰고 팩은 붙여 적는다: 같은 관심이 두 줄이면 dpkg 가 멈춘다"""
    path, _, who = line.partition(" ")
    return path, who.split("/", 1)[0].split(":", 1)[0]


def merge_triggers(cur, pack, left=()):
    """앞선 합치기가 이미 겹쳐 넣은 줄(예전 합치기는 줄 글자로만 비교했다)도 하나만 남긴다. 들이지 않은 패키지(left)의 줄은 더하지 않는다"""
    have, out, extra = set(), [], []
    for i, l in enumerate(cur + pack):
        if trigger_key(l) in have or (i >= len(cur) and trigger_key(l)[1] in left):
            continue
        have.add(trigger_key(l))
        out.append(l)
        if i >= len(cur):
            extra.append(l)
    return out, extra


def merge_accounts(passwd, group, pack_passwd, pack_group):
    """(passwd 에 더할 줄, group 에 더할 줄). 이름(첫 칸)이 없는 줄만 더하고, 있던 줄은 그대로 둔다.
    팩의 번호를 여기서 이미 쓰면 빈 번호로 바꾼다 (#167): 데스크탑보다 먼저 깐 패키지의 계정이 팩의 것과 같은 번호를 받았을 수 있다.
    앱이 푼 파일은 모두 앱의 것이라 번호가 바뀌어도 고칠 파일이 없다"""
    def cells(lines):
        return [c for c in (l.split(":") for l in lines) if len(c) > 2]

    used = {c[2] for c in cells(passwd) + cells(group)}
    free = (str(n) for n in range(999, 99, -1) if str(n) not in used | {c[2] for c in cells(pack_passwd) + cells(pack_group)})

    def added(cur, pack):
        names, taken = {c[0] for c in cells(cur)}, {c[2] for c in cells(cur)}
        new = [c for c in cells(pack) if c[0] not in names]
        for c in new:
            if c[2] in taken and c[2] != "0":
                c[2] = moved.setdefault(c[2], next(free, c[2]))   # 사용자와 그의 그룹이 같은 번호였으면 그대로 짝이 맞는다
        return new

    moved = {}
    groups = added(group, pack_group)
    old_gid = {c[2]: c[0] for c in cells(pack_group)}
    gid = {c[0]: c[2] for c in cells(group) + groups}
    users = added(passwd, pack_passwd)
    for c in users:
        if len(c) > 3:
            c[3] = gid.get(old_gid.get(c[3]), c[3])   # 주 그룹은 이름으로 잇는다
    return [":".join(c) for c in users], [":".join(c) for c in groups]


def read_lines(path):
    if not os.path.exists(path):
        return []
    with open(path, encoding="utf-8", errors="replace") as f:
        return [l for l in f.read().split("\n") if l != ""]


def write_atomic(path, text):
    tmp = path + ".pocketop-new"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(text)
        f.flush()
        os.fsync(f.fileno())   # 이름부터 바뀌고 전원이 나가면 dpkg 의 장부가 빈다
    os.replace(tmp, path)


# dpkg 의 잠금 (apt·dpkg 가 쥐는 차례대로)
LOCKS = ("var/lib/dpkg/lock-frontend", "var/lib/dpkg/lock")


def lock_dpkg(root):
    """dpkg 와 같은 fcntl 잠금을 쥐고 그 파일 번호들을 준다. 다른 것이 쥐고 있으면 기다리지 않고 None.
    이 잠금은 이 프로세스가 그 파일을 하나라도 닫으면 풀린다: 쥔 동안 다시 열지 않는다"""
    held = []
    for rel in LOCKS:
        fd = os.open(os.path.join(root, rel), os.O_RDWR | os.O_CREAT | os.O_CLOEXEC, 0o640)
        held.append(fd)
        try:
            fcntl.lockf(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as e:
            unlock(held)
            if e.errno in (errno.EAGAIN, errno.EACCES):
                return None
            raise
    return held


def unlock(held):
    for fd in held:
        os.close(fd)


def merge(root):
    aside = os.path.join(root, "var/lib/pocketop/pack")
    dpkg = os.path.join(root, "var/lib/dpkg")
    # 팩을 만든 런타임의 상태: 앱이 이번 팩에서 꺼내 둔 것(orig-status)을 쓴다. 예전 앱은 rootfs 의 originals/ 에 풀었는데,
    # 다른 판의 팩을 다시 풀 때 옛 판 것이 남아 새 런타임 패키지를 팩이 더한 것으로 잘못 봤다 (#17, rc5 → rc7)
    orig_status = os.path.join(aside, "orig-status")
    if not os.path.isfile(orig_status):
        orig_status = os.path.join(root, "usr/share/droiddeck/desktop/originals/var/lib/dpkg/status")
    for need in (os.path.join(aside, "status"), orig_status):
        if not os.path.isfile(need):
            print(t("desktop_pack: 없음: %s (팩을 먼저 풀어야 해요)", "desktop_pack: missing: %s (unpack the pack first)", need), file=sys.stderr)
            return 1
    held = lock_dpkg(root)
    if held is None:
        print(t("desktop_pack: 다른 apt나 dpkg가 실행 중. 끝난 뒤 다시 설치 필요",
                "desktop_pack: another apt or dpkg is running; install again after it finishes"), file=sys.stderr)
        return 1
    try:
        return merge_locked(root, aside, dpkg, orig_status)
    finally:
        unlock(held)


def merge_locked(root, aside, dpkg, orig_status):
    ra = load_removed_apps()
    cur = parse_status(os.path.join(dpkg, "status"))
    pack, orig = parse_status(os.path.join(aside, "status")), parse_status(orig_status)
    merged, added, runtime, left = merge_status(cur, pack, orig, ra.skipped(root))
    backup = os.path.join(root, "var/lib/pocketop/status.before-desktop")
    if not os.path.exists(backup):
        with open(os.path.join(dpkg, "status"), encoding="utf-8", errors="replace") as f:
            write_atomic(backup, f.read())
    write_pack_names(root, pack)   # desktop-packages 보다 먼저: 여기서 끊기고 다시 돌아도 처음 합치는 것임을 안다
    write_atomic(os.path.join(root, "var/lib/pocketop/desktop-packages"),
                 "".join(n + "\n" for n in desktop_names(pack, orig, parse_status(backup))))

    div_path = os.path.join(dpkg, "diversions")
    with open(div_path, encoding="utf-8", errors="replace") as f:
        cur_div = parse_diversions(f.read())
    pack_div = []
    if os.path.exists(os.path.join(aside, "diversions")):
        with open(os.path.join(aside, "diversions"), encoding="utf-8", errors="replace") as f:
            pack_div = parse_diversions(f.read())
    all_div, extra = merge_diversions(cur_div, pack_div, added)
    if extra:
        write_atomic(div_path, "".join("%s\n%s\n%s\n" % d for d in all_div))
    print(t("   diversion %d개 더함", "   %d diversions added", len(extra)))

    triggers, passwd, group = os.path.join(dpkg, "triggers/File"), os.path.join(root, "etc/passwd"), os.path.join(root, "etc/group")
    users, groups = merge_accounts(read_lines(passwd), read_lines(group), read_lines(os.path.join(aside, "passwd")), read_lines(os.path.join(aside, "group")))
    for name, target, cur_lines, (lines, extra) in (
            ("triggers-File", triggers, read_lines(triggers), merge_triggers(read_lines(triggers), read_lines(os.path.join(aside, "triggers-File")), set(left))),
            ("passwd", passwd, read_lines(passwd), (read_lines(passwd) + users, users)),
            ("group", group, read_lines(group), (read_lines(group) + groups, groups))):
        if lines != cur_lines:
            write_atomic(target, "".join(l + "\n" for l in lines))
        print(t("   %s %d줄 더함", "   %s: %d lines added", (name, len(extra))))

    # 상태는 장부 가운데 맨 나중에: 이것이 적히면 다시 돌 때 더할 패키지가 없어, 그 전에 끊긴 diversion 이 영영 빠진다
    write_atomic(os.path.join(dpkg, "status"), "".join(block + "\n\n" for _, block in merged.values()))
    print(t("   패키지 %d개 더함 (전체 %d), 런타임 패키지 %d개는 apt 가 필요한 것만 깜",
            "   %d packages added (%d in all); of %d runtime packages, apt installs only what is needed", (len(added), len(merged), len(runtime))))
    # 들이지 않은 것의 파일은 앱이 이미 풀었다: 걷는다. dpkg 가 아직 아는 것(깔린 채 파일을 지운 앱, 설정만 남은 앱)은 비었던 자리에 다시 풀린 것을 걷는다
    left = sorted(set(left))
    hand = sorted(ra.recorded(root) & {k[0] for k in cur} & {k[0] for k in pack})
    lists = LISTS if os.path.isdir(os.path.join(root, LISTS)) else ra.INFO   # 팩의 파일 목록을 따로 꺼내지 않던 앱이 푼 것이면 rootfs 의 것
    put_lists(root, set(left) | set(hand))
    gone = ra.drop(root, left, lists) + ra.drop(root, hand, lists, keep_etc=True)
    ra.drop_info(root, set(left))
    if left or hand:
        print(t("   들이지 않음: %s (파일 %d개 걷음)", "   Left out: %s (%d files taken back)", (" ".join(left + hand), gone)))
    return 0


def take(stream, out, names):
    """tar 흐름에서 deb 들을 꺼내고, 끝내 없던 이름들을 낸다. 내용이 온전한지는 부르는 쪽이 sha256 으로 본다.
    게스트의 GNU tar 는 쓰지 않는다 (F-11)"""
    want = {"./var/lib/droiddeck/apt/" + n for n in names}
    try:
        with tarfile.open(fileobj=stream, mode="r|") as tar:
            for m in tar:
                if m.name in want and m.isfile():
                    with open(os.path.join(out, os.path.basename(m.name)), "wb") as f:
                        shutil.copyfileobj(tar.extractfile(m), f)
                    want.remove(m.name)
                    if not want:
                        break
    except tarfile.TarError:
        pass   # 잘린 끝
    return sorted(os.path.basename(n) for n in want)


def main(argv):
    if len(argv) > 3 and argv[1] == "take":
        return 1 if take(sys.stdin.buffer, argv[2], argv[3:]) else 0
    if len(argv) < 2 or argv[1] != "merge":
        print(__doc__, file=sys.stderr)
        return 2
    return merge(argv[2] if len(argv) > 2 else "/")


if __name__ == "__main__":
    sys.exit(main(sys.argv))
