#!/usr/bin/python3
"""Wine 에만 보일 키보드 배열 목록을 만든다: hangul-keyboards.py <폴더>

모든 배열을 한국어(kr)의 변형으로 적는다. Wine 은 이 목록을 배열의 언어를 아는 데만 쓰고, 글쇠는 컴포지터가 준 것을 쓰므로 배열은 바뀌지 않는다.
이것이 없으면 미국 배열에서 한글이 들어가지 않는 프로그램이 있다 (카카오톡): 창이 포커스를 받을 때 Wine 이 "배열은 영어" 와 "입력기는 한국어" 를
잇달아 보내는데, 앞의 것이 나중에 끝나면 영어가 남아 입력기의 글자를 버린다.
"""
import os
import sys
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

folder = os.path.join(sys.argv[1], "rules")
os.makedirs(folder, exist_ok=True)
rows = []
for layout in ET.parse("/usr/share/X11/xkb/rules/evdev.xml").getroot().findall("./layoutList/layout"):
    name = layout.findtext("configItem/name")
    rows.append((name, layout.findtext("configItem/description")))
    rows += [(name + "-" + v.findtext("name"), v.findtext("description")) for v in layout.findall("variantList/variant/configItem")]
with open(os.path.join(folder, "evdev.xml"), "w", encoding="utf-8") as f:
    f.write('<?xml version="1.0" encoding="UTF-8"?>\n<xkbConfigRegistry version="1.1">\n<layoutList><layout>'
            "<configItem><name>kr</name><description>Pocketop</description></configItem><variantList>\n")
    for name, description in rows:
        f.write("<variant><configItem><name>%s</name><description>%s</description></configItem></variant>\n" % (escape(name), escape(description)))
    f.write("</variantList></layout></layoutList>\n</xkbConfigRegistry>\n")
