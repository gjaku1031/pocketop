#!/usr/bin/env python3
"""파일 관리자 옆 목록의 폰 폴더(guest/assets/linux/pocketop-phone-place.py) 시험. 우분투·폰 없이, 1초.
usage: python3 tools/rootfs/phone-place-test.py"""
import os
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../guest/assets/linux/pocketop-phone-place.py")
# KDE 가 쓰는 꼴 (KF6): 이름공간은 뿌리에, 시스템 항목과 사용자가 더한 항목
KDE = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE xbel>
<xbel xmlns:bookmark="http://www.freedesktop.org/standards/desktop-bookmarks" xmlns:kdepriv="http://www.kde.org/kdepriv" xmlns:mime="http://www.freedesktop.org/standards/shared-mime-info">
 <info>
  <metadata owner="http://www.kde.org">
   <kde_places_version>4</kde_places_version>
  </metadata>
 </info>
 <bookmark href="file:///home/ubuntu">
  <title>Home</title>
  <info>
   <metadata owner="http://freedesktop.org">
    <bookmark:icon name="user-home"/>
   </metadata>
   <metadata owner="http://www.kde.org">
    <ID>1700000000/0</ID>
    <isSystemItem>true</isSystemItem>
   </metadata>
  </info>
 </bookmark>
 <bookmark href="file:///home/ubuntu/%ED%95%9C%EA%B8%80">
  <title>내 자료 &amp; 글</title>
 </bookmark>
</xbel>
"""
# KDE 가 새 파일의 뿌리에 적는 선언 (kbookmarks 의 createXbelTopLevelElement)
ROOT = {p: f'xmlns:{p}="{u}"' for p, u in (("bookmark", "http://www.freedesktop.org/standards/desktop-bookmarks"),
                                           ("kdepriv", "http://www.kde.org/kdepriv"), ("mime", "http://www.freedesktop.org/standards/shared-mime-info"))}
# KDE 가 남의 파일에 더하는 줄. 접두어는 뿌리의 선언에 기댄다
KDE_LINE = """ <bookmark href="trash:/">
  <title>Trash</title>
  <info>
   <metadata owner="http://freedesktop.org">
    <bookmark:icon name="user-trash"/>
    <mime:mime-type type="inode/directory"/>
   </metadata>
  </info>
 </bookmark>
"""


class PlaceTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)
        self.home = self.dir.name
        self.places = os.path.join(self.home, ".local/share/user-places.xbel")

    def run_it(self, name, ok=True):
        env = {"HOME": self.home, "PATH": os.environ["PATH"], "POCKETOP_PHONE_PLACE": name, "LANG": "C.UTF-8"}
        r = subprocess.run([sys.executable, SCRIPT], env=env, capture_output=True, text=True)
        self.assertEqual(ok, r.returncode == 0, r.stderr)

    def put(self, text):
        os.makedirs(os.path.dirname(self.places), exist_ok=True)
        with open(self.places, "w", encoding="utf-8") as f:
            f.write(text)

    def text(self):
        with open(self.places, encoding="utf-8") as f:
            return f.read()

    def titles(self):
        return [b.findtext("title") for b in ET.fromstring(self.text().encode()).iter("bookmark")]

    def test_켜면_한_줄을_더하고_끄면_그_줄만_빠져_글자까지_그대로다(self):
        self.put(KDE)
        self.run_it("폰 파일")
        self.assertEqual(["Home", "내 자료 & 글", "폰 파일"], self.titles())
        self.run_it("폰 파일")
        self.assertEqual(3, len(self.titles()), "다시 켠 데스크탑에서 늘지 않는다")
        self.run_it("")
        self.assertEqual(KDE, self.text())

    def test_KDE_가_고쳐_쓴_우리_줄도_뺀다(self):
        self.put(KDE)
        self.run_it("Phone files")
        # KDE 는 파일을 통째로 다시 쓰며 빈칸과 속성의 차례를 바꾸고 제 표시를 더한다. 사용자가 이름을 바꿨을 수도 있다
        self.put(self.text().replace("<title>Phone files</title>", "<title>My phone</title>").replace("  <info>\n   <metadata", "<info><metadata")
                 .replace("<ID>pocketop-phone-files</ID>", "<ID>pocketop-phone-files</ID>\n<IsHidden>true</IsHidden>"))
        self.run_it("")
        self.assertEqual(["Home", "내 자료 & 글"], self.titles())

    def test_파일이_없으면_만들고_끄면_비운다(self):
        self.run_it("Phone & files")
        self.assertEqual(["Phone & files"], self.titles())
        self.run_it("")
        self.assertEqual([], self.titles())

    def test_새로_만든_파일에_KDE_가_줄을_더해도_끌_수_있다(self):
        self.run_it("Phone files")
        root = self.text().split("<xbel", 1)[1].split(">", 1)[0]
        self.put(self.text().replace("</xbel>", KDE_LINE + "</xbel>"))
        self.run_it("")
        self.assertEqual(["Trash"], self.titles())
        for declared in ROOT.values():
            self.assertIn(declared, root)

    def test_선언이_빠진_채_KDE_의_줄이_든_파일도_넣고_뺀다(self):
        # 앞선 판이 만든 파일(<xbel> 에 선언 없음)에 KDE 가 줄을 더한 꼴. 접두어 하나만 선언된 파일도
        for root in ("<xbel>", f"<xbel {ROOT['mime']}>"):
            bare = '<?xml version="1.0" encoding="UTF-8"?>\n<!DOCTYPE xbel>\n' + root + "\n" + KDE_LINE + ' <bookmark href="tags:/">\n  <info><kdepriv:x/></info>\n </bookmark>\n</xbel>\n'
            self.put(bare)
            self.run_it("Phone files")
            self.assertIn("<title>Phone files</title>", self.text())
            self.assertIn(root, self.text())
            self.run_it("")
            self.assertEqual(bare, self.text())

    def test_꺼져_있으면_아무것도_만들지_않는다(self):
        self.run_it("")
        self.assertFalse(os.path.exists(self.places))

    def test_사용자가_지운_줄은_되살리지_않고_껐다_켜면_다시_넣는다(self):
        self.put(KDE)
        self.run_it("Phone files")
        self.put(KDE)
        self.run_it("Phone files")
        self.assertEqual(KDE, self.text())
        self.run_it("")
        self.run_it("Phone files")
        self.assertIn("Phone files", self.titles())

    def test_사용자가_넣어_둔_sdcard_는_두고_더하지_않는다(self):
        mine = KDE.replace("</xbel>", ' <bookmark href="file:///sdcard/">\n  <title>내 폰</title>\n </bookmark>\n</xbel>')
        self.put(mine)
        self.run_it("Phone files")
        self.assertEqual(mine, self.text())
        self.run_it("")
        self.assertEqual(mine, self.text())

    def test_깨진_파일은_건드리지_않는다(self):
        for broken in ("<xbel><bookmark", "<xbel/>", "<xbel><bookmark:icon></xbel>", "<xbel><other:x/></xbel>"):
            self.put(broken)
            self.run_it("Phone files", ok=False)
            self.assertEqual(broken, self.text())

    def test_링크로_둔_파일은_링크를_남긴다(self):
        self.put(KDE)
        real = os.path.join(self.home, "real.xbel")
        os.rename(self.places, real)
        os.symlink(real, self.places)
        self.run_it("Phone files")
        self.assertTrue(os.path.islink(self.places))
        self.assertIn("Phone files", self.titles())


if __name__ == "__main__":
    unittest.main()
