"""세션의 데몬을 진짜 KWin 과 Plasma 에서 시험한다. 앱 노릇을 하며 키는 7002 로, 글자와 클립보드는 7003 의 소켓으로 넣고 프로그램이 받은 것을 본다.
데스크탑이 떠 있는 가상 머신(vm/system/test 의 Machine)을 session(vm) 에 준다."""
import html
import json
import os
import queue
import struct
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.environ.get("SYSTEM_TEST") or os.path.join(HERE, "../../system/test"))
from machine import OPEN, Link  # noqa: E402

RUNTIME = "/run/user/1000"
KEYS = dict(zip("1234567890", range(2, 12))) | {c: 16 + i for i, c in enumerate("qwertyuiop")} | {c: 30 + i for i, c in enumerate("asdfghjkl")} \
    | {c: 44 + i for i, c in enumerate("zxcvbnm")} | {"ctrl": 29, "alt": 56, "shift": 42, "enter": 28, "space": 57, "esc": 1, "f1": 59, "end": 107, "tab": 15, ".": 52}
SLOW = float(os.environ.get("SLOW", "1"))
# 누름이 KWin 을 지난 뒤 글자를 넣기까지: gui/InputOrder.GAP_MS. 에뮬레이션의 Kate 는 키 하나를 받는 데 더 걸려 크게 준다
GAP = float(os.environ.get("GAP", 0.03 * SLOW))
results = []


def check(name, ok, detail=""):
    results.append(bool(ok))
    print(f"{'ok  ' if ok else 'FAIL'} {name}{'' if ok and not detail else ': ' + str(detail)}", flush=True)
    return ok


def info(name, detail):
    print(f"     {name}: {detail}", flush=True)


def until(what, seconds):
    """what 이 참인 값을 낼 때까지. 한도를 넘으면 마지막 값"""
    end = time.time() + seconds * SLOW
    while not (got := what()) and time.time() < end:
        time.sleep(0.5)
    return got


class Keyboard:
    """gui/GuestInput 노릇"""

    pressed = False   # 누른 뒤 아직 글자를 보내지 않았다

    def __init__(self, vm):
        self.link = Link(vm.cid, 7002)
        self.link.exactly(12)

    def send(self, name, down):
        self.link.s.sendall(struct.pack("<BBHii", 1, 0, KEYS[name], down, 0) + bytes(12))
        self.pressed |= bool(down)

    def press(self, *names):
        for n in names:
            self.send(n, 1)
        for n in reversed(names):
            self.send(n, 0)

    def settle(self):
        """앞의 누름을 게스트의 커널이 받을 때까지"""
        ping = struct.pack("<BBHii", 8, 0, 0, 1, 0)
        self.link.s.sendall(ping)
        while self.link.exactly(12) != ping:
            pass

    def click(self, x, y):
        """화면의 비율 0..1 로"""
        for op, code, a, b in ((2, 0, int(x * 65535), int(y * 65535)), (3, 0x110, 1, 0), (3, 0x110, 0, 0)):
            self.link.s.sendall(struct.pack("<BBHii", op, 0, code, a, b) + bytes(12))
            time.sleep(0.2)


def socket_of(vm, name):
    link = Link(vm.cid, OPEN, 600)
    link.say(open="socket", path=f"{RUNTIME}/{name}")
    answer = link.line()
    if not answer["ok"]:
        link.close()
        raise OSError(answer)
    return link


def attach(vm, name, seconds=120):
    """데몬이 소켓을 열 때까지 다시 건다"""
    end = time.time() + seconds * SLOW
    while True:
        try:
            return socket_of(vm, name)
        except OSError:
            if time.time() > end:
                raise
            time.sleep(1)


class Ime:
    """gui/InputOrder 와 gui/DesktopMarks 노릇. marks 는 메인이 읽는 표시"""

    def __init__(self, vm, keys):
        self.keys = keys
        self.link, self.marks, self.answers = attach(vm, "pocketop-ime.sock"), {"a": "", "m": ""}, queue.Queue()
        self.link.s.sendall(b"W\n")
        threading.Thread(target=self.listen, daemon=True).start()

    def listen(self):
        try:
            while True:
                while b"\n" not in self.link.buf:
                    self.link.more()
                line, self.link.buf = self.link.buf.split(b"\n", 1)
                if line == b"k":
                    self.answers.put(time.time())
                else:
                    self.marks[chr(line[0])] = line[1:].decode()
        except (OSError, EOFError):
            self.marks = {"a": "", "m": ""}

    def say(self, line):
        if self.keys.pressed:
            self.keys.pressed = False
            self.keys.settle()
            self.commit("")
            time.sleep(GAP)
        self.link.s.sendall(line.encode() + b"\n")

    def commit(self, text):
        """KWin 이 처리했다는 답까지 걸린 초"""
        began = time.time()
        self.say("C" + text)
        return self.answers.get(timeout=30 * SLOW) - began

    def word(self, *syllables, jamo=0.03):
        """한글 한 낱말. input/HangulInput 과 같은 차례다: 다음 글자의 첫 자모에서 앞 글자를 완성하고, 낱말이 끝나면 조합을 비운다.
        syllables 는 글자마다 조합의 걸음 ("ㅎ 하 한"). 답이 오기까지 걸린 초들을 돌려준다"""
        took, last = [], ""
        for steps in syllables:
            for i, step in enumerate(steps.split()):
                if i == 0 and last:
                    took.append(self.commit(last))
                self.say("P" + step)
                last = step
                time.sleep(jamo * SLOW)
        took.append(self.commit(last))
        self.say("P")
        return took


class Clip:
    """gui/DesktopClip 노릇"""

    def __init__(self, vm):
        self.link, self.got = attach(vm, "pocketop-clip.sock"), queue.Queue()
        self.run = self.line()
        threading.Thread(target=self.listen, daemon=True).start()

    def line(self):
        while b"\n" not in self.link.buf:
            self.link.more()
        line, self.link.buf = self.link.buf.split(b"\n", 1)
        return line.decode()

    def listen(self):
        try:
            while True:
                kind, size = self.line().split(" ")
                self.got.put((kind, self.link.exactly(int(size))))
        except (OSError, EOFError):
            pass

    def put(self, kind, data):
        self.link.s.sendall(f"{kind} {len(data)}\n".encode() + data)

    def next(self, seconds=20):
        try:
            return self.got.get(timeout=seconds * SLOW)
        except queue.Empty:
            return None


def program(vm, name, *argv):
    """데스크탑의 프로그램을 띄운다"""
    vm.sh(f"systemctl --user stop t-{name}; systemctl --user reset-failed t-{name}; systemd-run --user --quiet --unit=t-{name} {' '.join(argv)}", user="ubuntu")


def file(vm, path):
    return vm.sh(f"cat {path} 2> /dev/null", user="ubuntu")[1]


def field(ime, before=""):
    """앞의 것과 다른 입력란이 생길 때까지"""
    return until(lambda: ime.marks["a"] not in ("", before) and ime.marks["a"], 180)


HINT = "x-kde-passwordManagerHint"
# 데스크탑의 다른 프로그램 노릇: 데몬의 KWin 쪽 코드를 빌려 선택을 읽고 낸다
DESK = '''
import importlib.machinery, importlib.util, sys, time
load = importlib.machinery.SourceFileLoader("clip", "/run/pocketop/bin/pocketop-clip")
clip = importlib.util.module_from_spec(importlib.util.spec_from_loader("clip", load)); load.exec_module(clip)
what = sys.argv[1]
d = clip.Desktop("%s/wayland-0", lambda mimes: None)
if what == "read":
    mime = sys.argv[2]
    sys.stdout.buffer.write(d.read(mime) if d.selection and mime in d.offers[d.selection] else b"none")
else:
    clip.TEXTS, clip.MARK = tuple(sys.argv[2:]), "x-test/none"
    d.put(clip.Copied(open("/tmp/desk", "rb").read()))
    d.roundtrip()
    while True: d.pump()
''' % RUNTIME


def desk_copy(vm, data, *mimes):
    """mimes 는 셸을 지난다: ; 가 든 이름은 쓰지 않는다"""
    vm.sh(f"python3 -c \"open('/tmp/desk','wb').write(bytes.fromhex('{data.hex()}'))\"", user="ubuntu")
    program(vm, "copy", "python3", "/tmp/desk.py", "copy", *mimes)


def desk_read(vm, mime="text/plain;charset=utf-8"):
    return vm.sh(f"python3 /tmp/desk.py read '{mime}'", user="ubuntu")[1]


def klipper(vm, text):
    """Klipper 가 이 글을 기록했나"""
    return vm.sh(f"grep -rqF '{text}' ~/.local/share/klipper", user="ubuntu")[0] == 0


def save(vm, keys, path):
    """Kate 가 적을 때까지"""
    vm.sh(f"stat -c %Y.%i {path} > /tmp/before", user="ubuntu")
    keys.press("ctrl", "s")
    until(lambda: vm.sh(f"[ \"$(stat -c %Y.%i {path})\" != \"$(cat /tmp/before)\" ]", user="ubuntu")[0] == 0, 30)
    return file(vm, path)


def mixed(keys, ime):
    """조합하는 사이에 다른 키의 누름과 뗌이 섞인다. 바라는 글은 MIXED"""
    # 겹자음: 조합 중에 Shift 를 누르고 뗀다
    ime.say("Pㅇ")
    ime.say("P이")
    keys.send("shift", 1)
    ime.say("P있")
    keys.send("shift", 0)
    ime.commit("있")
    ime.say("P")
    keys.press(".")
    # 앞의 키를 늦게 뗀다
    keys.send("space", 1)
    ime.say("Pㄱ")
    keys.send("space", 0)
    ime.say("P가")
    ime.commit("가")
    ime.say("P")
    keys.press(".")
    # 수식키가 조합을 끝낸다
    ime.say("P이")
    keys.send("ctrl", 1)
    ime.commit("이")
    ime.say("P")
    keys.send("ctrl", 0)
    keys.press(".")


MIXED = "있. 가.이."


def stalled(vm, keys, ime):
    """입력기가 0.5초와 2초 멎는 사이에 틈 없이 친다. 바라는 글은 is_stalled"""
    for seconds in (0.5, 2):
        stop = threading.Thread(target=vm.sh, args=(f"pkill -STOP -x pocketop-ime; sleep {seconds}; pkill -CONT -x pocketop-ime",), kwargs={"user": "ubuntu"})
        stop.start()
        while stop.is_alive():
            ime.word("ㅎ 하 한", "ㄱ 그 글", jamo=0)
            keys.press("space")
        stop.join()
        ime.word("ㄲ 끄 끝", jamo=0)
        keys.press("space")


def is_stalled(text):
    """멎은 사이에 몇 낱말을 쳤는지는 판마다 다르다. 줄 끝의 빈칸은 Kate 가 저장하며 지운다"""
    parts = (text.rstrip() + " ").split("끝 ")
    return len(parts) == 3 and not parts[2] and all(p and not p.replace("한글 ", "") for p in parts[:2])


def kate(vm, ime):
    """빈 파일을 Kate 로 연다. 글자를 받을 때까지"""
    program(vm, "kate", "true")
    until(lambda: not ime.marks["a"], 10)
    vm.sh(": > ~/t.txt", user="ubuntu")
    program(vm, "kate", "kate", "-b", "/home/ubuntu/t.txt")
    ok = check("kate/has-a-field", field(ime), ime.marks)
    time.sleep(3 * SLOW)
    return ok


def hangul(vm, keys, ime):
    if not kate(vm, ime):
        return
    if vm.host:   # 가상 머신: 우리 유닛의 값이 정말 KWin 에 갔나 (F-193). 이미지에 Chrome 이 없어 겹치는 글자로는 보지 못한다
        names = vm.sh("tr '\\0' '\\n' < /proc/$(pidof -s kwin_wayland)/environ | grep KWIN_DEVICE_SKIPS")[1]
        check("hangul/kwin-skips-our-keyboard", names.endswith("=Pocketop keyboard"), names)
    took = ime.word("ㅎ 하 한", "ㄱ 그 글")
    keys.press("space")
    took += ime.word("ㅇ 아")
    keys.press("enter")
    keys.press("a")
    # 글자와 키를 사람보다 빨리 번갈아: 뒤따르는 키가 글자를 앞지르지 않아야 한다
    for c in "가나다라마바사아자차":
        took += ime.word(c, jamo=0)
        keys.press("b")
    got = save(vm, keys, "/home/ubuntu/t.txt")
    check("hangul/kate", got == "한글 아\na" + "b".join("가나다라마바사아자차") + "b", repr(got))
    info("답이 오기까지", f"가장 길게 {max(took) * 1000:.0f}ms (에뮬레이션)")
    # 조합하다 다른 창을 누르면 그 자리에 남는다
    ime.say("Pㄷ")
    ime.say("P다")
    before = ime.marks["a"]
    program(vm, "konsole", "konsole", "--hold", "-e", "bash", "-c", "'cat > /tmp/konsole.txt'")
    if not check("hangul/konsole-has-a-field", field(ime, before), ime.marks):
        return
    time.sleep(3 * SLOW)
    ime.word("ㅌ 터", "ㄴ 너 널")
    keys.press("space")
    keys.press("x")
    keys.press("enter")
    keys.press("ctrl", "d")
    got = until(lambda: file(vm, "/tmp/konsole.txt"), 20)
    check("hangul/konsole", got == "터널 x", repr(got))
    before = ime.marks["a"]
    program(vm, "konsole", "true")
    check("hangul/back-to-kate", field(ime, before), ime.marks)
    time.sleep(2 * SLOW)
    got = save(vm, keys, "/home/ubuntu/t.txt")
    check("hangul/composition-stays-where-it-was", got.endswith("차b다"), repr(got))
    for name, typed, right in (("mixed-with-keys", lambda: mixed(keys, ime), lambda x: x == MIXED), ("ime-stalls", lambda: stalled(vm, keys, ime), is_stalled)):
        keys.press("ctrl", "a")
        keys.press("x")
        keys.press("ctrl", "a")
        typed()
        got = save(vm, keys, "/home/ubuntu/t.txt")
        check(f"hangul/{name}", right(got), repr(got))


# 친 글이 창 이름이 되는 쪽. 창 이름은 Chrome 의 디버그 포트로 읽는다
PAGE = "<meta charset=utf-8><textarea autofocus oninput='document.title=JSON.stringify(value)'></textarea>"


def chrome(vm, keys, ime):
    """우분투에 처음부터 깔려 있지는 않다"""
    if vm.sh("command -v google-chrome-stable")[0]:
        info("chrome", "깔려 있지 않아 건너뜀")
        return
    before = ime.marks["a"]
    vm.sh(f"cat > /tmp/t.html <<'EOF'\n{PAGE}\nEOF", user="ubuntu")
    program(vm, "chrome", "google-chrome-stable", "--user-data-dir=/tmp/chrome", "--no-first-run", "--no-default-browser-check", "--password-store=basic",
            "--disable-background-networking", "--remote-debugging-port=9222", os.environ.get("CHROME_ARGS", ""), "file:///tmp/t.html")
    if not check("chrome/has-a-field", field(ime, before), ime.marks):
        program(vm, "chrome", "true")   # 뒤의 단계가 느려지지 않게
        return
    time.sleep(5 * SLOW)
    ime.word("ㅎ 하 한", "ㄱ 그 글")
    keys.press("space")
    ime.word("ㅇ 아")
    keys.press("enter")
    for text, key in zip("가나다라마", "abcde"):
        ime.word(text, jamo=0)
        keys.press(key)
    title = """python3 -c "import json,urllib.request as u; print(next(p['title'] for p in json.load(u.urlopen('http://127.0.0.1:9222/json')) if p['type'] == 'page'))" """
    keys.press("space")
    mixed(keys, ime)
    want = json.dumps("한글 아\n가a나b다c라d마e " + MIXED, ensure_ascii=False)
    got = lambda: html.unescape(vm.sh(title, user="ubuntu")[1])
    check("chrome/text", until(lambda: got() == want, 10), got())
    program(vm, "chrome", "true")


def menu(vm, keys, ime):
    before = ime.marks["a"]
    keys.press("alt", "f1")
    if not check("menu/opens", until(lambda: ime.marks["m"], 60), ime.marks):
        return
    if vm.host:
        time.sleep(2 * SLOW)   # 에뮬레이션에서는 표시가 온 뒤에도 메뉴가 포커스를 받기까지 걸린다
    ime.say("F")
    keys.press("ctrl", "f")
    ime.word("ㅋ 코 콘")
    check("menu/search-has-the-focus", until(lambda: ime.marks["a"] not in ("", before), 5), ime.marks)
    time.sleep(5 * SLOW)
    if vm.host:
        vm.shoot("session-menu")
    keys.press("esc")
    time.sleep(1)
    keys.press("esc")
    check("menu/closes", until(lambda: not ime.marks["m"], 30), ime.marks)


def layout(vm, keys, ime):
    if not kate(vm, ime):
        return
    set_layout = lambda x: vm.sh(f"/run/pocketop/bin/pocketop-keyboard-layout --live {x}", user="ubuntu")
    code, out = set_layout("de")
    check("layout/set", code == 0, out)
    time.sleep(2 * SLOW)
    keys.press("z")
    check("layout/back", set_layout("us")[0] == 0)
    time.sleep(2 * SLOW)
    keys.press("z")
    got = save(vm, keys, "/home/ubuntu/t.txt")
    check("layout/german-then-us", got == "yz", repr(got))


def clipboard(vm, keys, ime):
    clip = Clip(vm)
    clip.put("text/plain", "폰의 글\n둘째".encode())
    if not kate(vm, ime):
        return
    check("clip/phone-text-on-the-desktop", until(lambda: desk_read(vm) == "폰의 글\n둘째", 20), desk_read(vm))
    keys.press("ctrl", "a")
    keys.press("ctrl", "v")
    time.sleep(2 * SLOW)
    got = save(vm, keys, "/home/ubuntu/t.txt")
    check("clip/pasted-into-kate", got == "폰의 글\n둘째", repr(got))
    keys.press("ctrl", "a")
    keys.press("x")
    keys.press("ctrl", "a")
    keys.press("ctrl", "c")
    got = clip.next()
    check("clip/copied-in-kate", got == ("text/plain", b"x"), got)
    check("clip/nothing-comes-back", clip.next(3) is None)
    desk_copy(vm, b"\x89PNG picture", "image/png")
    got = clip.next()
    check("clip/picture-stays", got == ("none", b""), got and got[0])
    got, now = clip.next(3), desk_read(vm)
    check("clip/picture-is-not-replaced", got is None and now == "none", now)
    clip.put("text/plain", b"text after the picture")
    check("clip/text-after-the-picture", until(lambda: desk_read(vm) == "text after the picture", 20), desk_read(vm))
    clip.put("secret", b"hunter2 of the phone")
    check("clip/phone-secret-on-the-desktop", until(lambda: desk_read(vm) == "hunter2 of the phone", 20))
    check("clip/phone-secret-is-marked", (now := desk_read(vm, HINT)) == "secret", now)
    keys.press("ctrl", "a")
    keys.press("ctrl", "v")
    time.sleep(2 * SLOW)
    check("clip/phone-secret-pasted-into-kate", save(vm, keys, "/home/ubuntu/t.txt") == "hunter2 of the phone")
    desk_copy(vm, b"correct horse", "text/plain", HINT)
    got = clip.next()
    check("clip/desktop-secret-to-the-phone", got == ("secret", b"correct horse"), got and got[0])
    clip.put("text/plain", b"text after the secrets")
    check("clip/klipper-keeps-the-text", until(lambda: klipper(vm, "text after the secrets"), 20))
    check("clip/klipper-has-no-secret", not klipper(vm, "hunter2") and not klipper(vm, "horse"))
    clip.put("secret", b"hunter2 of the phone")
    check("clip/phone-secret-again", until(lambda: desk_read(vm) == "hunter2 of the phone", 20))
    vm.sh("systemctl --user restart pocketop-clip", user="ubuntu")
    old, clip = clip.run, Clip(vm)
    check("clip/daemon-restarts", clip.run != old)
    check("clip/secret-is-gone-with-the-daemon", clip.next(5) is None and "hunter2" not in desk_read(vm))
    log = vm.sh("journalctl -b --no-pager _SYSTEMD_USER_UNIT=pocketop-clip.service")[1]   # --user-unit 은 부른 이(root)의 것만 찾는다
    check("clip/log-has-no-content", "bytes" in log and "a secret" in log and not any(x in log for x in ("horse", "hunter2", " 20 bytes", " 13 bytes", "폰의")), log[-1500:])
    clip.put("text/plain", b"last thing before the restart")
    check("clip/after-the-secrets", until(lambda: desk_read(vm) == "last thing before the restart", 20))


def restart(vm):
    """데스크탑을 껐다 켜면 Klipper 가 옛 글을 되살린다 (F-172). 폰에서 그사이 복사한 글이 이긴다"""
    time.sleep(3)
    vm.sh("systemctl restart --no-block pocketop-desktop.service")
    time.sleep(5)
    clip = Clip(vm)
    clip.put("text/plain", b"copied on the phone meanwhile")
    up = until(lambda: vm.sh("busctl --user --no-pager status org.kde.plasmashell > /dev/null 2>&1", user="ubuntu")[0] == 0, 400)
    check("restart/plasma-is-back", up)
    time.sleep(40 * SLOW)
    check("restart/phone-text-wins", (now := desk_read(vm)) == "copied on the phone meanwhile", now)
    got = clip.next(2)
    check("restart/old-text-is-not-sent", got is None, got)
    info("데몬의 로그", vm.sh("journalctl -b --no-pager -o cat _SYSTEMD_USER_UNIT=pocketop-clip.service | tail -12")[1])


def session(vm):
    vm.sh(f"cat > /tmp/desk.py <<'EOF'\n{DESK}\nEOF", user="ubuntu")
    keys = Keyboard(vm)
    ime = Ime(vm, keys)
    stages = os.environ.get("STAGES", "hangul chrome menu layout clipboard restart").split()
    for name, stage in (("hangul", lambda: hangul(vm, keys, ime)), ("chrome", lambda: chrome(vm, keys, ime)), ("menu", lambda: menu(vm, keys, ime)), ("layout", lambda: layout(vm, keys, ime)),
                        ("clipboard", lambda: clipboard(vm, keys, ime)), ("restart", lambda: restart(vm))):
        if name in stages:
            stage()
            if vm.host:
                vm.shoot(f"session-{name}")
    if not all(results):
        print(vm.sh("journalctl -b --no-pager -o short-monotonic | grep -iE 'pocketop-(ime|clip)|input ?method|kwin' | tail -60")[1])
    return all(results)
