#!/usr/bin/python3
"""앱의 Wine(데스크탑의 일부, PRD 결정 129·ADR-0071) 스크립트 시험 (#141). tools/rootfs/wine-script-test.sh 가 우분투 26.04 컨테이너 안에서 돌린다. 네트워크는 쓰지 않는다.

진짜 Hangover·FEX 를 받아 깔고 윈도우 프로그램을 띄우는 것은 tools/rootfs/wine-app-test.sh (KWin 과 함께, 400 MB 를 받는다).
"""
import hashlib
import importlib.machinery
import importlib.util
import json
import io
import os
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import threading
import unittest

sys.dont_write_bytecode = True
REPO = os.environ.get("POCKETOP_REPO", "/repo")
WINE = REPO + "/guest/rootfs/usr/local/lib/pocketop/wine"
SBIN = REPO + "/guest/rootfs/usr/local/sbin"
spec = importlib.util.spec_from_file_location("slim", WINE + "/slim.py")
slim = importlib.util.module_from_spec(spec)
spec.loader.exec_module(slim)


def load(name, path):
    loader = importlib.machinery.SourceFileLoader(name, path)
    module = importlib.util.module_from_spec(importlib.util.spec_from_loader(name, loader))
    loader.exec_module(module)
    return module


wrapper = load("pocketop_wine", WINE + "/wine")
sys.path.insert(0, WINE)
programs = load("programs", WINE + "/programs.py")


def pe(*sections):
    """작은 PE 파일. sections: (이름, 내용)…. 긴 이름은 심볼 표 뒤의 글에 둔다 (Wine 의 파일처럼)"""
    strings, heads, body = b"", b"", b""
    start = 0x400
    for i, (name, data) in enumerate(sections):
        data = data.ljust(0x200, b"\0")
        if len(name) > 8:
            short = b"/%d" % (4 + len(strings))
            strings += name + b"\0"
        else:
            short = name
        heads += struct.pack("<8sIIII16x", short, len(data), 0x1000 * (i + 1), len(data), start + len(body))
        body += data
    symbols = start + len(body)
    optional = bytearray(240)
    struct.pack_into("<I", optional, 32, 0x1000)
    struct.pack_into("<I", optional, 56, 0x1000 * (len(sections) + 1))
    head = b"MZ".ljust(60, b"\0") + struct.pack("<I", 64) + b"PE\0\0"
    head += struct.pack("<HHIIIHH", 0xAA64, len(sections), 0, symbols, 1, len(optional), 0) + optional + heads
    return head.ljust(start, b"\0") + body + bytes(18) + struct.pack("<I", 4 + len(strings)) + strings


class Slim(unittest.TestCase):
    def test_debug_sections_go(self):
        full = pe((b".text", b"code"), (b".rsrc", b"icon"), (b".debug_info", b"x" * 4096), (b".debug_line", b"y" * 4096))
        small = slim.slim_pe(full)
        self.assertEqual(0x400 + 0x400, len(small))
        self.assertEqual(full[0x400:0x800], small[0x400:], "코드와 그림은 그대로")
        self.assertEqual((2, 0, 0, 0), struct.unpack_from("<HIII", small, 64 + 6), "구역 수, 심볼 표 없음")
        self.assertEqual(0x3000, struct.unpack_from("<I", small, 64 + 24 + 56)[0], "메모리 크기")
        self.assertNotIn(b".debug", small)
        self.assertEqual(small, slim.slim_pe(small), "두 번 해도 같다")

    def test_unknown_shapes_stay(self):
        """디버그 구역이 없거나, 가운데 끼었거나, PE 가 아니면 손대지 않는다"""
        for b in (pe((b".text", b"code")), pe((b".debug_info", b"x"), (b".text", b"code")), b"\x7fELF" + bytes(100), b"MZ" + bytes(200), b""):
            self.assertEqual(b, slim.slim_pe(b))

    def test_deb(self):
        """tar 안의 deb 을 줄여 다시 묶는다: dpkg 가 깔 수 있고, 깔린 것이 패키지의 기록과 같다"""
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d)
        tree = d + "/tree"
        dll = pe((b".text", b"code"), (b".debug_info", b"x" * 100000))
        files = {"/usr/lib/wine/aarch64-windows/pkt.dll": dll, "/usr/lib/wine/aarch64-windows/libpkt.a": b"a", "/usr/include/pkt.h": b"h",
                 "/usr/share/pkt-wine/note": b"note"}
        for path, data in files.items():
            os.makedirs(os.path.dirname(tree + path), exist_ok=True)
            with open(tree + path, "wb") as f:
                f.write(data)
        os.symlink("note", tree + "/usr/share/pkt-wine/link")
        os.makedirs(tree + "/DEBIAN")
        with open(tree + "/DEBIAN/control", "w") as f:
            f.write("Package: pkt-wine\nVersion: 1.0~x\nArchitecture: all\nInstalled-Size: 999\nMaintainer: Test <test@example.com>\nDescription: test\n")
        subprocess.run(["dpkg-deb", "--root-owner-group", "--build", tree, d + "/pkt-wine.deb"], check=True, stdout=subprocess.DEVNULL)
        with tarfile.open(d + "/all.tar", "w") as t:
            t.add(d + "/pkt-wine.deb", "pkt-wine.deb")
            t.addfile(tarfile.TarInfo("README"), io.BytesIO())
        os.makedirs(d + "/out")
        subprocess.run([WINE + "/slim.py", d + "/all.tar", d + "/out"], check=True, stdout=subprocess.DEVNULL)
        self.assertEqual(["pkt-wine.deb"], os.listdir(d + "/out"))
        self.assertFalse(os.path.exists(d + "/all.tar"), "받은 것은 지워 자리를 비운다")
        self.addCleanup(subprocess.run, ["dpkg", "--purge", "pkt-wine"], stdout=subprocess.DEVNULL)
        subprocess.run(["dpkg", "-i", d + "/out/pkt-wine.deb"], check=True, stdout=subprocess.DEVNULL)

        def ask(*argv):
            return subprocess.run(argv, stdout=subprocess.PIPE, text=True, check=True).stdout
        self.assertEqual("1.0~x+pocketop1", ask("dpkg-query", "-W", "-f", "${Version}", "pkt-wine"))
        self.assertEqual("", ask("dpkg", "--verify", "pkt-wine"))
        listed = ask("dpkg", "-L", "pkt-wine")
        self.assertIn("/usr/share/pkt-wine/link", listed)
        self.assertNotIn("/usr/include/pkt.h", listed)
        self.assertNotIn("libpkt.a", listed)
        self.assertEqual(0x600, os.path.getsize("/usr/lib/wine/aarch64-windows/pkt.dll"))


# 진짜 Wine 의 흉내: 받은 인자와 환경 몇 가지를 한 줄 JSON 으로 적는다. wineboot -i 는 Wine 처럼 폴더를 만든다
FAKE_WINE = r"""#!/usr/bin/python3
import json, os, sys, time
p, a = os.environ.get("WINEPREFIX", ""), sys.argv[1:]
keys = ("WINEDEBUG", "WINEDLLOVERRIDES", "FEX_DISKCACHE", "FEX_DISKCACHEANONCACHING", "FEX_APP_CONFIG_LOCATION", "XDG_CURRENT_DESKTOP",
        "DISPLAY", "LC_ALL", "LIBGL_ALWAYS_SOFTWARE", "XKB_CONFIG_ROOT", "MIMALLOC_DISABLE_REDIRECT", "WINEQT_D3D_NO_VBLANK_THREAD", "GALLIUM_DRIVER",
        "MESA_LOADER_DRIVER_OVERRIDE", "VK_ICD_FILENAMES", "ZINK_DEBUG")
with open(os.environ["FAKE_LOG"], "a") as f:
    f.write(json.dumps({"args": a, "env": {k: os.environ.get(k) for k in keys}}) + "\n")
if a[:1] == ["wineboot"]:
    time.sleep(float(os.environ.get("FAKE_SLOW", "0")))
    if a[1:] == ["-i"]:
        for d in ("drive_c/windows/system32", "drive_c/users/root"):
            os.makedirs(os.path.join(p, d), exist_ok=True)
        with open(os.path.join(p, "system.reg"), "w") as f:
            f.write("WINE REGISTRY\n")
        for n in ("same.dll", "own.dll"):
            with open(os.path.join(p, "drive_c/windows/system32", n), "w") as f:
                f.write("same" if n == "same.dll" else "changed")
        os.symlink(os.environ["HOME"], os.path.join(p, "drive_c/users/root/Desktop"))
if a[:2] == ["regedit", "/S"]:
    with open(a[2], encoding="utf-16") as f, open(os.path.join(p, "seen.reg"), "w") as out:
        out.write(f.read())
"""


class Wrapper(unittest.TestCase):
    """감싸개 /usr/local/bin/wine: 처음 부를 때 폴더를 맞추고, 설정을 입혀 진짜 Wine 이 된다. 진짜 Wine 은 흉내 (FAKE_WINE)"""

    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d)
        for sub in ("bin", "lib/aarch64-windows", "share", "house"):
            os.makedirs(os.path.join(self.d, sub))
        real = self.d + "/bin/wine"
        with open(real, "w") as f:
            f.write(FAKE_WINE)
        with open(self.d + "/bin/wineserver", "w") as f:
            f.write("#!/bin/sh\nexit 0\n")
        os.chmod(real, 0o755)
        os.chmod(self.d + "/bin/wineserver", 0o755)
        with open(self.d + "/share/wine.inf", "w") as f:
            f.write("[Version]\n")
        with open(self.d + "/lib/aarch64-windows/same.dll", "w") as f:
            f.write("same")
        with open(self.d + "/lib/aarch64-windows/own.dll", "w") as f:
            f.write("package")
        for n in ("libarm64ecfex.dll", "libwow64fex.dll"):
            with open(self.d + "/lib/aarch64-windows/" + n, "w") as f:
                f.write("fex")
        self.prefix = self.d + "/house/.wine"
        self.log = self.d + "/log"
        with open(self.d + "/wine-fex", "w") as f:
            f.write("fex-emu-wine 2612.1-1~r\n")
        os.makedirs(self.d + "/proc/self")
        self.env = {"PATH": os.environ["PATH"], "HOME": self.d + "/house", "LANG": "C.UTF-8", "FAKE_LOG": self.log,
                    "POCKETOP_WINE_REAL": real, "POCKETOP_WINE_BUILTIN": self.d + "/lib", "POCKETOP_WINE_INF": self.d + "/share/wine.inf",
                    "POCKETOP_WINE_HANGUL": self.d + "/hangul", "POCKETOP_WINE_OPENING": self.d + "/opening", "DISPLAY": ":0",
                    "POCKETOP_WINE_FEX_MARK": self.d + "/wine-fex", "POCKETOP_WINE_PROC": self.d + "/proc",
                    "POCKETOP_WINE_CPUINFO": self.d + "/cpuinfo"}

    def wine(self, *args, **more):
        return subprocess.run([WINE + "/wine", *args], env=dict(self.env, **more), stdin=subprocess.DEVNULL,
                              stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=60)

    def calls(self):
        try:
            with open(self.log) as f:
                return [json.loads(line) for line in f]
        except FileNotFoundError:
            return []

    def test_first_call_prepares_then_becomes_wine(self):
        """처음 부르면 ~/.wine 을 만들고 설정을 넣은 뒤 그 프로그램을 띄운다. 둘째부터는 바로 띄운다"""
        r = self.wine("notepad")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertIn("preparing the Windows environment", r.stderr)
        args = [c["args"][:2] for c in self.calls()]
        self.assertEqual([["wineboot", "-i"], ["regedit", "/S"], ["notepad"]], args)
        self.assertEqual(["mscoree,mshtml=;winemenubuilder.exe=d", "mscoree,mshtml=;winemenubuilder.exe=d", "mscoree,mshtml="],
                         [c["env"]["WINEDLLOVERRIDES"] for c in self.calls()], "새 폴더를 맞추는 동안만 바로가기 만들기를 끈다: 파일 연결을 끄기 전이다")
        with open(self.prefix + "/seen.reg") as f:
            reg = f.read()
        self.assertIn('"Graphics"="wayland"', reg)
        self.assertIn("[HKEY_CURRENT_USER\\Software\\Wine\\FileOpenAssociations]\n\"Enable\"=\"N\"", reg)
        self.assertIn('"InstallLanguage"="0409"', reg)
        self.assertIn('"Gulim"="NanumGothic"', reg, "영어 윈도우에서도 한글 글꼴 바꾸기")
        self.assertFalse(os.path.exists(self.prefix + "/pocketop.reg"), "넣은 뒤 지운다")
        sys32 = self.prefix + "/drive_c/windows/system32/"
        self.assertFalse(os.path.islink(sys32 + "same.dll"), "패키지와 같은 파일도 복사본 그대로: 링크면 설치 프로그램이 패키지의 파일을 덮는다")
        self.assertFalse(os.path.islink(sys32 + "own.dll"), "다른 파일은 그대로")
        desktop = self.prefix + "/drive_c/users/root/Desktop"
        self.assertTrue(os.path.isdir(desktop) and not os.path.islink(desktop), "바탕화면은 폴더 안")
        os.unlink(self.log)
        self.assertEqual(0, self.wine("notepad", "a.txt").returncode)
        self.assertEqual([["notepad", "a.txt"]], [c["args"] for c in self.calls()], "맞춘 폴더는 다시 맞추지 않는다")

    def test_prefix_made_by_bare_wine_is_finished_without_addon_windows(self):
        """감싸개가 없을 때 맨 Wine(/usr/bin/wine)이 만들다 만 ~/.wine (Wine Mono 설치 창에서 '취소'): 다음 감싸개 실행이
        그 폴더를 Mono·Gecko 를 묻지 않는 환경의 wineboot -u 로 마저 맞추고 설정을 넣은 뒤 프로그램을 띄운다"""
        os.makedirs(self.prefix + "/drive_c/users/root")
        with open(self.prefix + "/system.reg", "w") as f:
            f.write("WINE REGISTRY\n")
        r = self.wine("setup.exe")
        self.assertEqual(0, r.returncode, r.stderr)
        self.assertEqual([["wineboot", "-u"], ["regedit", "/S"], ["setup.exe"]], [c["args"][:2] for c in self.calls()])
        self.assertEqual(["mscoree,mshtml="] * 3, [c["env"]["WINEDLLOVERRIDES"] for c in self.calls()])
        self.assertTrue(os.path.exists(self.prefix + "/seen.reg"), "Pocketop 의 설정(한글·파일 연결 끄기)이 들어간다")

    def test_language_or_wine_change_updates(self):
        """앱의 언어나 Wine 의 판(wine.inf)이 바뀌면 다음 부름에서 wineboot -u 로 맞춘다"""
        self.wine("notepad")
        os.unlink(self.log)
        r = self.wine("notepad", POCKETOP_LANG="ko")
        self.assertIn("preparing the Windows environment", r.stderr)
        self.assertEqual([["wineboot", "-u"], ["regedit", "/S"], ["notepad"]], [c["args"][:2] for c in self.calls()])
        with open(self.prefix + "/seen.reg") as f:
            self.assertIn('"InstallLanguage"="0412"', f.read())
        self.assertEqual("ko_KR.UTF-8", self.calls()[-1]["env"]["LC_ALL"])
        os.unlink(self.log)
        with open(self.d + "/share/wine.inf", "a") as f:
            f.write("; 새 판\n")
        self.wine("notepad", POCKETOP_LANG="ko")
        self.assertEqual(["wineboot", "-u"], self.calls()[0]["args"])

    def test_links_from_before_become_copies(self):
        """전의 감싸개(표시 4)가 패키지로 이어 둔 링크는 다음 부름에서 복사본이 된다: 링크 너머 /usr/lib/wine 을 덮지 않게"""
        self.wine("notepad")
        sys32 = self.prefix + "/drive_c/windows/system32/"
        os.unlink(sys32 + "same.dll")
        os.symlink(self.d + "/lib/aarch64-windows/same.dll", sys32 + "same.dll")
        with open(self.prefix + "/.pocketop-wine") as f:
            stamp = f.read()
        with open(self.prefix + "/.pocketop-wine", "w") as f:
            f.write("4" + stamp[1:])
        os.unlink(self.log)
        self.wine("notepad")
        self.assertEqual(["wineboot", "-u"], self.calls()[0]["args"])
        self.assertFalse(os.path.islink(sys32 + "same.dll"))
        with open(sys32 + "same.dll") as f:
            self.assertEqual("same", f.read())
        with open(sys32 + "same.dll", "w") as f:   # 설치 프로그램이 덮는다
            f.write("vcredist")
        with open(self.d + "/lib/aarch64-windows/same.dll") as f:
            self.assertEqual("same", f.read(), "패키지의 파일은 그대로")

    def test_running_programs_put_off_language_change(self):
        """앱의 언어가 바뀌어도 그 폴더에 사람이 띄운 프로그램이 돌면 다시 맞추지 않는다 (맞추려면 모두 끝내야 한다). 다음에 아무것도 없을 때 맞춘다"""
        self.wine("notepad")
        pid = self.d + "/proc/4242"
        os.makedirs(pid)
        for name, data in (("cmdline", b"C:\\Program Files\\Example\\Example.exe\0"), ("environ", b"WINEPREFIX=" + self.prefix.encode() + b"\0"),
                           ("comm", b"Example.exe\n")):
            with open(pid + "/" + name, "wb") as f:
                f.write(data)
        os.unlink(self.log)
        r = self.wine("notepad", POCKETOP_LANG="ko")
        self.assertIn("will be updated next time", r.stderr)
        self.assertEqual([["notepad"]], [c["args"] for c in self.calls()], "맞추지 않고 바로 띄운다")
        with open(self.d + "/share/wine.inf", "a") as f:
            f.write("; 새 판\n")
        os.unlink(self.log)
        self.wine("notepad", POCKETOP_LANG="ko")
        self.assertEqual(["wineboot", "-u"], self.calls()[0]["args"], "Wine 의 판이 바뀌면 그래도 맞춘다")
        shutil.rmtree(pid)
        os.unlink(self.log)
        self.wine("notepad", POCKETOP_LANG="ko")
        self.assertEqual([["notepad"]], [c["args"] for c in self.calls()], "그새 맞췄다")

    def test_two_at_once_prepare_once(self):
        """둘이 같이 처음 불려도 하나만 맞추고, 다른 것은 기다렸다가 띄운다"""
        env = dict(self.env, FAKE_SLOW="1")
        ps = [subprocess.Popen([WINE + "/wine", name], env=env, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, text=True)
              for name in ("one", "two")]
        said = [p.communicate(timeout=60)[1] for p in ps]
        self.assertEqual([0, 0], [p.returncode for p in ps], "\n".join(said))
        args = [c["args"][0] for c in self.calls()]
        self.assertEqual(1, args.count("wineboot"))
        self.assertEqual(["one", "two"], sorted(a for a in args if a in ("one", "two")))

    def test_fex_cache_at_once(self):
        """여럿이 같이 번역 캐시를 FEX 의 판에 맞춰도 하나만 비운다: 아무도 죽지 않고, 먼저 뜬 프로그램이 남긴 캐시를 늦은 것이 지우지 않는다"""
        n = 8
        for turn in range(40):
            prefix = "%s/p%d" % (self.d, turn)
            cache = prefix + "/drive_c/users/root/AppData/Local/fex-emu/DiskCache"
            os.makedirs(cache)
            with open(cache + "/old", "w") as f:
                f.write("다른 판의 FEX 가 남긴 것")
            gate, lost = threading.Barrier(n), []

            def go(i):
                gate.wait()
                try:
                    wrapper.fex_cache(prefix)
                    os.makedirs(cache, exist_ok=True)   # 감싸개가 프로그램이 되어 캐시를 남긴다
                    with open("%s/%d" % (cache, i), "w"):
                        pass
                except OSError as e:
                    lost.append(e)
            ts = [threading.Thread(target=go, args=(i,)) for i in range(n)]
            for t in ts:
                t.start()
            for t in ts:
                t.join()
            self.assertEqual([], lost)
            self.assertEqual([str(i) for i in range(n)], sorted(os.listdir(cache)))

    def test_environment(self):
        """Pocketop 의 설정을 입히되 사람이 준 값은 그대로. X11 로는 그리지 않는다"""
        self.wine("notepad")
        env = self.calls()[-1]["env"]
        self.assertEqual(("-all", "mscoree,mshtml=", "1", "0", "KDE", None, "1", "1"),
                         tuple(env[k] for k in ("WINEDEBUG", "WINEDLLOVERRIDES", "FEX_DISKCACHE", "FEX_DISKCACHEANONCACHING",
                                                "XDG_CURRENT_DESKTOP", "DISPLAY", "MIMALLOC_DISABLE_REDIRECT", "WINEQT_D3D_NO_VBLANK_THREAD")))
        self.assertEqual(self.prefix + "/fex-emu/", env["FEX_APP_CONFIG_LOCATION"])
        self.assertIsNone(env["XKB_CONFIG_ROOT"], "한글 배열 목록이 없으면 넣지 않는다")
        os.makedirs(self.d + "/hangul")
        self.wine("notepad", WINEDEBUG="+seh", FEX_DISKCACHE="0", XDG_CURRENT_DESKTOP="X", MIMALLOC_DISABLE_REDIRECT="0", WINEQT_D3D_NO_VBLANK_THREAD="0")
        env = self.calls()[-1]["env"]
        self.assertEqual(("+seh", "0", "X", self.d + "/hangul", "0", "0"),
                         tuple(env[k] for k in ("WINEDEBUG", "FEX_DISKCACHE", "XDG_CURRENT_DESKTOP", "XKB_CONFIG_ROOT", "MIMALLOC_DISABLE_REDIRECT",
                                                "WINEQT_D3D_NO_VBLANK_THREAD")))

    def drawing(self, **more):
        self.wine("notepad", **more)
        env = self.calls()[-1]["env"]
        return tuple(env[k] for k in ("LIBGL_ALWAYS_SOFTWARE", "GALLIUM_DRIVER", "MESA_LOADER_DRIVER_OVERRIDE"))

    def cpu(self, features):
        with open(self.d + "/cpuinfo", "w") as f:
            f.write("processor\t: 0\nFeatures\t: " + features + "\nCPU part\t: 0xd80\n\n")

    def test_drawing_is_gpu_by_default_and_never_the_llvmpipe_that_dies_without_sve(self):
        """그리기는 GPU(zink)가 기본. CPU 로 그릴 때 llvmpipe 는 커널이 SVE 를 열어 줄 때만, 아니면 softpipe (12-20 S24U: llvmpipe 가 SIGILL)"""
        self.assertEqual((None, "zink", "zink"), self.drawing(), "폰 터미널에서 불러도 zink")
        self.assertEqual((None, "zink", "zink"), self.drawing(POCKETOP_WINE_GPU="1"), "예전의 GPU 켜기도 같다")
        self.cpu("fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp")
        self.assertEqual(("1", "softpipe", None), self.drawing(POCKETOP_WINE_GPU="0", MESA_LOADER_DRIVER_OVERRIDE="zink"))
        self.assertEqual("/dev/null", self.calls()[-1]["env"]["VK_ICD_FILENAMES"], "CPU 로 그릴 때는 Vulkan 도 쓰지 않는다")
        self.cpu("fp asimd sve sve2 svebf16")
        self.assertEqual(("1", "llvmpipe", None), self.drawing(POCKETOP_WINE_GPU="0"))
        self.cpu("fp asimd sveaes")
        self.assertEqual(("1", "softpipe", None), self.drawing(POCKETOP_WINE_GPU="0"), "이름이 sve 로 시작하는 다른 기능은 아니다")

    def test_drawing_keeps_what_the_session_chose_but_not_a_dying_llvmpipe(self):
        """데스크탑이 준 값(zink·안전 모드)은 따르되, 안전 모드의 llvmpipe 는 SVE 를 못 쓰면 softpipe 로. 사람이 고른 드라이버는 그대로"""
        self.assertEqual(("1", "softpipe", None), self.drawing(LIBGL_ALWAYS_SOFTWARE="1", GALLIUM_DRIVER="llvmpipe"), "안전 모드")
        self.cpu("fp asimd sve")
        self.assertEqual(("1", "llvmpipe", None), self.drawing(LIBGL_ALWAYS_SOFTWARE="1", GALLIUM_DRIVER="llvmpipe"))
        self.assertEqual((None, "freedreno", "zink"), self.drawing(GALLIUM_DRIVER="freedreno"))

    def test_zink_runs_without_renderpass_tracking_unless_told(self):
        """zink 로 그리면 렌더 패스 추적을 끈다 (F-191). 폰 터미널에서 불러도 같고, 사람이나 데스크탑이 준 값은 그대로, CPU 로 그릴 때는 주지 않는다"""
        for want, more in (("norp", {}), ("rp", {"ZINK_DEBUG": "rp"}), (None, {"LIBGL_ALWAYS_SOFTWARE": "1"})):
            self.drawing(**more)
            self.assertEqual(want, self.calls()[-1]["env"]["ZINK_DEBUG"], more)

    def test_cache_only_with_the_official_fex(self):
        """번역 캐시는 공식 FEX 일 때만 건다: Hangover 에 든 FEX(받지 못했을 때)나 표시가 없으면 걸지 않는다"""
        for mark in ("hangover 11.16~resolute+pocketop1\n", None):
            if mark:
                with open(self.d + "/wine-fex", "w") as f:
                    f.write(mark)
            else:
                os.unlink(self.d + "/wine-fex")
            self.wine("notepad")
            env = self.calls()[-1]["env"]
            self.assertEqual((None, None), (env["FEX_DISKCACHE"], env["FEX_DISKCACHEANONCACHING"]), mark)

    def test_opening_before_preparing(self):
        """'여는 중' 은 폴더를 맞추기 전에 맡긴다: 처음 준비(폰에서 1분쯤)가 가장 길다. 도우미는 맞춘 뒤"""
        order = []
        saved = {n: getattr(wrapper, n) for n in ("spawn", "prepare", "fex_cache", "environment")}
        self.addCleanup(lambda: [setattr(wrapper, n, f) for n, f in saved.items()])
        os.makedirs(self.d + "/opening")
        wrapper.OPENING = self.d + "/opening"
        self.addCleanup(setattr, wrapper, "OPENING", "/run/pocketop/wine-opening")
        wrapper.environment = lambda prefix: {"WAYLAND_DISPLAY": "wayland-0", "DBUS_SESSION_BUS_ADDRESS": "unix:path=/nowhere", "WINEPREFIX": prefix}
        wrapper.spawn = lambda env, *argv, **_: order.append(os.path.basename(argv[0]))
        wrapper.prepare = lambda prefix, env: order.append("prepare")
        wrapper.fex_cache = lambda prefix: order.append("fex_cache")
        old = os.execve
        self.addCleanup(setattr, os, "execve", old)
        os.execve = lambda *a: order.append("exec")
        os.makedirs(self.prefix)
        old_prefix = os.environ.get("WINEPREFIX")
        os.environ["WINEPREFIX"] = self.prefix
        self.addCleanup(lambda: os.environ.pop("WINEPREFIX") if old_prefix is None else os.environ.update(WINEPREFIX=old_prefix))
        with open(os.devnull) as null:
            stdin, sys.stdin = sys.stdin, null
            try:
                wrapper.main(["/srv/u/setup.exe"])
            finally:
                sys.stdin = stdin
        self.assertEqual(["opening.py", "prepare", "fex_cache", "tray.py", "exec"], order)

    def running(self, *args):
        """도는 프로세스 (인자는 그 명령줄에 남는다). 새 프로그램이 뜬 뒤에 돌려준다: Popen 은 exec 가 시작되면 돌아오는데,
        커널은 그 뒤에야 새 명령줄을 붙이므로 그 사이 /proc/<번호>/cmdline 은 비었거나 부모의 것이다 (CI 에서 가끔 실패했다. 12-20 에 이 서버에서 Popen 바로 뒤에 읽어 2000 번 중 57~1194 번 재현)"""
        p = subprocess.Popen([sys.executable, "-c", "import sys, time; print('뜸', flush=True); time.sleep(30)", *args],
                             stdout=subprocess.PIPE, text=True)
        self.addCleanup(p.wait)
        self.addCleanup(p.kill)
        self.addCleanup(p.stdout.close)
        self.assertEqual("뜸\n", p.stdout.readline())
        return p

    def test_tray_number(self):
        """도우미의 번호는 그 폴더의 tray.py 일 때만 믿는다: 빈 파일·0·다른 프로세스의 번호에는 신호를 보내지 않는다 (0 이면 kill 이 제 묶음 전부에 보낸다)"""
        os.makedirs(self.prefix)
        number = self.prefix + "/.pocketop-tray.pid"
        self.assertIsNone(wrapper.tray_pid(self.prefix), "번호 파일이 없다")
        for text in ("", "0\n", "-1\n", "x\n"):
            with open(number, "w") as f:
                f.write(text)
            self.assertIsNone(wrapper.tray_pid(self.prefix), repr(text))
        other = self.running()
        with open(number, "w") as f:
            f.write("%d\n" % other.pid)
        self.assertIsNone(wrapper.tray_pid(self.prefix), "번호를 다시 받은 다른 프로세스")
        tray = self.running(os.path.join(wrapper.HERE, "tray.py"), self.prefix)
        with open(number, "w") as f:
            f.write("%d\n" % tray.pid)
        self.assertEqual(tray.pid, wrapper.tray_pid(self.prefix))

    def test_busy_tray_with_empty_number_signals_nobody(self):
        """도우미가 잠금을 쥐고 끝나는 중(번호를 거둔 뒤)이면 감싸개는 아무에게도 신호를 보내지 않는다"""
        import fcntl
        self.wine("notepad")
        lock = open(self.prefix + "/.pocketop-tray", "a+")
        self.addCleanup(lock.close)
        fcntl.flock(lock, fcntl.LOCK_EX)
        with open(self.prefix + "/.pocketop-tray.pid", "w") as f:
            f.write("")
        other = self.running()
        for text in ("", "%d\n" % other.pid):
            with open(self.prefix + "/.pocketop-tray.pid", "w") as f:
                f.write(text)
            r = subprocess.run([WINE + "/wine", "notepad"], env=dict(self.env, WAYLAND_DISPLAY="wayland-0", DBUS_SESSION_BUS_ADDRESS="unix:path=/nowhere"),
                               stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=60, start_new_session=True)
            self.assertEqual(0, r.returncode, (text, r.stderr))
        self.assertIsNone(other.poll(), "다른 프로세스는 살아 있다")

    def test_other_prefix(self):
        """WINEPREFIX 를 주면 그 폴더를 맞춘다 (~/.wine 은 만들지 않는다)"""
        other = self.d + "/house/other"
        self.assertEqual(0, self.wine("notepad", WINEPREFIX=other).returncode)
        self.assertTrue(os.path.exists(other + "/.pocketop-wine"))
        self.assertFalse(os.path.exists(self.prefix))

    def test_version_does_not_prepare(self):
        self.assertEqual(0, self.wine("--version").returncode)
        self.assertEqual([["--version"]], [c["args"] for c in self.calls()])
        self.assertFalse(os.path.exists(self.prefix))

    def test_not_installed(self):
        os.unlink(self.d + "/share/wine.inf")
        r = self.wine("notepad")
        self.assertEqual(1, r.returncode)
        self.assertIn("Windows program setup", r.stderr)

    def test_no_helpers_outside_the_desktop(self):
        """데스크탑이 아닌 곳(폰 터미널·ssh)에서는 도우미도 '여는 중' 도 띄우지 않는다"""
        os.makedirs(self.d + "/opening")
        self.wine("notepad")
        self.assertFalse(os.path.exists(self.prefix + "/.pocketop-tray.log"))
        self.assertEqual([], os.listdir(self.d + "/opening"))

    def test_fex_cache(self):
        """x86 번역 캐시는 FEX 의 판이 그대로면 남기고, 바뀌거나 너무 커지면 비운다"""
        cache = self.prefix + "/drive_c/users/root/AppData/Local/fex-emu/DiskCache"
        os.makedirs(cache)
        with open(cache + "/x", "w") as f:
            f.write("code")
        old = (wrapper.BUILTIN, wrapper.FEX_CACHE_MAX)
        self.addCleanup(setattr, wrapper, "BUILTIN", old[0])
        self.addCleanup(setattr, wrapper, "FEX_CACHE_MAX", old[1])
        wrapper.BUILTIN = self.d + "/lib"
        wrapper.fex_cache(self.prefix)
        self.assertFalse(os.path.exists(cache), "표시가 없으면(전의 FEX 가 남긴 것) 비운다")
        os.makedirs(cache)
        with open(cache + "/x", "w") as f:
            f.write("code")
        wrapper.fex_cache(self.prefix)
        self.assertTrue(os.path.exists(cache + "/x"), "같은 판이면 남긴다")
        os.utime(self.d + "/lib/aarch64-windows/libwow64fex.dll", (1, 1))
        wrapper.fex_cache(self.prefix)
        self.assertFalse(os.path.exists(cache), "판이 바뀌면 비운다")
        os.makedirs(cache)
        with open(cache + "/x", "w") as f:
            f.write("code")
        wrapper.FEX_CACHE_MAX = 3
        wrapper.fex_cache(self.prefix)
        self.assertFalse(os.path.exists(cache), "너무 크면 비운다")

    def test_launched(self):
        """띄우는 것의 보일 이름과, 이 프로세스가 그 프로그램이 되나"""
        cases = {("notepad",): ("notepad", True), ("C:\\Program Files\\Example\\Example.exe", "/x"): ("Example", True),
                 ("/srv/u/setup.exe",): ("setup", True), ("start", "/unix", "/srv/u/Example Setup.msi"): ("Example Setup", False),
                 ("C:\\windows\\command\\start.exe", "/Unix", "/p/Example.lnk"): ("Example", False),
                 ("start", "/d", "C:\\x", "/min", "y.exe"): ("y", False), ("app.lnk",): ("app", False),
                 ("--version",): None, ("start",): None, ("start", "/unix"): None}
        for args, want in cases.items():
            self.assertEqual(want, wrapper.launched(args), args)


class Programs(unittest.TestCase):
    """programs.py: 폴더마다 도는 윈도우 프로그램을 /proc 에서 (프로그램 이름은 모른다)"""

    def test_find(self):
        d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, d)

        def proc(pid, cmdline, prefix, comm="x"):
            os.makedirs("%s/%d" % (d, pid))
            for name, data in (("cmdline", cmdline.encode() + b"\0"), ("environ", b"HOME=/root\0WINEPREFIX=" + prefix.encode() + b"\0"), ("comm", comm.encode() + b"\n")):
                with open("%s/%d/%s" % (d, pid, name), "wb") as f:
                    f.write(data)
        proc(10, "C:\\windows\\system32\\services.exe", "/root/.wine")
        proc(11, "C:\\Program Files\\Example\\Example.exe", "/root/.wine")
        proc(12, "C:\\windows\\system32\\explorer.exe", "/root/.wine")
        proc(13, "C:\\Other\\Other.EXE", "/root/other")
        proc(14, "/usr/bin/wineserver", "/root/.wine", comm="wineserver")
        proc(15, "/usr/bin/python3", "/root/.wine")
        os.makedirs(d + "/self")
        old = programs.PROC
        self.addCleanup(setattr, programs, "PROC", old)
        programs.PROC = d
        self.assertEqual([(11, "example.exe")], sorted(programs.programs("/root/.wine")))
        self.assertEqual([(10, "services.exe"), (11, "example.exe"), (12, "explorer.exe")], sorted(programs.processes("/root/.wine")))
        self.assertEqual([(13, "other.exe")], programs.programs("/root/other"))
        self.assertTrue(programs.server("/root/.wine"))
        self.assertFalse(programs.server("/root/other"))
        self.assertEqual([], programs.programs("/root/.win"), "폴더 이름의 앞부분만 같은 것은 아니다")


def deb(test, d, name, version="1.0", more="", install=True):
    """빈 패키지 하나를 만들어 (install 이면) dpkg 로 깐다. 시험이 끝나면 (남았으면) 지운다. 돌려주는 것은 .deb 의 경로"""
    tree = os.path.join(d, name)
    os.makedirs(tree + "/DEBIAN")
    with open(tree + "/DEBIAN/control", "w") as f:
        f.write("Package: %s\nVersion: %s\nArchitecture: all\nMaintainer: Test <test@example.com>\n%sDescription: test\n" % (name, version, more))
    subprocess.run(["dpkg-deb", "--root-owner-group", "--build", tree, tree + ".deb"], check=True, stdout=subprocess.DEVNULL)
    if install:
        subprocess.run(["dpkg", "-i", tree + ".deb"], check=True, stdout=subprocess.DEVNULL)
    test.addCleanup(subprocess.run, ["dpkg", "--purge", name], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return tree + ".deb"


# curl 의 흉내: 주소마다 FAKE_NET/<주소의 / 를 _ 로> 파일을 준다. 없으면 GitHub·Launchpad 의 404 처럼 22 로 끝난다. 물은 주소는 FAKE_NET/asked 에
FAKE_CURL = r"""#!/usr/bin/python3
import os, shutil, sys
a = sys.argv[1:]
net, url, out = os.environ["FAKE_NET"], a[-1], a[a.index("-o") + 1]
with open(os.path.join(net, "asked"), "a") as f:
    f.write(url + "\n")
src = os.path.join(net, url.replace("/", "_"))
if not os.path.exists(src):
    sys.exit(22)
shutil.copy(src, out)
"""
LAUNCHPAD = "https://launchpad.net/~fex-emu/+archive/ubuntu/fex/+files/fex-emu-wine_2612.1-1~r_arm64.deb"
POOL = "https://ppa.launchpadcontent.net/fex-emu/fex/ubuntu/pool/main/f/fex-emu-wine/fex-emu-wine_2612.1-1~r_arm64.deb"


def status(name):
    return subprocess.run(["dpkg-query", "-W", "-f", "${db:Status-Status}", name], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True).stdout


class Switch(unittest.TestCase):
    """앱이 데스크탑과 함께·Windows 프로그램 준비로 부르는 pocketop-wine-install 과 데스크탑을 지울 때의 pocketop-wine-remove. Hangover 를 받는 길은 손으로 본다 (wine-raise-test.sh)"""

    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d)
        # 앱이 돌리는 것처럼 POCKETOP_LANG 을 준다: 출력이 폰 화면의 설치 칸에 보여 앱의 언어를 따른다 (결정 128)
        self.env = dict(os.environ, LANG="ko_KR.UTF-8", POCKETOP_LANG="ko", POCKETOP_STATE=self.d + "/state", POCKETOP_WINE_HOME=WINE,
                        POCKETOP_WINE_LINK=self.d + "/bin/wine", POCKETOP_WINE_HANGUL=self.d + "/hangul")
        os.makedirs(self.d + "/state")
        os.makedirs(self.d + "/bin")

    def run_(self, script, *args, terminal=False):
        """terminal: 사람이 터미널에서 돌린 것처럼 POCKETOP_LANG 없이 (글은 영어만, 결정 128)"""
        env = {k: v for k, v in self.env.items() if not (terminal and k == "POCKETOP_LANG")}
        return subprocess.run([SBIN + "/" + script, *args], env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)

    def test_someone_elses_command(self):
        """명령의 자리에 남의 것(사람이 둔 같은 이름의 명령)이 있으면 아무것도 건드리지 않고 까닭을 말한다"""
        with open(self.env["POCKETOP_WINE_LINK"], "w") as f:
            f.write("#!/bin/sh\n# 사람이 둔 명령\n")
        r = self.run_("pocketop-wine-install")
        self.assertEqual(1, r.returncode, r.stdout)
        self.assertIn("치운 뒤 다시 시도하십시오", r.stdout)
        self.assertEqual([], os.listdir(self.d + "/state"), "아무것도 적지 않았다")
        with open(self.env["POCKETOP_WINE_LINK"]) as f:
            self.assertIn("사람이 둔 명령", f.read())

    def test_off_removes_what_on_added(self):
        """끄면 감싸개·표시·Hangover·FEX·켤 때 들어온 패키지가 가고, 윈도우 폴더(그 안의 데이터)와 전부터 있던 패키지는 남는다"""
        deb(self, self.d, "hangover-wine")
        deb(self, self.d, "fex-emu-wine", "2612.1-1~r")
        deb(self, self.d, "pkt-wine-dep")
        deb(self, self.d, "pkt-wine-had")
        subprocess.run(["apt-mark", "manual", "pkt-wine-dep", "pkt-wine-had"], check=True, stdout=subprocess.DEVNULL)
        os.symlink(WINE + "/wine", self.env["POCKETOP_WINE_LINK"])
        with open(self.d + "/state/wine-installed", "w") as f:
            f.write("11.16~resolute+pocketop1\n")
        with open(self.d + "/state/wine-packages", "w") as f:
            f.write("pkt-wine-dep\n")
        with open(self.d + "/state/wine-fex", "w") as f:
            f.write("fex-emu-wine 2612.1-1~r\n")
        os.makedirs(self.d + "/hangul/rules")
        prefix = self.d + "/house/.wine/drive_c"
        os.makedirs(prefix)
        r = self.run_("pocketop-wine-remove")
        self.assertEqual(0, r.returncode, r.stdout)
        self.assertIn("== 끝: Wine을 껐어요", r.stdout)
        self.assertFalse(os.path.lexists(self.env["POCKETOP_WINE_LINK"]))
        self.assertEqual([], os.listdir(self.d + "/state"))
        self.assertFalse(os.path.exists(self.d + "/hangul"))
        self.assertEqual(("not-installed", "not-installed", "not-installed", "installed"),
                         tuple(status(n) or "not-installed" for n in ("hangover-wine", "fex-emu-wine", "pkt-wine-dep", "pkt-wine-had")))
        self.assertTrue(os.path.isdir(prefix), "윈도우 프로그램의 폴더는 그대로")
        self.assertEqual(0, self.run_("pocketop-wine-remove").returncode, "다시 돌려도 된다")

    def test_finish_needs_wine_on(self):
        """--finish (앱이 뜰 때 새 판의 몫을 마저 깔기): Wine 이 꺼져 있으면 아무것도 하지 않고 3"""
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(3, r.returncode, r.stdout)
        self.assertIn("Wine이 꺼져 있어", r.stdout)
        self.assertEqual([], os.listdir(self.d + "/state"))
        self.assertFalse(os.path.lexists(self.env["POCKETOP_WINE_LINK"]))

    def test_finish_never_downloads_hangover(self):
        """--finish: 깔린 Hangover 의 판이 다르면 (다시 받아야 하면) 받지 않고 3. 켜짐 표시는 그대로"""
        deb(self, self.d, "hangover-wine", "1.0")
        with open(self.d + "/state/wine-installed", "w") as f:
            f.write("1.0\n")
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(3, r.returncode, r.stdout)
        self.assertIn("Hangover의 판이 달라", r.stdout)
        self.assertNotIn("받기", r.stdout)
        self.assertTrue(os.path.exists(self.d + "/state/wine-installed"), "켜짐 표시를 지우지 않는다")
        self.assertFalse(os.path.lexists(self.env["POCKETOP_WINE_LINK"]))

    def old_phone(self):
        """앞 판에서 Wine 을 켠 폰: Hangover 11.16 과 그 안의 FEX 가 깔렸고 감싸개가 없다. --finish 를 망 없이 돌릴 준비 (흉내 curl, 깔린 패키지만)"""
        deb(self, self.d, "hangover-wine", "11.16~resolute+pocketop1")
        for p in ("hangover-libarm64ecfex", "hangover-libwow64fex"):
            deb(self, self.d, p, "11.16~resolute+pocketop1")
        deb(self, self.d, "pkt-wine-dep")
        with open(self.d + "/state/wine-installed", "w") as f:
            f.write("11.16~resolute+pocketop1\n")
        with open(self.d + "/state/wine-packages", "w") as f:
            f.write("")
        net, fake = self.d + "/net", self.d + "/fakebin"
        os.makedirs(net)
        os.makedirs(fake)
        with open(fake + "/curl", "w") as f:
            f.write(FAKE_CURL)
        os.chmod(fake + "/curl", 0o755)
        evdev = "/usr/share/X11/xkb/rules/evdev.xml"   # 한글 배열 목록의 재료 (xkb-data). 시험용 우분투에는 없다
        if not os.path.exists(evdev):
            os.makedirs(os.path.dirname(evdev), exist_ok=True)
            with open(evdev, "w") as f:
                f.write("<xkbConfigRegistry><layoutList><layout><configItem><name>us</name><description>English (US)</description></configItem>"
                        "</layout></layoutList></xkbConfigRegistry>\n")
            self.addCleanup(os.unlink, evdev)
        fex = deb(self, self.d, "fex-emu-wine", "2612.1-1~r", "Conflicts: hangover-libarm64ecfex, hangover-libwow64fex\n", install=False)
        with open(fex, "rb") as f:
            sha = hashlib.sha256(f.read()).hexdigest()
        self.env.update(PATH=fake + ":" + os.environ["PATH"], FAKE_NET=net, POCKETOP_WINE_APT="pkt-wine-dep", POCKETOP_WINE_FEX_SHA=sha)
        return net, fex

    def asked(self):
        try:
            with open(self.d + "/net/asked") as f:
                return f.read().split()
        except FileNotFoundError:
            return []

    def test_finish_swaps_hangover_fex(self):
        """앞 판의 폰에서 --finish: Hangover 를 다시 받지 않고, PPA 에서 FEX 를 받아 Hangover 의 FEX 와 맞바꾼다 (우리 Release 는 묻지 않는다)"""
        net, fex = self.old_phone()
        shutil.copy(fex, net + "/" + LAUNCHPAD.replace("/", "_"))
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(0, r.returncode, r.stdout)
        self.assertEqual([LAUNCHPAD], self.asked(), "Launchpad 가 첫째 (우리 Release 에는 올리지 않는다)")
        self.assertNotIn("Hangover " + "11.16 받기", r.stdout)
        self.assertEqual(("installed", "not-installed", "not-installed"),
                         tuple(status(n) or "not-installed" for n in ("fex-emu-wine", "hangover-libarm64ecfex", "hangover-libwow64fex")))
        self.assertEqual(WINE + "/wine", os.readlink(self.env["POCKETOP_WINE_LINK"]))
        with open(self.d + "/state/wine-fex") as f:
            self.assertEqual("fex-emu-wine 2612.1-1~r\n", f.read())
        self.assertIn("x86 번역기: 공식 FEX 2612.1-1~r (번역 캐시 씀)", r.stdout)
        self.assertTrue(os.path.exists(self.d + "/state/wine-installed"))
        r = self.run_("pocketop-wine-install", "--status", terminal=True)
        self.assertEqual("Wine: on (Hangover 11.16~resolute+pocketop1)\nx86 translator: official FEX 2612.1-1~r (translation cache on)\n", r.stdout)

    def test_finish_on_a_phone_where_the_extension_installed_wine(self):
        """0.5.5 의 확장(wine·kakaotalk)이 Hangover 를 깐 폰 (12-20 S24U): 앱의 켜짐 표시도 감싸개도 없다.
        --finish 가 마저 깔고 앱의 표시를 적는다"""
        net, fex = self.old_phone()
        os.unlink(self.d + "/state/wine-installed")
        os.unlink(self.d + "/state/wine-packages")
        shutil.copy(fex, net + "/" + LAUNCHPAD.replace("/", "_"))
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(0, r.returncode, r.stdout)
        self.assertEqual(WINE + "/wine", os.readlink(self.env["POCKETOP_WINE_LINK"]))
        with open(self.d + "/state/wine-installed") as f:
            self.assertEqual("11.16~resolute+pocketop1\n", f.read())
        self.assertTrue(os.path.exists(self.d + "/state/wine-packages"), "끌 때 지울 것을 적는다")

    def archive(self, *names):
        """우분투 저장소의 흉내: 그 이름의 빈 패키지만 있다. FAKE_NET/offline 이 있으면 apt-get update 가 실패한다 (망이 끊김)"""
        repo, net = self.d + "/archive", self.env["FAKE_NET"]
        os.makedirs(repo + "/lists/partial")
        with open(repo + "/Packages", "w") as index:
            for n in names:
                path = shutil.move(deb(self, self.d, n, install=False), repo)
                with open(path, "rb") as f:
                    data = f.read()
                control = subprocess.run(["dpkg-deb", "-f", path], stdout=subprocess.PIPE, text=True, check=True).stdout
                index.write("%sFilename: ./%s.deb\nSize: %d\nSHA256: %s\n\n" % (control, n, len(data), hashlib.sha256(data).hexdigest()))
        with open(repo + "/sources.list", "w") as f:
            f.write("deb [trusted=yes] file:%s ./\n" % repo)
        with open(repo + "/apt.conf", "w") as f:
            f.write('Dir::Etc::sourcelist "%s/sources.list";\nDir::Etc::sourceparts "-";\nDir::State::lists "%s/lists";\n' % (repo, repo))
        fake = self.d + "/fakebin/apt-get"
        with open(fake, "w") as f:
            f.write('#!/bin/sh\n[ "$1" != update ] || [ ! -e "$FAKE_NET/offline" ] || exit 100\nexec /usr/bin/apt-get "$@"\n')
        os.chmod(fake, 0o755)
        self.env.update(APT_CONFIG=repo + "/apt.conf", POCKETOP_WINE_APT=" ".join(["pkt-wine-dep", *names]))
        return net + "/offline"

    def test_finish_with_a_missing_package_fails_and_goes_on_later(self):
        """망이 끊겨 필요한 패키지를 깔지 못했으면 준비됐다고 하지 않는다: 빠진 이름을 말하고 1 로 끝나며, 감싸개·번역기 표시가 없어 앱이 다시 한다.
        망이 돌아온 뒤 다시 돌리면 이어서 끝나고, 다 깔려 있으면 망이 없어도 된다"""
        net, fex = self.old_phone()
        shutil.copy(fex, net + "/" + LAUNCHPAD.replace("/", "_"))
        offline = self.archive("pkt-wine-late")
        with open(offline, "w"):
            pass
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(1, r.returncode, r.stdout)   # 3 이면 앱이 이 판에서 다시 하지 않는다
        self.assertIn("설치하지 못한 패키지: pkt-wine-late.", r.stdout)
        self.assertNotIn("Windows 프로그램 준비됨", r.stdout)
        self.assertFalse(os.path.lexists(self.env["POCKETOP_WINE_LINK"]))
        self.assertEqual(["wine-installed", "wine-packages"], sorted(os.listdir(self.d + "/state")), "전부터 있던 켜짐 표시만 남는다")
        os.unlink(offline)
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(0, r.returncode, r.stdout)
        self.assertEqual(("installed", "installed"), (status("pkt-wine-late"), status("fex-emu-wine")))
        self.assertEqual([LAUNCHPAD], self.asked(), "앞서 깐 FEX 는 다시 받지 않는다")
        self.assertTrue(os.path.islink(self.env["POCKETOP_WINE_LINK"]))
        with open(offline, "w"):
            pass
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(0, r.returncode, r.stdout)

    def test_install_with_missing_packages_leaves_no_mark(self):
        """처음부터 깔 때도 같다: 우분투 패키지나 번역기가 빠졌으면 켜짐 표시를 남기지 않는다"""
        self.old_phone()
        with open(self.archive("pkt-wine-late"), "w"):
            pass
        subprocess.run(["dpkg", "--purge", "hangover-libwow64fex"], check=True, stdout=subprocess.DEVNULL)
        r = self.run_("pocketop-wine-install")
        self.assertEqual(1, r.returncode, r.stdout)
        self.assertIn("설치하지 못한 패키지: hangover-libwow64fex pkt-wine-late.", r.stdout)
        self.assertEqual(["wine-packages"], os.listdir(self.d + "/state"))
        self.assertFalse(os.path.lexists(self.env["POCKETOP_WINE_LINK"]))

    def test_finish_keeps_hangover_fex_when_fex_is_gone(self):
        """FEX 를 어디서도 받지 못하면(주소가 사라짐) 실패하지 않고 Hangover 의 FEX 로 둔다. 해시가 다른 것은 깔지 않는다"""
        net, fex = self.old_phone()
        with open(net + "/" + POOL.replace("/", "_"), "wb") as f:
            f.write(b"not the pinned deb")
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(0, r.returncode, r.stdout)
        self.assertEqual([LAUNCHPAD, POOL], self.asked())
        self.assertIn("확인된 파일과 달라 깔지 않고 Hangover에 든 FEX로 둡니다", r.stdout)
        self.assertEqual(("not-installed", "installed", "installed"),
                         tuple(status(n) or "not-installed" for n in ("fex-emu-wine", "hangover-libarm64ecfex", "hangover-libwow64fex")))
        with open(self.d + "/state/wine-fex") as f:
            self.assertEqual("hangover 11.16~resolute+pocketop1\n", f.read())
        self.assertTrue(os.path.islink(self.env["POCKETOP_WINE_LINK"]), "감싸개는 잇는다")
        os.unlink(net + "/" + POOL.replace("/", "_"))
        os.unlink(net + "/asked")
        r = self.run_("pocketop-wine-install", "--finish")
        self.assertEqual(0, r.returncode, r.stdout)
        self.assertIn("공식 FEX를 받을 수 없어 Hangover에 든 FEX로 둡니다", r.stdout)

    def test_status_when_off(self):
        r = self.run_("pocketop-wine-install", "--status", terminal=True)
        self.assertEqual((0, "Wine: off\nx86 translator: none\n"), (r.returncode, r.stdout))
        r = self.run_("pocketop-wine-install", "--status")
        self.assertEqual("Wine: 꺼짐\x1fWine: off\nx86 번역기: 없음\x1fx86 translator: none\n", r.stdout, "앱이 한국어로 돌리면 한 줄에 두 언어")
        self.assertEqual(2, self.run_("pocketop-wine-install", "--what").returncode)

    def test_off_leaves_someone_elses_command(self):
        with open(self.env["POCKETOP_WINE_LINK"], "w") as f:
            f.write("#!/bin/sh\n")
        self.assertEqual(0, self.run_("pocketop-wine-remove").returncode)
        self.assertTrue(os.path.isfile(self.env["POCKETOP_WINE_LINK"]))


if __name__ == "__main__":
    unittest.main()
