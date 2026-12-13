#!/usr/bin/python3
"""게스트의 계정 만들기(guest/rootfs/usr/local/lib/deck/sysusers) 시험 (#167). 임시 폴더를 rootfs 로 쓴다. 1초."""
import os
import subprocess
import sys
import tempfile
import unittest

PROGRAM = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../guest/rootfs/usr/local/lib/deck/sysusers")
PASSWD = "ubuntu:x:0:0:ubuntu:/home/ubuntu:/bin/bash\nubuntu:x:10234:10234:ubuntu:/home/ubuntu:/bin/bash\nroot:x:0:0:root:/root:/bin/bash\n"
GROUP = "ubuntu:x:0:\nubuntu:x:10234:\nroot:x:0:\nadm:x:4:\n"


class SysusersTest(unittest.TestCase):
    def setUp(self):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        self.root = d.name
        self.put("etc/passwd", PASSWD)
        self.put("etc/group", GROUP)

    def put(self, path, text):
        path = os.path.join(self.root, path)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)

    def added(self):
        """앱이 적은 줄 뒤에 더해진 (passwd, group)"""
        out = []
        for name, had in (("passwd", PASSWD), ("group", GROUP)):
            with open(os.path.join(self.root, "etc", name), encoding="utf-8") as f:
                text = f.read()
            self.assertTrue(text.startswith(had), text)
            out.append(text[len(had):].splitlines())
        return tuple(out)

    def run_it(self, *args, code=0, stdin=""):
        r = subprocess.run([sys.executable, PROGRAM, "--root=" + self.root, *args], input=stdin, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        self.assertEqual(code, r.returncode, r.stdout)
        return r.stdout

    def test_dbus(self):
        self.put("usr/lib/sysusers.d/dbus.conf", '# 주석\n\nu messagebus - "System Message Bus" /nonexistent\n')
        want = (["messagebus:x:999:999:System Message Bus:/nonexistent:/usr/sbin/nologin"], ["messagebus:x:999:"])
        self.run_it("dbus.conf")
        self.assertEqual(want, self.added())
        self.run_it("dbus.conf")
        self.assertEqual(want, self.added(), "두 번 불러도 같다")

    def test_everything_without_a_name(self):
        self.put("usr/lib/sysusers.d/a.conf", "g one -\n")
        self.put("usr/lib/sysusers.d/b.conf", "g never -\n")
        self.put("etc/sysusers.d/b.conf", "g two 50\n")
        self.put("usr/lib/sysusers.d/readme", "g no -\n")
        self.run_it()
        self.assertEqual(([], ["one:x:999:", "two:x:50:"]), self.added())

    def test_numbers_groups_and_members(self):
        self.run_it("--inline", "g video 44", "u! fixed 65", "u clash 65", "u daemonish -:adm", "u file /usr/bin/x - - /bin/sh", "m ubuntu adm", "m ubuntu adm", "m new-user new-group", "r - 500-600")
        passwd, group = self.added_members("adm:x:4:ubuntu")
        self.assertEqual(["fixed:x:65:65::/:/usr/sbin/nologin", "clash:x:999:999::/:/usr/sbin/nologin", "daemonish:x:4:4::/:/usr/sbin/nologin",
                          "file:x:998:998::/:/bin/sh", "new-user:x:996:996::/:/usr/sbin/nologin"], passwd)
        self.assertEqual(["video:x:44:", "fixed:x:65:", "clash:x:999:", "file:x:998:", "new-group:x:997:new-user", "new-user:x:996:"], group)

    def added_members(self, adm):
        path = os.path.join(self.root, "etc/group")
        with open(path, encoding="utf-8") as f:
            text = f.read()
        self.assertIn(adm + "\n", text)
        self.put("etc/group", text.replace(adm, "adm:x:4:"))
        return self.added()

    def test_a_bad_line_does_not_lose_the_rest(self):
        out = self.run_it("-", stdin='u "a:b" -\nx what\nu\nu %m -\nu "broken\nu good -\n')
        self.assertEqual(5, out.count("sysusers: "), out)
        self.assertEqual(["good:x:999:999::/:/usr/sbin/nologin"], self.added()[0])

    def test_changes_nothing_when_it_should_not(self):
        self.run_it("missing.conf", code=1)
        self.run_it("--version")
        self.run_it("--dry-run", "--inline", "u a -")
        self.assertEqual(([], []), self.added())


if __name__ == "__main__":
    unittest.main()
