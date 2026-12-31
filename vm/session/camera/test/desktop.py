"""진짜 KDE 와 Chrome 에서 화상회의에 드는 둘을 본다: 카메라(앱 노릇을 하며 지어낸 그림을 준다)와 화면 공유.
데스크탑이 1280x800 으로 떠 있고 Chrome 이 깔린 가상 머신(vm/system/test 의 Machine)을 camera(vm), share(vm) 에 준다. 에뮬레이션에서는 느려
CI 에서 돌리지 않는다."""
import base64
import json
import os
import struct
import sys
import threading
import time
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [HERE, os.path.join(HERE, "../../test"), os.environ.get("SYSTEM_TEST") or os.path.join(HERE, "../../../system/test")]
import test as guest_test  # noqa: E402
from machine import OPEN, Link  # noqa: E402
from run import SLOW, Keyboard, check, info, program, until  # noqa: E402

CALL = 7004


class App(guest_test.App):
    """진짜 relay 를 지나 온 부름을 맡는다. 그림은 네 칸이고 칸마다 밝기와 색이 정해져 있다"""
    fps = 5     # 에뮬레이션의 우분투가 따라오는 만큼
    # (Y, U, V) 와 Chrome 이 보여야 할 RGB. 회색 둘은 full range 로 잘못 읽으면 60 과 200 이 된다
    CELLS = [((60, 128, 128), (51, 51, 51)), ((200, 128, 128), (214, 214, 214)), ((81, 90, 240), (254, 0, 0)), ((41, 240, 110), (0, 0, 255))]

    def __init__(self, vm, size=guest_test.WIDE):
        self.cid, self.running, self.parked = vm.cid, True, set()
        super().__init__(size)

    def open(self):
        for _ in range(2):
            threading.Thread(target=self.wait, daemon=True).start()

    def wait(self):
        link = None
        while self.running:
            try:
                link = Link(self.cid, CALL, 3600)
                self.parked.add(link)
                link.say(serve=["camera"])
                link.line()
            except (OSError, EOFError):
                time.sleep(1)
                continue
            finally:
                self.parked.discard(link)
            threading.Thread(target=self.wait, daemon=True).start()
            self.conns.append(link.s)
            self.talk(link.s)
            return

    def hang_up(self):
        """폰의 앱이 멎은 우분투를 끊는다"""
        if self.on:
            self.on.set()
        self.conns.pop().shutdown(2)
        threading.Thread(target=self.wait, daemon=True).start()

    def picture(self, size, n):
        w, h = size
        rows = []
        for plane in range(3):
            pw, ph = (w, h) if plane == 0 else (w // 2, h // 2)
            for half in (0, 2):
                left, right = (self.CELLS[half + i][0][plane] for i in (0, 1))
                rows.append((bytes([left]) * (pw // 2) + bytes([right]) * (pw // 2)) * (ph // 2))
        data = bytearray(b"".join(rows))
        # 가운데 띠가 장마다 옮겨 간다: 멈춘 그림인지 가른다
        x = n * 16 % (w - 64)
        for y in range(h // 2 - 8, h // 2 + 8):
            data[y * w + x:y * w + x + 64] = b"\xff" * 64
        return bytes(data)

    def close(self):
        """걸어 둔 빈 연결까지 끊는다: 남기면 데몬이 죽은 앱에 붙는다"""
        self.running = False
        for s in self.conns + [link.s for link in self.parked]:
            try:
                s.shutdown(2)
            except OSError:
                pass


class Page:
    """Chrome 의 쪽 하나에 식을 돌린다 (DevTools). 게스트의 9222 에 relay 로 붙는다"""

    def __init__(self, vm, want):
        self.vm, self.n = vm, 0
        pages = json.loads(self.http("GET /json HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n"))
        url = next(p["webSocketDebuggerUrl"] for p in pages if p["type"] == "page" and want in p["url"])
        self.s = self.dial()
        key = base64.b64encode(os.urandom(16)).decode()
        self.s.sendall(f"GET /{url.split('/', 3)[3]} HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n".encode())
        self.buf = b""
        while b"\r\n\r\n" not in self.buf:
            self.more()
        self.buf = self.buf.split(b"\r\n\r\n", 1)[1]

    def dial(self):
        link = Link(self.vm.cid, OPEN, 900)
        link.say(open="tcp", port=9222)
        answer = link.line()
        if not answer["ok"]:
            raise OSError(answer)
        return link.s

    def http(self, request):
        s = self.dial()
        s.sendall(request.encode())
        got = b""
        while b"\r\n\r\n" not in got:
            got += s.recv(65536)
        head, body = got.split(b"\r\n\r\n", 1)
        size = int(next(line.split(b":")[1] for line in head.split(b"\r\n") if line.lower().startswith(b"content-length")))
        while len(body) < size:
            body += s.recv(65536)
        s.close()
        return body

    def more(self):
        got = self.s.recv(1 << 20)
        if not got:
            raise EOFError
        self.buf += got

    def take(self, n):
        while len(self.buf) < n:
            self.more()
        out, self.buf = self.buf[:n], self.buf[n:]
        return out

    def message(self):
        whole = b""
        while True:
            a, b = self.take(2)
            n = b & 127
            if n > 125:
                n = int.from_bytes(self.take(2 if n == 126 else 8), "big")
            whole += self.take(n)
            if a & 0x80:
                return json.loads(whole)

    def call(self, method, **params):
        self.n += 1
        data = json.dumps({"id": self.n, "method": method, "params": params}).encode()
        size = bytes([0x80 | len(data)]) if len(data) < 126 else b"\xfe" + struct.pack(">H", len(data)) if len(data) < 65536 else b"\xff" + struct.pack(">Q", len(data))
        self.s.sendall(b"\x81" + size + bytes(4) + data)
        while (m := self.message()).get("id") != self.n:
            pass
        return m.get("result", m)

    def eval(self, js, wait=True):
        r = self.call("Runtime.evaluate", expression=js, userGesture=True, awaitPromise=wait, returnByValue=True)
        return r["exceptionDetails"] if "exceptionDetails" in r else r["result"].get("value")


PAGE = """<!doctype html><title>meet-test</title><body style="margin:0"><video id=v autoplay muted playsinline></video><script>
let stream, count = 0, c = document.createElement('canvas').getContext('2d', {willReadFrequently: true});
async function look(ask) {
  try { stream = await ask } catch (e) { return e.name + ': ' + e.message }
  v.srcObject = stream; count = 0;
  const tick = () => { count++; v.requestVideoFrameCallback(tick) }; v.requestVideoFrameCallback(tick);
  return 'ok';
}
const stop = () => { stream.getTracks().forEach(t => t.stop()); v.srcObject = null; };
function shot() {
  const w = v.videoWidth, h = v.videoHeight; if (!w) return null;
  c.canvas.width = w; c.canvas.height = h; c.drawImage(v, 0, 0);
  const at = (x, y) => [...c.getImageData(x * w | 0, y * h | 0, 1, 1).data].slice(0, 3);
  return {w, h, count, cells: [at(.25, .25), at(.75, .25), at(.25, .75), at(.75, .75)], band: [...c.getImageData(0, h / 2, w, 1).data].findIndex((x, i) => i % 4 == 1 && x > 120), state: stream.getTracks()[0].readyState};
}
let last;
// 받은 화면은 이 쪽에 보이지 않는다: 보이면 공유하는 화면이 스스로 끝없이 바뀐다
async function share(ask) {
  try { stream = await navigator.mediaDevices.getDisplayMedia(ask) } catch (e) { return e.name + ': ' + e.message }
  count = 0;
  const frames = new MediaStreamTrackProcessor({track: stream.getVideoTracks()[0]}).readable.getReader();
  (async () => { for (let r; !(r = await frames.read()).done; last = r.value) { count++; last?.close(); } })();
  return 'ok';
}
// 받은 화면의 크기와, 가로 64 세로 40 으로 고르게 뽑은 점의 색
function shared() {
  if (!last) return null;
  const w = c.canvas.width = last.displayWidth, h = c.canvas.height = last.displayHeight; c.drawImage(last, 0, 0);
  const all = c.getImageData(0, 0, w, h).data, points = [];
  for (let y = 0; y < 40; y++) for (let x = 0; x < 64; x++) {
    const i = (((y + .5) * h / 40 | 0) * w + ((x + .5) * w / 64 | 0)) * 4; points.push([all[i], all[i + 1], all[i + 2]]);
  }
  return {w, h, count, points};
}
</script>"""


def chrome(vm, name, url, *args):
    program(vm, name, "google-chrome-stable", f"--user-data-dir=/tmp/{name}", "--no-first-run", "--no-default-browser-check", "--password-store=basic",
            "--disable-background-networking", "--remote-debugging-port=9222", "--ipc-connection-timeout=600", *args, url)

    def page():
        try:
            p = Page(vm, url)
            return p.eval(f"location.href == '{url}' && document.readyState") == "complete" and p
        except (OSError, EOFError, StopIteration, ValueError):
            return None
    return until(page, 180)


def right(app, shot, size):
    """그림이 앱이 준 것과 같은가. 색을 바꾸는 셈의 반올림만 봐준다"""
    return shot and (shot["w"], shot["h"]) == size and all(abs(a - b) <= 6 for cell, (_, want) in zip(shot["cells"], app.CELLS) for a, b in zip(cell, want))


def serve_page(vm):
    vm.sh(f"mkdir -p /tmp/meet; cat > /tmp/meet/index.html <<'EOF'\n{PAGE}\nEOF", user="ubuntu")
    program(vm, "web", "python3", "-m", "http.server", "--directory", "/tmp/meet", "--bind", "127.0.0.1", "8000")


def camera(vm):
    """Chrome 의 getUserMedia. 앱이 준 그림이 그대로 보이고, 그만 쓰면 앱에 off 가 온다"""
    app = App(vm)
    try:
        meeting(vm, app)
    finally:
        app.close()


def meeting(vm, app):
    serve_page(vm)
    check("camera/daemon-calls-the-app", until(lambda: "sizes" in app.said, 60), app.said)
    page = chrome(vm, "meet", "http://127.0.0.1:8000/", "--use-fake-ui-for-media-stream")
    if not check("camera/chrome-is-up", page):
        return
    ask = "look(navigator.mediaDevices.getUserMedia({video: true}))"
    found = page.eval("navigator.mediaDevices.enumerateDevices().then(all => all.filter(d => d.kind == 'videoinput').map(d => d.label))")
    check("camera/chrome-sees-one-camera", len(found) == 1 and "Pocketop Camera" in found[0], found)
    check("camera/looking-does-not-film", not app.streams(), app.said)

    seen = 0

    def films(label, size, asked=None):
        """앱에 asked 를 새로 청하고(None 이면 새로 청하지 않고) 그 뒤로 맞는 그림이 이어서 오는가"""
        nonlocal seen
        if asked:
            check(f"camera/{label}-asks-the-app", until(lambda: len(app.streams()) > seen and app.streams()[-1] == asked, 60), app.said)
        old = page.eval("count")
        fresh = lambda after, band: (s := page.eval("shot()")) and right(app, s, size) and s["count"] > after and s["band"] != band and s
        got = until(lambda: fresh(old, None), 60)
        check(f"camera/{label}-picture", got, got or page.eval("shot()"))
        check(f"camera/{label}-moves", got and until(lambda: fresh(got["count"], got["band"]), 30))
        if not asked:
            check(f"camera/{label}-keeps-the-camera-on", len(app.streams()) == seen, app.said)
        seen = len(app.streams())

    wide, tall = "stream 1280 720 chrome", "stream 720 1280 chrome"
    check("camera/get-user-media", (r := page.eval(ask)) == "ok", r)
    films("wide", (1280, 720), wide)
    # 잠깐 멎은 것(스왑)은 앱이 봐준다: 다시 부르지 않고 이어진다
    vm.monitor("stop")
    time.sleep(6)
    vm.monitor("cont")
    films("after-a-short-freeze", (1280, 720))
    # 앱이 멎은 우분투를 끊은 뒤(FramePipe) 깨어남: 데몬이 다시 부르고 회의의 그림이 이어진다
    vm.monitor("stop")
    time.sleep(12)
    app.hang_up()
    vm.monitor("cont")
    films("after-a-freeze", (1280, 720), wide)
    page.eval("stop()")
    check("camera/stop-turns-it-off", until(lambda: app.said[-1] == "off" and app.on is None, 30), app.said)
    app.turn(guest_test.TALL)
    time.sleep(2 * SLOW)
    check("camera/get-user-media-again", (r := page.eval(ask)) == "ok", r)
    films("tall", (720, 1280), tall)
    vm.sh("pkill -9 -x chrome")
    check("camera/killed-chrome-turns-it-off", until(lambda: app.said[-1] == "off" and app.on is None, 30), app.said)
    info("camera/log", vm.sh("journalctl -b --no-pager -o short-monotonic -u pocketop-camera | tail -20")[1])


def screen(vm, name):
    """모니터에 나간 화면에서 shared() 와 같은 자리의 점들"""
    vm.shoot(name)
    with open(f"{vm.work}/{name}.png", "rb") as f:
        png = f.read()
    w, size = struct.unpack(">I", png[16:20])[0], struct.unpack(">I", png[33:37])[0]
    raw = zlib.decompress(png[41:41 + size])     # 꼴은 Machine.look 과 같다
    row = 1 + w * 3
    h = len(raw) // row
    return [raw[int((y + .5) * h / 40) * row + 1 + int((x + .5) * w / 64) * 3:][:3] for y in range(40) for x in range(64)]


def share(vm):
    """Chrome 의 화면 공유. Chrome 과 KDE 의 고르는 창을 사람처럼 눌러 전체 화면과 창 하나를 준다"""
    serve_page(vm)
    keys = Keyboard(vm)
    page = chrome(vm, "share", "http://127.0.0.1:8000/")
    if not check("share/chrome-is-up", page):
        return

    def click(x, y):
        keys.click(x / 1280, y / 800)
        time.sleep(8 * SLOW)

    def ask(label, tab, *first):
        """Chrome 의 고르는 창에서 tab, KDE 의 창에서 고를 것, 다시 Chrome 의 공유 단추"""
        page.eval("last = null; answer = 'asking'; share({video: true}).then(r => answer = r); 1", wait=False)
        time.sleep(8 * SLOW)
        for at in first + (tab,):
            click(*at)
        click(460 if label == "screen" else 818, 225)
        click(892, 635)
        return check(f"share/{label}-starts", until(lambda: page.eval("last != null"), 30), page.eval("answer"))

    streams = "export XDG_RUNTIME_DIR=/run/user/1000; pw-dump | grep -c 'Stream/Output/Video'"
    # 고르는 창은 닫히며 죽을 수 있다 (F-202). GPU 의 길로 그려야 보인다: llvmpipe 로는 나지 않는다
    portal = "export XDG_RUNTIME_DIR=/run/user/1000; systemctl --user show -P MainPID plasma-xdg-desktop-portal-kde"
    if ask("screen", (825, 196)):
        picker = vm.sh(portal, user="ubuntu")[1]
        check("share/picker-draws-with-our-driver", vm.sh(f"grep -q libvulkan_virtio /proc/{picker}/maps")[0] == 0,
              f"번호 {picker}. 데스크탑을 D3D_ALWAYS_SOFTWARE=1 로 띄웠는지 본다")
        time.sleep(5 * SLOW)
        want, got = screen(vm, "share-screen"), page.eval("shared()")
        # 색을 바꾸며 가장자리와 글자가 조금 번지는 것만 봐준다
        off = sum(max(abs(a - b) for a, b in zip(p, q)) > 12 for p, q in zip(got["points"], want))
        check("share/screen-picture", (got["w"], got["h"]) == (1280, 800) and off < len(want) * 0.05, f"{got['w']}x{got['h']}, 다른 점 {off}/{len(want)}")
        shape = vm.sh("export XDG_RUNTIME_DIR=/run/user/1000; pw-dump", user="ubuntu")[1]
        shape = next((n["info"]["params"]["Format"][0] for n in json.loads(shape) if n.get("info", {}).get("props", {}).get("media.class") == "Stream/Output/Video"), {})
        # modifier 가 있으면 dmabuf 다: KWin 이 GPU 의 그림을 CPU 로 읽어 내지 않는다
        check("share/frames-stay-on-the-gpu", "modifier" in shape, shape)

        def more(seconds):
            before = page.eval("count")
            time.sleep(seconds)
            return page.eval("count") - before

        until(lambda: more(10) == 0, 120)       # 고르는 창이 사라지는 움직임이 끝날 때까지
        check("share/still-screen-rests", (n := more(20)) <= 2, n)     # 작업 표시줄의 시계가 바뀌면 두 장이 온다
        page.eval("box = document.body.appendChild(document.createElement('div')); box.style = 'width:320px;height:180px'; turns = 0;"
                  "timer = setInterval(() => box.style.background = `hsl(${turns++ * 17 % 360} 80% 50%)`, 1000); 1")
        check("share/changes-arrive", 5 <= (n := more(20)) <= 40, n)
        page.eval("clearInterval(timer); stop(); 1")
        check("share/stop-ends-the-stream", until(lambda: vm.sh(streams, user="ubuntu")[1] == "0", 20))
    page.eval("""pop = open('about:blank', '_blank', 'popup,width=560,height=420'); pop.document.write(`<title>cells</title><body style="margin:0;height:100vh;
        display:grid;grid-template:1fr 1fr/1fr 1fr"><i style=background:#333></i><i style=background:#d6d6d6></i><i style=background:#f00></i><i style=background:#00f></i>`); 1""")
    time.sleep(8 * SLOW)
    if ask("window", (648, 196), (700, 26)):      # 먼저 뒤에 깔린 창을 앞으로 낸다
        got = page.eval("shared()")
        cells = [got["points"][y * 64 + x] for y in (14, 32) for x in (16, 48)]
        want = ((51, 51, 51), (214, 214, 214), (255, 0, 0), (0, 0, 255))
        check("share/window-picture", got["w"] < 700 and all(abs(a - b) <= 6 for p, q in zip(cells, want) for a, b in zip(p, q)), (got["w"], got["h"], cells))
        page.eval("stop(); 1")
    program(vm, "share", "true")
