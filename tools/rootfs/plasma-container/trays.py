"""trays.py <appletsrc>: 트레이마다 안 위젯 이름을 쉼표로 한 줄 (plasma-container-test, #486).
--reset: 트레이 설정을 #449 까지의 KDE 기본 항목으로 되돌린다 (shownItems·iconSpacing 없음) — 알림만이 아니던 홈 흉내."""
import re
import sys

path = sys.argv[1]
lines = open(path, encoding="utf-8").read().splitlines()
groups, g = {}, None
for i, line in enumerate(lines):
    if line.startswith("["):
        g = line
        groups[g] = {}
    elif "=" in line and g:
        k, v = line.split("=", 1)
        groups[g][k] = (i, v)
trays = [g for g, kv in groups.items() if kv.get("plugin", (0, ""))[1] == "org.kde.plasma.systemtray"]
if "--reset" in sys.argv:
    default = "org.kde.plasma.clipboard,org.kde.plasma.keyboardlayout,org.kde.plasma.manage-inputmethod,org.kde.plasma.notifications,org.kde.plasma.devicenotifier"
    drop = set()
    for t in trays:
        gen = groups.get(t + "[General]", {})
        for k in ("extraItems", "knownItems"):
            if k in gen:
                lines[gen[k][0]] = k + "=" + default
        drop.update(gen[k][0] for k in ("shownItems", "iconSpacing") if k in gen)
    open(path, "w", encoding="utf-8").write("\n".join(l for i, l in enumerate(lines) if i not in drop) + "\n")
    sys.exit(0)
for t in trays:
    kids = sorted(kv["plugin"][1] for h, kv in groups.items()
                  if re.fullmatch(re.escape(t) + r"\[Applets\]\[\d+\]", h) and "plugin" in kv)
    print(",".join(kids) or "-")
