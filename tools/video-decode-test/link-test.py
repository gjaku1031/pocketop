"""link-test.sh 의 몸통. 인자: <폰에서 본 rootfs> <폰에서 본 /run/pocketop> [arm]"""
import os
import signal
import socket
import subprocess
import sys
import time

ROOT, RUN, ARM = sys.argv[1], sys.argv[2], "arm" in sys.argv[3:]
lines = [l.rstrip("\n").split(" ", 1) for l in open("/launch.txt") if l.strip() and l[0] != "#"]
COMMAND = [v.replace("@ROOT@", ROOT).replace("@RUN@", RUN) for k, v in lines if k == "exec"]
ENV = dict(v.split("=", 1) for k, v in lines if k == "env")
bad = 0


def check(name, ok, more=""):
    global bad
    print(("ok   " if ok else "FAIL ") + name + ("" if ok or not more else "\n" + more))
    bad += not ok


def start(command=COMMAND):
    """앱처럼: SIGTERM 이 막힌 채 뜬다 (F-61)"""
    return subprocess.Popen(command, stdin=subprocess.DEVNULL, stdout=open("/tmp/daemon.log", "a"), stderr=subprocess.STDOUT,
                            preexec_fn=lambda: signal.pthread_sigmask(signal.SIG_BLOCK, [signal.SIGTERM]))


def connects():
    """드라이버가 여는 그 주소로"""
    for _ in range(30):
        try:
            with socket.socket(socket.AF_UNIX) as s:
                s.connect(ENV["TERMUX_VA_SOCKET"])
                return True
        except OSError:
            time.sleep(0.1)
    return False


def ends(p, seconds):
    try:
        return p.wait(seconds) is not None
    except subprocess.TimeoutExpired:
        return False


def log():
    return open("/tmp/daemon.log").read()


def by_driver():
    """드라이버로 푸는 프로그램의 환경. 여기에는 GPU 가 없다"""
    return dict(os.environ, **{**ENV, "TERMUX_VA_GPU_BACKEND": "sw"}, LD_PRELOAD="/gpu.so", DD_DRM_STANDIN="/dev/null")


def decode(video="/tmp/a.mp4", args=()):
    """ffmpeg 가 드라이버로 푼 그림들의 첫 밝기와 색 (장마다 하나, 밝기가 한 색이 아니면 None)과 stderr. args: 인자에 보이기만 할 글"""
    r = subprocess.run(["ffmpeg", "-nostdin", "-v", "warning", "-init_hw_device", "vaapi=v:/dev/dri/renderD128", "-hwaccel", "vaapi", "-hwaccel_device", "v",
                        "-hwaccel_output_format", "vaapi", "-i", video, "-vf", "hwdownload,format=nv12", *(x for a in args for x in ("-metadata", "comment=" + a)),
                        "-f", "rawvideo", "-"],
                       env=by_driver(), capture_output=True, timeout=60)
    y = W * H if video == "/tmp/a.mp4" else HD[0] * HD[1]
    size = y * 3 // 2
    pictures = [r.stdout[i:i + size] for i in range(0, len(r.stdout) - size + 1, size)]
    return [(p[0], p[y], p[y + 1]) if p[:y] == p[:1] * y else None for p in pictures], r.stderr.decode(errors="replace")


def make(name, *how):
    """시험 영상 한 편 (320x192, 40장). 열쇠 장면이 도중에 다시 나온다"""
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=320x192:r=30,format=yuv420p", "-frames:v", "40", "-g", "25", *how, "/tmp/" + name], check=True)
    return "/tmp/" + name


def refs_in_sps(video, *how):
    """그 HEVC 의 참조 목록을 SPS 의 표로 옮긴 것"""
    out = video.rsplit(".", 1)[0] + "-sps" + "".join("-" + h for h in how) + ".h265"
    subprocess.run([sys.executable, "/repo/tools/video-decode-test/hevc-sps-refs.py", video, out, *how], check=True, stdout=subprocess.DEVNULL)
    return out


def live(name, video, slowest=1000):
    """한 장을 넣고 그 장을 받은 뒤에 다음 장 (one-by-one.c)"""
    cpu = subprocess.run(["/one-by-one", video, "cpu"], capture_output=True, text=True, timeout=60).stdout.split("\n")
    r = subprocess.run(["timeout", "30", "/one-by-one", video], env=by_driver(), capture_output=True, text=True)
    got = r.stdout.split("\n")
    ms = [int(l.split()[0]) for l in got if l[:1].isdigit()]
    same = [l.split()[-1] for l in got if l] == [l.split()[-1] for l in cpu if l]
    check(f"한 장씩: {name}", r.returncode == 0 and same and len(ms) == 40 and max(ms) < slowest,
          f"  장 {len(ms)}, 가장 오래 {max(ms, default=0)} ms, CPU 와 {'같음' if same else '다름'}: {got[-2:]}\n{r.stderr[-800:]}\n{log()[-800:]}")


d = start()
check("드라이버가 여는 주소에서 데몬이 듣는다", connects(), log())
if ARM:
    W, H, N, HD, PLAIN = 320, 192, 30, (1280, 720), (90, 60, 200)   # PLAIN: fake-mediandk.c 가 내는 색
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i", f"testsrc2=s={W}x{H}:r=30:d=1", "-c:v", "libx264", "-pix_fmt", "yuv420p", "/tmp/a.mp4"], check=True)
    got, err = decode()
    check(f"{N}장이 모두 데몬을 지나 풀린다", got == [PLAIN] * N, f"  받은 장 {len(got)}: {got[:5]}\n{err[-1500:]}\n{log()[-1500:]}")
if ARM:
    # 옵션 없는 Chrome 은 709 를 601 로 읽으므로 드라이버가 그 프로세스에만 601 로 고쳐 써서 준다 (F-183). 가르는 것은 인자뿐이다:
    # 자식의 인자가 고쳐 쓰이는 곳에서는 gpu-process, 폰에서는 zygote 로 남는다. Chrome 이 아닌 것의 그림은 바뀌면 안 된다
    subprocess.run(["ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i", f"testsrc2=s={HD[0]}x{HD[1]}:r=30:d=0.2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "/tmp/hd.mp4"], check=True)
    for args, chrome in (((), False), (("--type=renderer",), False), (("--type=gpu-process",), True), (("--type=zygote", "--no-zygote-sandbox"), True)):
        got, err = decode("/tmp/hd.mp4", args)
        check(f"720줄 영상의 색: 인자 {' '.join(args) or '없음'} → {'601 로 고침' if chrome else '그대로'}",
              len(got) == 6 and (got == [PLAIN] * 6) != chrome and got == got[:1] * 6 and None not in got, f"  {got[:3]}\n{err[-1500:]}")
d.send_signal(signal.SIGTERM)
check("SIGTERM 은 막혀 있어 듣지 않는다 (앱이 이것으로 끝내면 안 되는 까닭)", not ends(d, 1))
d.kill()
check("SIGKILL 로 바로 끝난다", ends(d, 1))
if ARM:
    got, err = decode()
    check("데몬이 없으면 드라이버가 물러난다 (프로그램이 CPU 로 푼다)", not got and "vaapi" in err.lower(), err[-1500:])
d = start()
check("죽고 남은 소켓 파일이 있어도 다시 뜬다", connects(), log())
d.kill(); d.wait()
if ARM:
    d = start(["/termux-va-real", *COMMAND[1:]])
    connects()
    x265 = "-c:v", "libx265", "-f", "hevc", "-x265-params"
    # 참조가 셋 이상이면 드라이버가 SPS 에 순서 바꿈 2를 적는다. 폰의 칩은 푼 순서로 내지만 이 흉내의 H.264 는 그만큼 기다리므로 하나로 한다
    live("H.264", make("live.mp4", "-c:v", "libx264", "-tune", "zerolatency", "-refs", "1"))
    live("VP9", make("live.webm", "-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8", "-lag-in-frames", "0"))
    live("AV1", make("av1.mp4", "-c:v", "libaom-av1", "-usage", "realtime", "-cpu-used", "8", "-lag-in-frames", "0"))
    plain = make("live.h265", *x265, "log-level=error:bframes=0:keyint=25")
    live("HEVC, 참조 목록이 슬라이스에", plain)
    # 하드웨어 인코더는 참조 목록을 SPS 에 둔다. VA-API 는 그것을 넘기지 않아, 드라이버가 첫 장을 쥐고 다음 장을 기다렸다 (F-189)
    live("HEVC, 참조 목록이 SPS 에", refs_in_sps(plain))
    live("HEVC, SPS 의 목록에서 미루어 적음", refs_in_sps(plain, "predicted"))
    live("HEVC, SPS 에, B 프레임", refs_in_sps(make("b.h265", *x265, "log-level=error:bframes=3:ref=4:keyint=25")))
    yuv = make("raw.yuv")
    for name, how in (("이어진 슬라이스", ("wpp", "--wpp")), ("따로 된 슬라이스", ("tiles", "--tiles", "2x1", "--no-wpp"))):
        subprocess.run(["kvazaar", "-i", yuv, "--input-res", "320x192", "--gop", "0", "--ref", "3", "-p", "25", "--slices", *how, "-o", "/tmp/slices.h265"], check=True, capture_output=True)
        live("HEVC, SPS 에, " + name, refs_in_sps("/tmp/slices.h265"))
    d.kill(); d.wait()
if not ARM:
    print("건너뜀: 드라이버로 푸는 것은 arm64 리눅스에서만 (지금 " + os.uname().machine + ")")
sys.exit(1 if bad else 0)
