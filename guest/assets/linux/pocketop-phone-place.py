#!/usr/bin/python3
"""파일 관리자(Dolphin)와 파일 창의 옆 목록에 폰 폴더 한 줄을 넣고 뺀다. pocketop-desktop 이 KDE 가 뜨기 전에 부른다.
원본: 저장소 guest/assets/linux/pocketop-phone-place.py (가상 머신을 켤 때마다 새로 놓는다)

usage: pocketop-phone-place.py   (환경 변수 POCKETOP_PHONE_PLACE = 보일 이름, 비었으면 뺀다)

- 사용자의 파일(~/.local/share/user-places.xbel)이라 우리 ID 가 든 책갈피 하나만 글로 넣고 뺀다. 나머지는 한 글자도 바꾸지 않는다.
- 사용자가 지운 줄은 다시 넣지 않는다 (넣은 적이 있다는 표시 파일). 껐다 켜면 다시 넣는다.
- 사용자가 스스로 /sdcard 를 넣어 두었으면 더하지 않고, 끌 때도 그것은 두지 우리 것만 뺀다.
- KDE 의 줄은 bookmark: 같은 접두어를 쓰고 선언은 뿌리에 둔다. 새로 만드는 파일에는 그 선언을 적고, 선언이 빠진 파일은 읽는 사본에만 더한다
  (예전에 만든 파일이 그렇다. KDE 는 그대로 읽으므로 파일의 뿌리는 고치지 않는다).
- 읽지 못하는 꼴이면 건드리지 않는다.
"""
import os
import re
import sys
import tempfile
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

ID = "pocketop-phone-files"
HREF = "file:///sdcard"
# KDE 가 새 파일의 뿌리에 적는 것 (kbookmarks 의 kbookmarkmanager.cpp, createXbelTopLevelElement)
NAMESPACES = {"bookmark": "http://www.freedesktop.org/standards/desktop-bookmarks",
              "kdepriv": "http://www.kde.org/kdepriv",
              "mime": "http://www.freedesktop.org/standards/shared-mime-info"}
EMPTY = ('<?xml version="1.0" encoding="UTF-8"?>\n<!DOCTYPE xbel>\n<xbel'
         + "".join(f' xmlns:{p}="{u}"' for p, u in NAMESPACES.items()) + '>\n</xbel>\n')
ROOT = re.compile(r"""<xbel(?=[\s/>])(?:"[^"]*"|'[^']*'|[^<>"'])*>""")
OURS = re.compile(r"[ \t]*<bookmark\b(?:(?!</bookmark>).)*<ID>" + ID + r"</ID>(?:(?!</bookmark>).)*</bookmark>\n?", re.S)


def declared(text):
    """읽을 때만 쓰는 사본: 뿌리에 빠진 이름공간 선언을 더한다"""
    root = ROOT.search(text)
    if not root:
        return text
    missing = "".join(f' xmlns:{p}="{u}"' for p, u in NAMESPACES.items() if not re.search(rf"\sxmlns:{p}\s*=", root[0]))
    at = root.start() + len("<xbel")
    return text[:at] + missing + text[at:]


def bookmarks(text):
    """책갈피마다 (주소, 우리 것인가). 깨진 글이면 ET.ParseError"""
    return [(b.get("href", "").rstrip("/"), any(e.text == ID for e in b.iter("ID"))) for b in ET.fromstring(declared(text).encode("utf-8")).iter("bookmark")]


def added(text, name):
    line = (f' <bookmark href="{HREF}">\n  <title>{escape(name)}</title>\n  <info>\n'
            '   <metadata owner="http://freedesktop.org">\n'
            '    <bookmark:icon xmlns:bookmark="http://www.freedesktop.org/standards/desktop-bookmarks" name="smartphone"/>\n   </metadata>\n'
            f'   <metadata owner="http://www.kde.org">\n    <ID>{ID}</ID>\n   </metadata>\n  </info>\n </bookmark>\n')
    at = text.rfind("</xbel>")
    return text if at < 0 else text[:at] + line + text[at:]


def write(path, text):
    """다른 이름으로 쓴 뒤 바꿔 넣는다. 사용자가 링크로 두었으면 링크 너머의 파일을 바꾼다"""
    path = os.path.realpath(path)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    mode = os.stat(path).st_mode & 0o777 if os.path.exists(path) else 0o600
    fd, tmp = tempfile.mkstemp(dir=os.path.dirname(path), prefix=".user-places.")
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="") as f:
            f.write(text)
        os.chmod(tmp, mode)
        os.replace(tmp, path)
    except BaseException:
        os.unlink(tmp)
        raise


def main():
    name = os.environ.get("POCKETOP_PHONE_PLACE", "")
    places = os.path.join(os.environ.get("XDG_DATA_HOME") or os.path.expanduser("~/.local/share"), "user-places.xbel")
    mark = os.path.expanduser("~/.config/pocketop/phone-place")
    try:
        with open(places, encoding="utf-8", newline="") as f:
            text = f.read()
    except FileNotFoundError:
        text = ""
    now = bookmarks(text) if text.strip() else []
    ours = sum(mine for _, mine in now)
    if name:
        if not os.path.exists(mark):
            if not any(href == HREF for href, _ in now):
                new = added(text if text.strip() else EMPTY, name)
                if len(bookmarks(new)) != len(now) + 1:
                    return "unexpected format, left as it is"
                write(places, new)
            os.makedirs(os.path.dirname(mark), exist_ok=True)
            with open(mark, "w", encoding="utf-8"):
                pass
    else:
        if ours:
            new = OURS.sub("", text)
            if bookmarks(new) != [b for b in now if not b[1]]:
                return "unexpected format, left as it is"
            write(places, new)
        if os.path.exists(mark):
            os.unlink(mark)
    return None


if __name__ == "__main__":
    try:
        why = main()
    except (OSError, ValueError, ET.ParseError) as e:
        why = str(e)
    if why:
        sys.exit("pocketop-phone-place: " + why)
