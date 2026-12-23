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


def start():
    """앱처럼: SIGTERM 이 막힌 채 뜬다 (F-61)"""
    return subprocess.Popen(COMMAND, stdin=subprocess.DEVNULL, stdout=open("/tmp/daemon.log", "a"), stderr=subprocess.STDOUT,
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


def decode(video="/tmp/a.mp4", args=()):
    """ffmpeg 가 드라이버로 푼 그림들의 첫 밝기와 색 (장마다 하나, 밝기가 한 색이 아니면 None)과 stderr. args: 인자에 보이기만 할 글"""
    env = dict(os.environ, **ENV, LD_PRELOAD="/gpu.so", DD_DRM_STANDIN="/dev/null")
    env["TERMUX_VA_GPU_BACKEND"] = "sw"
    r = subprocess.run(["ffmpeg", "-nostdin", "-v", "warning", "-init_hw_device", "vaapi=v:/dev/dri/renderD128", "-hwaccel", "vaapi", "-hwaccel_device", "v",
                        "-hwaccel_output_format", "vaapi", "-i", video, "-vf", "hwdownload,format=nv12", *(x for a in args for x in ("-metadata", "comment=" + a)),
                        "-f", "rawvideo", "-"],
                       env=env, capture_output=True, timeout=60)
    y = W * H if video == "/tmp/a.mp4" else HD[0] * HD[1]
    size = y * 3 // 2
    pictures = [r.stdout[i:i + size] for i in range(0, len(r.stdout) - size + 1, size)]
    return [(p[0], p[y], p[y + 1]) if p[:y] == p[:1] * y else None for p in pictures], r.stderr.decode(errors="replace")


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
if not ARM:
    print("건너뜀: 드라이버로 푸는 것은 arm64 리눅스에서만 (지금 " + os.uname().machine + ")")
sys.exit(1 if bad else 0)
