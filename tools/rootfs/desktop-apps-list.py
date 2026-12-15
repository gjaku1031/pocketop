#!/usr/bin/python3
"""데스크탑 팩에서 '앱' 패키지의 이름을 뽑아 guest/rootfs/usr/local/share/pocketop/desktop-apps.list 를 만든다 (사람이 지운 앱, 결정 102).
앱은 메뉴에 보이는 실행 항목(/usr/share/applications/*.desktop, NoDisplay=true 가 아니고 OnlyShowIn 이 KDE 를 빼지 않는 것)을 가진 패키지다.
데스크탑이 뜨는 데 드는 것(SESSION)은 앱으로 치지 않는다: 지운 것으로 적히면 데스크탑을 다시 깔아도 돌아오지 않는다.
팩(GuestManifest.DESKTOP)을 바꾸면 다시 돌린다. 첫 줄의 팩 이름은 DesktopPackTest 가 GuestManifest 와 견준다.

사용법: zstd -dc <팩>.tar.zst | python3 tools/rootfs/desktop-apps-list.py <팩 이름> > guest/rootfs/usr/local/share/pocketop/desktop-apps.list
"""
import re
import sys
import tarfile

SESSION = {"plasma-desktop", "plasma-workspace", "kwin-wayland", "kubuntu-settings-desktop", "systemsettings"}
APP = re.compile(r"\./usr/share/applications/[^/]+\.desktop")
LIST = re.compile(r"\./var/lib/dpkg/info/([^/:]+)(?::[^/]+)?\.list")


def shown(text):
    if re.search(r"^NoDisplay=true", text, re.M):
        return False
    only = re.search(r"^OnlyShowIn=(.*)$", text, re.M)
    return not only or "KDE" in only.group(1).split(";")


def main(argv):
    if len(argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    apps, lists = set(), {}
    with tarfile.open(fileobj=sys.stdin.buffer, mode="r|") as t:
        for m in t:
            if not m.isfile():
                continue
            if APP.fullmatch(m.name):
                if shown(t.extractfile(m).read().decode("utf-8", "replace")):
                    apps.add(m.name[1:])
            elif LIST.fullmatch(m.name):
                lists[LIST.fullmatch(m.name).group(1)] = t.extractfile(m).read().decode("utf-8", "replace").split("\n")
    names = sorted(n for n, paths in lists.items()
                   if not n.startswith("droiddeck-") and n not in SESSION and apps.intersection(paths))
    sys.stdout.write("# %s\n" % argv[1] + "".join(n + "\n" for n in names))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
