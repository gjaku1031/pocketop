#!/usr/bin/python3
"""Deck: 데스크탑 팩의 상태 파일을 지금 rootfs 것에 합친다 (#230, ADR-0024). deck-desktop-install 이 부른다.

팩은 DroidDeck 런타임 위에서 만든 것이고 Deck 의 rootfs 는 공식 Ubuntu base 에서 만든다. 앱은 팩을 풀 때 이미 있는 파일을
덮지 않고, 아래 상태 파일은 /var/lib/deck/pack/ 으로 따로 꺼내 둔다 (앱의 guest/DesktopPack.java). 이 스크립트가 합친다.

  status         팩이 새로 넣은 패키지만 더한다 (런타임 상태는 orig-status, 없으면 rootfs 의 originals/). 지금 있는 패키지는 지금 것이 이긴다 (파일도 덮지 않았다).
                 런타임에 원래 있던 패키지(팩 안에 파일이 없다)는 더하지 않는다 → 필요한 것은 뒤의 apt-get -f install 이 깐다.
                 droiddeck-* 패키지는 더하지 않는다 (런타임 패키지에 기대는 묶음 패키지. 그 파일들은 주인 없는 파일로 남는다).
  diversions     더한 패키지와 droiddeck-desktop 이 돌려 둔 것만 더한다 (돌려진 파일이 팩에 그 모양으로 들어 있다).
  triggers-File  (경로, 패키지 이름)이 없는 줄만 더한다 (더한 패키지의 파일 트리거가 살아 있게. 아키텍처 표기만 다른 줄은 같은 것).
  passwd, group  없는 이름만 더한다 (패키지가 만든 시스템 계정).

팩이 들여온 패키지의 이름은 /var/lib/deck/desktop-packages 에 적는다: deck-desktop-remove 가 이것을 보고 지운다 (#17).

사용법: desktop_pack.py merge [rootfs 폴더, 기본 /]
"""
import os
import sys

# 글은 앱의 언어로 (#12): 앱이 DECK_LANG 을 넘기고, 없으면 LANG
KO = next((v for v in map(os.environ.get, ("DECK_LANG", "LC_ALL", "LC_MESSAGES", "LANG")) if v), "").startswith("ko")


def t(ko, en):
    return ko if KO else en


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


def merge_status(cur, pack, orig):
    """(합친 것, 더한 패키지 이름들, 더하지 않은 런타임 패키지 이름들)"""
    merged = dict(cur)
    added, runtime = [], []
    for key, (ver, block) in pack.items():
        name = key[0]
        if name.startswith(DROP_PREFIX) or key in cur:
            continue
        if key in orig and orig[key][0] == ver:
            runtime.append(name)
            continue
        merged[key] = (ver, block)
        added.append(name)
    return merged, added, runtime


def desktop_names(pack, orig, before):
    """팩이 이 rootfs 에 들여온 패키지 이름. 이미 합친 게스트에 다시 깔 때도 같은 답이 나오게, 지금 상태가 아니라
    데스크탑을 처음 깔기 전의 상태(before)와 견준다"""
    had = {name for name, _ in before}
    return sorted({key[0] for key, (ver, _) in pack.items()
                   if not key[0].startswith(DROP_PREFIX) and key[0] not in had and not (key in orig and orig[key][0] == ver)})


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


def merge_triggers(cur, pack):
    """앞선 합치기가 이미 겹쳐 넣은 줄(예전 합치기는 줄 글자로만 비교했다)도 하나만 남긴다"""
    have, out, extra = set(), [], []
    for i, l in enumerate(cur + pack):
        if trigger_key(l) in have:
            continue
        have.add(trigger_key(l))
        out.append(l)
        if i >= len(cur):
            extra.append(l)
    return out, extra


def merge_accounts(cur, pack):
    """passwd·group: 이름(첫 칸)이 없는 줄만 더한다"""
    have = {l.split(":", 1)[0] for l in cur}
    extra = [l for l in pack if l.split(":", 1)[0] not in have]
    return cur + extra, extra


def read_lines(path):
    if not os.path.exists(path):
        return []
    with open(path, encoding="utf-8", errors="replace") as f:
        return [l for l in f.read().split("\n") if l != ""]


def write_atomic(path, text):
    tmp = path + ".deck-new"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(text)
    os.replace(tmp, path)


def merge(root):
    aside = os.path.join(root, "var/lib/deck/pack")
    dpkg = os.path.join(root, "var/lib/dpkg")
    # 팩을 만든 런타임의 상태: 앱이 이번 팩에서 꺼내 둔 것(orig-status)을 쓴다. 예전 앱은 rootfs 의 originals/ 에 풀었는데,
    # 다른 판의 팩을 다시 풀 때 옛 판 것이 남아 새 런타임 패키지를 팩이 더한 것으로 잘못 봤다 (#17, rc5 → rc7)
    orig_status = os.path.join(aside, "orig-status")
    if not os.path.isfile(orig_status):
        orig_status = os.path.join(root, "usr/share/droiddeck/desktop/originals/var/lib/dpkg/status")
    for need in (os.path.join(aside, "status"), orig_status):
        if not os.path.isfile(need):
            print("desktop_pack: " + t("없음: %s (팩을 먼저 풀어야 해요)", "missing: %s (unpack the pack first)") % need, file=sys.stderr)
            return 1

    cur = parse_status(os.path.join(dpkg, "status"))
    pack, orig = parse_status(os.path.join(aside, "status")), parse_status(orig_status)
    merged, added, runtime = merge_status(cur, pack, orig)
    backup = os.path.join(root, "var/lib/deck/status.before-desktop")
    if not os.path.exists(backup):
        with open(os.path.join(dpkg, "status"), encoding="utf-8", errors="replace") as f:
            write_atomic(backup, f.read())
    write_atomic(os.path.join(root, "var/lib/deck/desktop-packages"),
                 "".join(n + "\n" for n in desktop_names(pack, orig, parse_status(backup))))
    write_atomic(os.path.join(dpkg, "status"), "".join(block + "\n\n" for _, block in merged.values()))
    print(t("   패키지 %d개 더함 (전체 %d), 런타임 패키지 %d개는 apt 가 필요한 것만 깜",
            "   %d packages added (%d in all); of %d runtime packages, apt installs only what is needed") % (len(added), len(merged), len(runtime)))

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
    print(t("   diversion %d개 더함", "   %d diversions added") % len(extra))

    for name, target, how in (("triggers-File", os.path.join(dpkg, "triggers/File"), merge_triggers),
                              ("passwd", os.path.join(root, "etc/passwd"), merge_accounts),
                              ("group", os.path.join(root, "etc/group"), merge_accounts)):
        cur_lines = read_lines(target)
        lines, extra = how(cur_lines, read_lines(os.path.join(aside, name)))
        if lines != cur_lines:
            write_atomic(target, "".join(l + "\n" for l in lines))
        print(t("   %s %d줄 더함", "   %s: %d lines added") % (name, len(extra)))
    return 0


def main(argv):
    if len(argv) < 2 or argv[1] != "merge":
        print(__doc__, file=sys.stderr)
        return 2
    return merge(argv[2] if len(argv) > 2 else "/")


if __name__ == "__main__":
    sys.exit(main(sys.argv))
