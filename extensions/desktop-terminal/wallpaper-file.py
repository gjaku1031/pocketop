#!/usr/bin/python3
"""데스크탑이 꺼져 있을 때 지우면: 배치 파일에서 우리가 놓은 단색 바탕을 앞의 그림으로. usage: wallpaper-file.py <#rrggbb>
켜져 있을 때의 wallpaper.js 와 같은 규칙이다. 색이 우리 것 그대로인 바탕화면의 wallpaperplugin 한 줄만 고친다."""
import os
import re
import sys

path = os.path.expanduser("~/.config/plasma-org.kde.plasma.desktop-appletsrc")
try:
    with open(path, encoding="utf-8") as f:
        text = f.read()
except OSError:
    sys.exit(0)
ours = set(re.findall(r"^\[Containments\]\[(\d+)\]\[Wallpaper\]\[org\.kde\.color\]\[General\]\n(?:[^\[\n].*\n|\n)*?Color=%s$" % re.escape(sys.argv[1]), text, re.M))
for n in ours:
    text = re.sub(r"(^\[Containments\]\[%s\]\n(?:[^\[\n].*\n)*?wallpaperplugin=)org\.kde\.color$" % n, r"\1org.kde.image", text, count=1, flags=re.M)
if ours:
    with open(path + ".new", "w", encoding="utf-8") as f:
        f.write(text)
    os.chmod(path + ".new", os.stat(path).st_mode & 0o777)
    os.replace(path + ".new", os.path.realpath(path))
