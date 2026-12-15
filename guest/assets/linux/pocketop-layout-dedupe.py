#!/usr/bin/env python3
"""두 벌로 저장된 패널·상단바 위젯을 하나로 (pocketop #47).

원본: 저장소 guest/assets/linux/pocketop-layout-dedupe.py (앱이 켤 때마다 덮어씀). pocketop-desktop 이 plasmashell 이 뜨기 전에 부른다:
plasmashell 은 설정을 쥐고 있다가 끝날 때 다시 쓰므로 떠 있는 동안 고치면 되돌아간다.

예전에는 데스크탑이 둘 떠서 plasmashell 둘이 배치 스크립트를 함께 돌렸고, 저마다 만든 위젯과 독이 한 파일에 남았다.
지우는 것은 모양이 똑같은 것뿐이다 (번호 말고 모든 설정이 같음):
  - 한 패널 안의 Pocketop 위젯(BAR) 둘
  - 같은 자리의 패널 둘 (그 안의 위젯, 크기·숨김까지 같음)
다른 위젯이나 설정이 하나라도 다른 것은 사용자가 바꾼 것일 수 있어 둔다. 바꾸기 전 파일은 <파일>.before-dedupe 로 남긴다.
기기마다 한 번만 (~/.config/pocketop/layout-deduped): 나중에 사용자가 일부러 둘을 달면 건드리지 않는다.

usage: pocketop-layout-dedupe [설정 폴더 (기본 ~/.config)]
"""
import os
import re
import shutil
import sys

BAR = "io.github.gjaku1031.pocketop.bar"
PANEL = "org.kde.panel"
LAYOUT = "plasma-org.kde.plasma.desktop-appletsrc"
VIEWS = "plasmashellrc"


def parse(text):
    """[(무리 경로, [줄…])] — 줄은 그대로 둔다. 첫 무리 앞의 줄은 경로 ()"""
    groups = [((), [])]
    for line in text.splitlines(keepends=True):
        if re.fullmatch(r"(\[[^\]]*\])+(\[\$i\])?\s*", line):
            groups.append((tuple(re.findall(r"\[([^\]]*)\]", line)), [line]))
        else:
            groups[-1][1].append(line)
    return groups


def text_of(groups):
    return "".join("".join(lines) for _, lines in groups)


def values(lines):
    return [x.strip() for x in lines[1:] if x.strip()]


def value(groups, path, key):
    for p, lines in groups:
        if p == path:
            for x in values(lines):
                if x.startswith(key + "="):
                    return x[len(key) + 1:]
    return None


def children(groups, path):
    """path 바로 밑 무리 이름들, 나온 차례로"""
    out = []
    for p, _ in groups:
        if len(p) > len(path) and p[:len(path)] == path and p[len(path)] not in out:
            out.append(p[len(path)])
    return out


def shape(groups, path):
    """path 아래 설정 전부 (path 자신의 번호는 빼고). 빈 무리는 없는 것과 같다"""
    return sorted((p[len(path):], sorted(values(lines))) for p, lines in groups if p[:len(path)] == path and values(lines))


def order(groups, panel):
    """그 패널의 위젯 번호들, 보이는 차례로 한 번씩 (AppletOrder 에 없는 것은 뒤에)"""
    have = children(groups, panel + ("Applets",))
    said = (value(groups, panel + ("General",), "AppletOrder") or "").split(";")
    first = [a for a in dict.fromkeys(said) if a in have]
    return first + [a for a in have if a not in first]


def panel_shape(groups, views, panel):
    """패널의 모양: 제 설정, 위젯들의 모양(보이는 차례로), plasmashellrc 의 크기·숨김"""
    own = [(p, v) for p, v in shape(groups, panel) if p[:1] not in (("Applets",), ("General",))]
    general = sorted(x for p, lines in groups if p == panel + ("General",) for x in values(lines) if not x.startswith("AppletOrder="))
    applets = [shape(groups, panel + ("Applets", a)) for a in order(groups, panel)]
    return own, general, applets, shape(views, ("PlasmaViews", "Panel " + panel[1]))


def drop(groups, path):
    return [(p, lines) for p, lines in groups if p[:len(path)] != path]


def dedupe(layout, views):
    """(새 배치, 새 plasmashellrc, 지운 것의 목록)"""
    groups, rc, gone = parse(layout), parse(views), []
    panels = [("Containments", c) for c in children(groups, ("Containments",))
              if value(groups, ("Containments", c), "plugin") == PANEL]
    for panel in panels:
        seen, keep = [], []
        ids = order(groups, panel)
        for a in ids:
            path = panel + ("Applets", a)
            s = shape(groups, path)
            if value(groups, path, "plugin") == BAR and s in seen:
                groups = drop(groups, path)
                gone.append("위젯 " + a)
                continue
            seen.append(s)
            keep.append(a)
        if keep != ids:
            for p, lines in groups:
                if p == panel + ("General",):
                    lines[:] = ["AppletOrder=" + ";".join(keep) + "\n" if x.startswith("AppletOrder=") else x for x in lines]
    seen = []
    for panel in panels:
        s = panel_shape(groups, rc, panel)
        if s[2] and s in seen:   # 빈 패널은 세지 않는다
            groups = drop(groups, panel)
            rc = drop(rc, ("PlasmaViews", "Panel " + panel[1]))
            gone.append("패널 " + panel[1])
        else:
            seen.append(s)
    return text_of(groups), text_of(rc), gone


def read(path):
    try:
        with open(path, encoding="utf-8", newline="") as f:
            return f.read()
    except FileNotFoundError:
        return ""


def replace(path, text):
    shutil.copy2(path, path + ".before-dedupe")
    tmp = path + ".dedupe-new"
    with open(tmp, "w", encoding="utf-8", newline="") as f:
        f.write(text)
    shutil.copymode(path, tmp)
    os.replace(tmp, path)


def main(config):
    mark = os.path.join(config, "pocketop", "layout-deduped")
    if os.path.exists(mark):
        return
    layout, views = os.path.join(config, LAYOUT), os.path.join(config, VIEWS)
    old_layout, old_views = read(layout), read(views)
    new_layout, new_views, gone = dedupe(old_layout, old_views)
    if gone:
        replace(layout, new_layout)
        if new_views != old_views:
            replace(views, new_views)
        print("[pocketop] 두 벌로 저장된 배치를 하나로: " + ", ".join(gone))
    os.makedirs(os.path.dirname(mark), exist_ok=True)
    open(mark, "w").close()


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else os.path.expanduser("~/.config"))
