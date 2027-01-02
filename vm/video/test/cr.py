#!/usr/bin/env python3
"""cr.py <결과 폴더> <이름> <초> <영상>…: Chrome 을 파이프로 몰아 영상마다 재생하고, 정한 자리에서 화면을 찍고, 어느 해독기였는지와 GPU 프로세스의 모습을 낸다.
영상 대신 쓰는 것: rtc:<코덱>:<가로>x<세로>:<초당 장>:<kbps>[:camera|drawn|…-many](가짜 카메라를, drawn 이면 색을 아는 그림을 제게 보내는 회의. -many 는 세 크기를 함께, rtc.js), meet:<rtc 와 같음>(가만히 <초> 동안 보내며 CPU 를 잰다. 폰의 우분투에서도 쓴다), multi:<영상>+<영상>…(함께), seek:<영상>(빠른 탐색), join:<mp4|webm>(MSE 로 이어 붙여 크기가 바뀜), hog:<영상>(보는 동안 창 밖의 메모리가 다 참).
환경 변수 ARGS 는 Chrome 의 인자에 더한다."""
import base64, json, os, select, signal, subprocess, sys, time
out, tag, secs, files = sys.argv[1], sys.argv[2], float(sys.argv[3]), sys.argv[4:]
here = os.path.dirname(os.path.abspath(__file__))
args = ["/opt/google/chrome/chrome", "--user-data-dir=/tmp/prof-" + tag, "--remote-debugging-pipe", "--no-first-run", "--no-default-browser-check", "--password-store=basic",
        "--disable-background-networking", "--disable-component-update", "--disable-sync", "--allow-file-access-from-files", "--autoplay-policy=no-user-gesture-required",
        "--enable-logging=stderr", "--vmodule=*vaapi*=1,*video_decoder_pipeline*=1,*sandbox_linux*=1", *os.environ.get("ARGS", "").split(), f"--app=file://{here}/page.html"]
r3, w3 = os.pipe(); r4, w4 = os.pipe()
def pre():
    os.setsid(); os.dup2(r3, 50); os.dup2(w4, 51); os.dup2(50, 3); os.dup2(51, 4); os.close(50); os.close(51)
log = open(f"{out}/{tag}.log", "wb")
p = subprocess.Popen(args, stdin=subprocess.DEVNULL, stdout=log, stderr=log, close_fds=False, preexec_fn=pre)
os.close(r3); os.close(w4)
buf, mid, media, players = b"", 0, {}, {}
def pump(want=None, to=600):
    global buf
    end = time.time() + to
    while time.time() < end:
        while b"\0" in buf:
            x, buf = buf.split(b"\0", 1); m = json.loads(x)
            if want is not None and m.get("id") == want: return m
            if m.get("method") == "Media.playerPropertiesChanged":
                for q in m["params"]["properties"]:
                    media[q["name"]] = q["value"]; players.setdefault(m["params"]["playerId"], {})[q["name"]] = q["value"]
        if select.select([r4], [], [], .1)[0]:
            d = os.read(r4, 1 << 20)
            if not d: raise SystemExit("Chrome 이 끝남")
            buf += d
    return {"error": "timeout"}
def call(m, params=None, s=None):
    global mid
    mid += 1; q = {"id": mid, "method": m, "params": params or {}}
    if s: q["sessionId"] = s
    os.write(w3, json.dumps(q).encode() + b"\0"); r = pump(mid); return r.get("result", r)
def js(e, s):
    r = call("Runtime.evaluate", {"expression": e, "awaitPromise": True, "returnByValue": True}, s); return r.get("result", {}).get("value", r)
def tree():
    """Chrome 의 프로세스: {pid: (종류, 쓴 CPU 초)}"""
    found = {}
    for d in os.listdir("/proc"):
        if not d.isdigit(): continue
        try:
            cmd = open(f"/proc/{d}/cmdline", "rb").read().replace(b"\0", b" ").decode(errors="replace")
            st = open(f"/proc/{d}/stat").read().rsplit(")", 1)[1].split()
        except OSError: continue
        if "/opt/google/chrome/chrome" in cmd:
            kind = cmd.split("--type=")[1].split()[0] if "--type=" in cmd else "browser"
            if "video_capture" not in cmd and "--utility-sub-type=" in cmd: kind = cmd.split("--utility-sub-type=")[1].split()[0]
            found[int(d)] = (kind, (int(st[11]) + int(st[12])) / 100)
    return found
def gpu_status():
    for pid, (kind, _) in tree().items():
        if kind == "gpu-process" or kind == "zygote":
            fds = []
            try:
                for f in os.listdir(f"/proc/{pid}/fd"):
                    try: fds.append(os.readlink(f"/proc/{pid}/fd/{f}"))
                    except OSError: pass
                st = dict(l.split(":", 1) for l in open(f"/proc/{pid}/status"))
                names = sorted(open(f"/proc/{pid}/task/{t}/comm").read().strip() for t in os.listdir(f"/proc/{pid}/task"))
            except OSError as e: print("gpu-status", pid, e); continue
            print("gpu-status", tag, pid, kind, "Seccomp", st["Seccomp"].strip(), "NoNewPrivs", st["NoNewPrivs"].strip(), "Threads", st["Threads"].strip(),
                  "render-fds", sum("renderD" in f for f in fds), "va", sum("drv_video" in l for l in open(f"/proc/{pid}/maps")) if os.access(f"/proc/{pid}/maps", os.R_OK) else "?", ",".join(names)[:300], flush=True)
def outside():
    """창 밖의 메모리: 쓰는 것/한도 (MB)"""
    try: st = dict(l.split("=") for l in open("/sys/devices/platform/pocketop-gpu/stats").read().split())
    except OSError: return "모름"
    return f'{int(st["outside_bytes"]) >> 20}/{int(st["outside_max"]) >> 20}MB 거절 {st["outside_fails"]}'
def loglines(): return sum(b.count(b"\n") for b in iter(lambda f=open(log.name, "rb"): f.read(1 << 20), b""))
def shots(f, s):
    for when in 0.5, 1.5:
        t = js(f"at({when})", s)
        if isinstance(t, str): print("seek", tag, f, when, t, js("JSON.stringify(q())", s), flush=True)
        x = call("Page.captureScreenshot", {"format": "png"}, s)
        if "data" in x: open(f"{out}/{tag}-{f}-{when}.png", "wb").write(base64.b64decode(x["data"]))
def decoders(): return [p.get("kVideoDecoderName") for p in players.values() if p.get("kVideoDecoderName")]
def url(f): return json.dumps(f"file://{here}/{f}")
SEGS = {"mp4": 'video/mp4; codecs="avc1.640028"', "webm": 'video/webm; codecs="vp9"'}
def join(kind, sizes=(360, 720, 1080, 360)): # gap.mp4 는 조각 사이가 66ms 빈 것
    name, kind = kind.split(".") if "." in kind else ("seg", kind)
    return f"join({json.dumps(SEGS[kind])},{','.join(url(f'{name}-{n}.{kind}') for n in sizes)})"
def special(kind, what, s):
    """영상 하나를 트는 것이 아닌 시험. 한 줄씩 낸다"""
    def line(step, *more): print("case", tag, f"{kind}:{what}", step, *more, "창 밖", outside(), flush=True)
    players.clear(); b, t0, n0 = tree(), time.time(), loglines()
    if kind == "rtc":
        codec, size, fps, kbps, *source = what.split(":"); w, h = size.split("x")
        line("시작", js(f"rtc.start({json.dumps(codec)},{w},{h},{fps},{kbps},{json.dumps(source[0] if source else None)})", s)); pump(None, secs)
        line("보내는 중", js("rtc.state()", s)); line("크기마다", js("rtc.layers()", s))
        for step, code in ("비트레이트를 셋으로 나눔", f"rtc.rate({int(kbps) // 3})"), ("키프레임", "rtc.key()"), ("크기를 반으로", "rtc.scale(2)"), ("크기를 제대로", "rtc.scale(1)"):
            js(code, s); pump(None, secs / 2); line(step, js("rtc.state()", s))
        line("색", js("rtc.colors()", s))
        x = call("Page.captureScreenshot", {"format": "png"}, s)
        if "data" in x: open(f"{out}/{tag}-rtc-{codec}{len(source) or str()}.png", "wb").write(base64.b64decode(x["data"]))
        line("멈춤", js("rtc.stop()", s))
    elif kind == "meet":
        codec, size, fps, kbps, *source = what.split(":"); w, h = size.split("x")
        def all_cpu(): return [int(x) for x in open("/proc/stat").readline().split()[1:8]]
        line("시작", js(f"rtc.start({json.dumps(codec)},{w},{h},{fps},{kbps},{json.dumps(source[0] if source else None)})", s)); pump(None, 10)
        js("rtc.state()", s); print("MARK", flush=True); b, c0, t1 = tree(), all_cpu(), time.time(); pump(None, secs)
        c1, t2 = all_cpu(), time.time(); line("보냄", js("rtc.state()", s)); d = [y - x for x, y in zip(c0, c1)]
        line("우분투", f"{(sum(d) - d[3] - d[4]) / 100 / (t2 - t1):.2f}코어"); line("크기마다", js("rtc.layers()", s)); t0 = t1
        js("rtc.stop()", s)
    elif kind == "multi":
        js(f"multi({','.join(map(url, what.split('+')))})", s); pump(None, secs * 2)
        line("함께", json.dumps(js("all()", s), ensure_ascii=False)); line("해독기", " ".join(map(str, decoders())))
    elif kind == "seek":
        line("탐색", js(f"seeks({url(what)},30)", s), decoders(), json.dumps(js("q()", s))); shots(what, s)
    elif kind == "join":
        line("이음", js(join(what), s), json.dumps(js("ended(60000)", s)), decoders())
    elif kind == "hog":
        js(f"go({url(what)})", s); pump(None, secs); line("보는 중", decoders(), json.dumps(js("q()", s)))
        hog = subprocess.Popen([sys.executable, here + "/hog.py"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True); line("다 참", hog.stdout.readline().strip())
        js("main.clear()", s); pump(None, secs); line("보던 영상", json.dumps(js("q()", s)))
        players.clear(); js(f"multi({url(what)},{url(what)})", s); pump(None, secs); line("새 영상 둘", decoders(), json.dumps(js("all()", s)))
        hog.stdin.close(); hog.wait(); players.clear(); js("stop()", s); js(join("webm") + ".then(()=>v.pause())", s); pump(None, 5); line("크기 바뀔 영상", decoders())
        hog = subprocess.Popen([sys.executable, here + "/hog.py"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True); line("다 참", hog.stdout.readline().strip())
        js("v.play()", s); line("크기 바뀜", json.dumps(js("ended(240000)", s)), decoders())
        players.clear(); js(f"stop();v.loop=false;go({url('inband.webm')})", s); line("몰래 크기 바뀜", json.dumps(js("ended(240000)", s)), decoders())
        hog.stdin.close(); hog.wait(); players.clear(); js(f"stop();go({url(what)})", s); pump(None, secs); line("풀린 뒤의 영상", decoders(), json.dumps(js("q()", s)))
    e = tree(); cpu = {}
    for pid, (k, c) in e.items(): cpu[k] = round(cpu.get(k, 0) + c - b.get(pid, (k, 0))[1], 2)
    line("끝", "wall", round(time.time() - t0, 1), "cpu", json.dumps({k: v for k, v in cpu.items() if v}), "기록", loglines() - n0, "줄, GPU 프로세스", [p for p, (k, _) in e.items() if k == "gpu-process"])
    js("stop()", s)
try:
    s = None
    for _ in range(600):
        t = [t for t in call("Target.getTargets").get("targetInfos", []) if t["type"] == "page"]
        if t: s = call("Target.attachToTarget", {"targetId": t[0]["targetId"], "flatten": True})["sessionId"]; break
        pump(None, .3)
    call("Media.enable", {}, s)
    for _ in range(600):
        if js("typeof go", s) == "function": break
        pump(None, .3)
    g = call("SystemInfo.getInfo").get("gpu", {})
    print("gpu", tag, g.get("auxAttributes", {}).get("glRenderer"), g.get("featureStatus", {}).get("video_decode"), [x.get("profile") for x in g.get("videoDecoding", [])], flush=True)
    for f in files:
        if ":" in f: special(*f.split(":", 1), s); continue
        media.clear(); b = tree(); t0 = time.time(); r = js(f"go('file://{here}/{f}')", s); pump(None, secs)
        q = js("q()", s); e = tree(); wall = time.time() - t0
        cpu = {}
        for pid, (kind, c) in e.items(): cpu[kind] = round(cpu.get(kind, 0) + c - b.get(pid, (kind, 0))[1], 2)
        print("play", tag, f, media.get("kVideoDecoderName"), "platform", media.get("kIsPlatformVideoDecoder"), r, json.dumps(q), "wall", round(wall, 1), "cpu", json.dumps({k: v for k, v in cpu.items() if v}), flush=True)
        gpu_status()
        if r == "ok" and not q.get("err"): shots(f, s)
finally:
    try: os.write(w3, json.dumps({"id": 99999, "method": "Browser.close"}).encode() + b"\0")
    except OSError: pass
    try: p.wait(20)
    except Exception: os.killpg(p.pid, signal.SIGKILL)
