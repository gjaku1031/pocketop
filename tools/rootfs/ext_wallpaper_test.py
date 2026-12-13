#!/usr/bin/python3
"""배경화면 확장의 사진 돌리기 시험 (#158): extensions/wallpaper/bin/wallpaper-rotate 를 가짜 pocketop-ext 와 함께 돌린다.
부르는 법: tools/rootfs/ext-engine-test.sh -k RotateTest. 우분투를 바꾸지 않아 python3 -m unittest 로 그냥 돌려도 된다."""
import importlib.machinery
import importlib.util
import json
import os
import shutil
import sys
import tempfile
import unittest
from unittest import mock

sys.dont_write_bytecode = True   # 확장의 폴더에 무엇이 생기면 묶음 해시가 달라진다
EXT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../extensions/wallpaper")


class RotateTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.dir)
        env = dict(POCKETOP_EXT_DIR=EXT, POCKETOP_EXT_CONFIG=self.dir, POCKETOP_EXT_STATE=self.dir)
        for p in (mock.patch.dict(os.environ, env), mock.patch("subprocess.run", self.command)):
            p.start()
            self.addCleanup(p.stop)
        loader = importlib.machinery.SourceFileLoader("rotate", EXT + "/bin/wallpaper-rotate")
        self.rotate = importlib.util.module_from_spec(importlib.util.spec_from_loader("rotate", loader))
        loader.exec_module(self.rotate)
        self.images = self.rotate.candidates()
        self.asked, self.code = [], 0
        self.put(picture=self.at("picture", 0), monitor="", rotate="hour")

    def at(self, item, n):
        return "/home/ubuntu/.config/pocketop/ext/wallpaper/images/%s/%s" % (item, self.images[item][n].replace("/", "+"))

    def put(self, **values):
        self.values = dict(getattr(self, "values", {}), **values)
        with open(self.dir + "/settings.json", "w") as f:
            json.dump(self.values, f)

    def command(self, argv, check):
        """앱의 pocketop-ext set"""
        self.assertEqual(["pocketop-ext", "set"], argv[:2])
        self.asked.append(tuple(argv[2:]))
        if self.code == 0:
            self.put(**{argv[2]: self.at(argv[2], self.images[argv[2]].index(argv[3]))})
        return mock.Mock(returncode=self.code)

    def turns(self, *times):
        self.asked = []
        for t in times:
            self.rotate.turn(self.images, t)
        return self.asked

    def test_every_hour_round_and_round(self):
        self.assertEqual(8, len(self.images["picture"]))
        self.assertEqual([], self.turns(1000, 1060, 4599))
        self.assertEqual([("picture", self.images["picture"][1])], self.turns(4600, 4660))
        self.put(picture=self.at("picture", 7))
        self.assertEqual([("picture", self.images["picture"][0])], self.turns(5000, 8600), "끝이면 처음으로. 새로 고르면 그때부터 센다")

    def test_both_screens(self):
        self.put(monitor=self.at("monitor", 3))
        self.assertEqual([("picture", self.images["picture"][1]), ("monitor", self.images["monitor"][4])], self.turns(0, 3600))

    def test_leaves_own_pictures(self):
        for value in ("", "/home/ubuntu/.config/pocketop/ext/wallpaper/images/picture/photo-1.jpg", None):
            with self.subTest(value):
                self.put(picture=value)
                self.assertEqual([], self.turns(0, 4000, 8000))

    def test_off(self):
        self.turns(0)
        self.put(rotate="never")
        self.assertEqual([], self.turns(4000, 8000))
        self.put(rotate="half-hour")
        self.assertEqual([], self.turns(9000, 10799), "켠 때부터 센다")
        self.assertEqual(1, len(self.turns(10800)))

    def test_not_from_the_start_after_a_stop(self):
        self.turns(0)
        self.assertEqual(1, len(self.turns(90000, 90060)), "꺼져 있던 동안의 것은 한 번만")
        self.assertEqual([], self.turns(80000, 83599), "시각이 뒤로 갔으면 그때부터")
        self.assertEqual(1, len(self.turns(83600)))

    def test_refused(self):
        for self.code in (5, 6):
            self.turns(0)
            self.assertEqual(1, len(self.turns(4000, 4060)), "안 되면 다음 차례에 다시")
            os.unlink(self.dir + "/rotate.json")

    def test_broken_files(self):
        for name in ("settings.json", "rotate.json"):
            with open(self.dir + "/" + name, "w") as f:
                f.write("[1")
        self.assertEqual([], self.turns(0, 4000))


if __name__ == "__main__":
    unittest.main()
