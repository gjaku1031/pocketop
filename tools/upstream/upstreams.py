"""Pocketop 이 기대는 상류의 목록. 중요한 것부터 적는다. tools/upstream/watch.py 가 읽는다.

상류 하나가 dict 하나다. 더할 때는 한 덩어리를 더하고 `tools/upstream/watch.py --selftest` 를 돌린다.
고정한 판은 여기 적지 않는다: 짓는 것이 읽는 파일에서 꺼낸다(pin).

  key       짧은 이름 (`--only`, `--from` 이 쓴다)
  name      사람이 읽을 이름과 어디에 쓰는지
  kind      git | linux | ubuntu | packaged | tags | maven | sdk | reference | hand
              git     이력을 받아 고정한 커밋과 새 커밋 사이를 본다 (파일 내용은 필요할 때만 받는다)
              linux   kernel.org 의 안정판. 이력 대신 판마다의 ChangeLog 와 차이(incr)를 받는다
              ubuntu  우분투의 저장소. 시험하는 이미지의 날짜와 지금을 견준다
              packaged  우분투가 싣는 꾸러미(package)가 상류의 같은 줄기에서 얼마나 뒤졌는지. 고정한 판이 없다
              tags    새 판이 나왔는지와 알려진 취약점만 본다. url 의 태그에서 판을 찾는다
              maven   tags 와 같고 판을 Maven Central 에서 찾는다
              sdk     안드로이드 SDK 의 꾸러미(package). 새 판만 본다
              reference  코드를 쓰지 않고 방식만 보는 저장소(GitHub 나 GitLab). 본 판(seen), 본 이슈(issue, GitHub 만), license(그 사이트가 부르는 이름)를
                         여기 적고, 그 뒤의 것만 알린다
              hand    받을 곳이 없다. 사람이 볼 곳(see)만 알린다
  pin       (파일, 정규식): 첫 괄호가 고정한 판이나 커밋
  url       git 저장소
  tag       판을 태그로 바꾸는 꼴 ("mesa-{}"). 없으면 pin 은 커밋이고 branch(기본 HEAD)와 견준다
  series    판의 앞에서 몇 마디까지가 같은 줄기인지. 6.12.124 에서 2 면 6.12 만 따라간다. 없으면 가장 새 판
  calendar  앞으로 낼 판의 일정(CSV). 거기에 우리 줄기가 없으면 끝난 줄기라고 알린다
  branch    tags 에서는: 이 가지의 커밋 제목(scope 안)도 받아 표의 `말:` 을 거기서 찾는다
  skip      tags 에서 세지 않을 판의 정규식 (숫자로만 된 시험판)
  patches   이 상류에 얹는 우리 패치 (glob)
  apply     True 면 새 판에 우리 패치가 그대로 얹히는지도 해 본다
  copies    [(우리 폴더, 상류의 폴더)]: 상류의 파일을 저장소에 옮겨 둔 것
  scope     우리가 쓰는 상류의 폴더. 이 밖의 커밋은 보지 않는다
  subjects  linux 에서 우리 커널에 든 것을 커밋 제목의 앞머리로 고르는 정규식
  repo      받아 둘 폴더 이름. 이력을 나눠 쓰는 상류끼리 같게 적는다
  osv       maven 이 아닌 꾸러미의 이름 {"ecosystem", "name"}. 없으면 커밋으로 묻는다. False 면 묻지 않는다
  judged    {취약점 번호: 우리에게 닿지 않는 까닭}. 다시 알리지 않는다
"""

MOONLIGHT = "android/moonlight/UPSTREAM.md"
JNI = "android/moonlight/src/main/jni/moonlight-core/"
ADB = "tools/adb-build/build.sh"
VIDEO = "tools/video-decode-build/build.sh"


def moonlight(repo):
    """android/moonlight/UPSTREAM.md 의 표에서 그 저장소의 커밋을 꺼내는 pin"""
    return MOONLIGHT, r"(?m)^\| \[" + repo + r"\].*?\| `([0-9a-f]{40})`"


UPSTREAMS = [
    {"key": "avf", "name": "AVF 와 삼성 펌웨어 (가상 머신을 돌리는 폰 쪽)", "kind": "hand",
     "see": "docs/UPSTREAM.md 의 '폰의 펌웨어'"},

    {"key": "mesa", "name": "Mesa (게스트의 Venus 드라이버)", "kind": "git",
     "url": "https://gitlab.freedesktop.org/mesa/mesa.git", "branch": "main",
     "pin": ("vm/venus/SOURCE", r"(?m)^MESA_VERSION=(\S+)"), "tag": "mesa-{}", "series": 2,
     "calendar": "https://gitlab.freedesktop.org/api/v4/projects/mesa%2Fmesa/repository/files/docs%2Frelease-calendar.csv/raw?ref=main",
     "patches": ["vm/venus/patches/mesa-*.patch"], "apply": True,
     "scope": ["src/virtio/vulkan", "src/virtio/venus-protocol", "src/vulkan/wsi", "src/gallium/drivers/zink", "src/gallium/frontends/dri"]},

    # 게스트의 OpenGL(zink)은 우리가 짓지 않고 우분투의 것을 쓴다. U-31, U-33 이 그 안의 결함을 피해 간다
    {"key": "mesa-ubuntu", "name": "우분투의 Mesa (게스트의 OpenGL: zink, EGL, GBM)", "kind": "packaged", "package": "libgl1-mesa-dri",
     "url": "https://gitlab.freedesktop.org/mesa/mesa.git", "repo": "mesa", "branch": "main", "tag": "mesa-{}", "series": 2,
     "scope": ["src/gallium/drivers/zink", "src/gallium/auxiliary/util/u_threaded_context.c", "src/egl", "src/gbm"]},

    {"key": "virglrenderer", "name": "virglrenderer (앱의 Venus 렌더러)", "kind": "git",
     "url": "https://gitlab.freedesktop.org/virgl/virglrenderer.git",
     "pin": ("vm/venus/SOURCE", r"(?m)^VIRGL_COMMIT=(\S+)"),
     "patches": ["vm/venus/patches/virglrenderer-*.patch"], "apply": True,
     "scope": ["src/venus", "src/mesa", "src/virglrenderer.c", "src/proxy"]},

    {"key": "radv", "name": "radv-xclipse (앱의 Vulkan 드라이버로 골라 쓰는 RADV)", "kind": "git",
     "url": "https://github.com/JimVulkan/radv-xclipse.git", "repo": "mesa",
     "pin": ("vm/radv/SOURCE", r"(?m)^RADV_COMMIT=(\S+)"),
     "patches": ["vm/radv/patches/*.patch"], "apply": True, "scope": ["src/amd", "src/android_stub"]},

    {"key": "libdrm", "name": "libdrm (RADV 에 묶는다)", "kind": "tags", "url": "https://gitlab.freedesktop.org/mesa/libdrm.git",
     "pin": ("vm/radv/SOURCE", r"(?m)^libdrm-([0-9.]+)\.tar"), "tag": "libdrm-{}"},
    {"key": "zlib", "name": "zlib (RADV 에 묶는다)", "kind": "tags", "url": "https://github.com/madler/zlib.git",
     "pin": ("vm/radv/SOURCE", r"(?m)^zlib-([0-9.]+)\.tar"), "tag": "v{}",
     "judged": {"CVE-2026-85091": "gzwrite 의 결함이다. RADV 는 추적 파일(MESA_GPU_TRACES)을 남길 때만 부르고, 앱은 그것을 켜지 않는다",
                "CVE-2026-3381": "펄의 묶음(Compress::Raw::Zlib)의 것이다",
                "CVE-2026-27171": "crc32_combine 의 결함이다. RADV 는 부르지 않는다",
                "CVE-2026-22184": "함께 든 프로그램 untgz 의 결함이다. 라이브러리에 들지 않는다"}},

    {"key": "venus-protocol", "name": "venus-protocol (게스트와 렌더러 사이의 규약)", "kind": "git",
     "url": "https://gitlab.freedesktop.org/virgl/venus-protocol.git",
     "pin": ("vm/venus/SOURCE", r"(?m)^VENUS_PROTOCOL_COMMIT=(\S+)")},

    {"key": "linux", "name": "리눅스 커널 (게스트)", "kind": "linux",
     "pin": ("vm/kernel/SOURCE", r"(?m)^KERNEL_VERSION=(\S+)"), "series": 2,
     "patches": ["vm/kernel/patches/*.patch"],
     "scope": ["net/9p/", "fs/9p/", "net/vmw_vsock/", "drivers/virtio/", "drivers/block/virtio_blk.c", "drivers/net/virtio_net.c",
               "drivers/gpu/drm/drm_", "drivers/media/v4l2-core/", "arch/arm64/kernel/", "arch/arm64/mm/", "arch/arm64/include/"],
     "subjects": r"^(9p|net/9p|fs/9p|virtio|vsock|hv_sock|virtio_net|virtio-net|virtio_blk|arm64|KVM: arm64|drm: |drm/gem|drm/shmem|drm/atomic|"
                 r"ext4|jbd2|mm|mm/\S+|bpf|cgroup|sched|futex|io_uring|pidfd|userns|binfmt|epoll|af_unix|net: |tcp|udp|ipv4|ipv6|inet|packet|"
                 r"netfilter|nf_\S+|nft_\S+|ipvs|bridge|veth|macvlan|ipvlan|tun|wireguard|fuse|ovl|overlayfs|squashfs|autofs|loop|tty|serial|vt|"
                 r"zram|zsmalloc|media: v4l2|media: videobuf2|fs|vfs|exec|ptrace|seccomp|keys|ipc)\b"},

    {"key": "ubuntu", "name": "우분투 26.04 와 KDE (게스트의 시스템)", "kind": "ubuntu",
     "pin": ("vm/Dockerfile", r"snapshot\.ubuntu\.com/ubuntu/(\d{8}T\d{6}Z)"),
     "base": ("vm/system/SOURCE", r"(?m)^BASE_FILE=(\S+)"), "base_dir": ("vm/system/SOURCE", r"(?m)^BASE_DIR=(\S+)"),
     "sources": "vm/system/sources.txt",
     "packages": ["kwin-wayland", "plasma-workspace", "plasma-desktop", "xwayland", "libgl1-mesa-dri", "pipewire", "systemd"]},

    # 우분투에 오르기 전에 안다: 오르면 커서의 모션 블러가 쉬므로 새로 지어 앱을 내야 한다 (vm/kwin/README.md). 앞의 줄이 아니라 마지막 줄과 견준다.
    # 표의 '피해 가는 것' 여럿이 KWin 의 동작이라 커밋의 제목도 받는다 (branch, scope)
    {"key": "kwin", "name": "KWin (커서의 모션 블러를 싣는 곳)", "kind": "tags", "url": "https://invent.kde.org/plasma/kwin.git",
     "pin": ("vm/kwin/SOURCE", r'(?s)^.*"\d+:(\d+\.\d+\.\d+)-'), "tag": "v{}", "series": 2, "skip": r"\d+\.\d+\.[89]\d",
     "branch": "master", "scope": ["src"]},

    {"key": "artemis", "name": "Artemis (문라이트 수신부의 Java)", "kind": "git",
     "url": "https://github.com/ClassicOldSong/moonlight-android.git", "branch": "moonlight-noir", "repo": "moonlight-android",
     "pin": moonlight("ClassicOldSong/moonlight-android"), "scope": ["app/src/main"],
     "copies": [("android/moonlight/src/main/", "app/src/main/")]},

    {"key": "moonlight-android", "name": "moonlight-android 본가 (Artemis 가 멈춰 있어 고침을 여기서 골라 옮긴다)", "kind": "git",
     "url": "https://github.com/moonlight-stream/moonlight-android.git", "repo": "moonlight-android",
     "pin": moonlight("moonlight-stream/moonlight-android"), "scope": ["app/src/main"],
     "copies": [("android/moonlight/src/main/", "app/src/main/")]},

    {"key": "moonlight-common-c", "name": "moonlight-common-c (문라이트의 규약)", "kind": "git",
     "url": "https://github.com/moonlight-stream/moonlight-common-c.git",
     "pin": moonlight("moonlight-stream/moonlight-common-c"), "copies": [(JNI + "moonlight-common-c/", "")]},

    {"key": "enet", "name": "enet (문라이트의 제어 채널)", "kind": "git", "url": "https://github.com/cgutman/enet.git",
     "pin": moonlight("cgutman/enet"), "copies": [(JNI + "moonlight-common-c/enet/", "")]},

    {"key": "nanors", "name": "nanors (문라이트의 잃은 패킷 되살리기)", "kind": "git", "url": "https://github.com/sleepybishop/nanors.git",
     "pin": moonlight("sleepybishop/nanors"), "copies": [(JNI + "moonlight-common-c/nanors/", "")]},

    {"key": "va-mesa", "name": "n2ray 의 Mesa (영상 해독 드라이버)", "kind": "git",
     "url": "https://github.com/n2ray/mesa-for-android-container.git", "repo": "mesa", "osv": False,
     "pin": (VIDEO, r"(?m)^MESA=(\S+)"), "scope": ["src/gallium/frontends/va", "src/gallium/targets/va"],
     "patches": ["tools/video-decode-build/patches/mesa*.patch", "vm/video/patches/mesa-*.patch"]},

    {"key": "xdesk", "name": "n2ray 의 xdesk (그 Mesa 에 얹는 고침 묶음)", "kind": "git", "url": "https://github.com/n2ray/xdesk.git",
     "pin": (VIDEO, r"(?m)^XDESK=(\S+)"), "scope": ["linux/hwvideo"], "osv": False},

    {"key": "termux-va", "name": "n2ray 의 termux-va (영상 해독 데몬)", "kind": "git", "url": "https://github.com/n2ray/termux-va.git", "branch": "xdesk",
     "pin": (VIDEO, r"(?m)^TERMUX_VA=(\S+)"), "scope": ["daemon", "common"], "osv": False,
     "patches": ["tools/video-decode-build/patches/termux-va.patch", "vm/video/patches/termux-va-*.patch"]},

    {"key": "ghostty", "name": "Ghostty 의 libghostty-vt (폰 터미널)", "kind": "tags", "url": "https://github.com/ghostty-org/ghostty.git",
     "pin": ("android/third_party/ghostty-vt/UPSTREAM.md", r"태그 `vt-([0-9.]+)`"), "tag": "vt-{}"},

    {"key": "v4l2loopback", "name": "v4l2loopback (게스트의 카메라)", "kind": "git", "url": "https://github.com/umlaeute/v4l2loopback.git",
     "branch": "main", "pin": ("vm/module/SOURCE", r"(?m)^V4L2LOOPBACK_VERSION=(\S+)"), "tag": "v{}",
     "patches": ["vm/module/patches/v4l2loopback-*.patch"], "apply": True, "scope": ["v4l2loopback.c", "v4l2loopback.h"]},

    {"key": "adb", "name": "adb (앱이 이 폰의 무선 디버깅에 붙는다)", "kind": "tags", "url": "https://github.com/nmeum/android-tools.git",
     "pin": (ADB, r"(?m)^VERSION=(\S+)"), "tag": "{}", "patches": ["tools/adb-build/patches/*.patch"]},
    {"key": "protobuf", "name": "Protocol Buffers (adb 안)", "kind": "tags", "url": "https://github.com/protocolbuffers/protobuf.git",
     "pin": (ADB, r"protobuf/releases/download/v([0-9.]+)/"), "tag": "v{}", "series": 1},
    {"key": "brotli", "name": "Brotli (adb 안)", "kind": "tags", "url": "https://github.com/google/brotli.git",
     "pin": (ADB, r"brotli/archive/refs/tags/v([0-9.]+)\.tar"), "tag": "v{}"},
    {"key": "lz4", "name": "LZ4 (adb 안)", "kind": "tags", "url": "https://github.com/lz4/lz4.git",
     "pin": (ADB, r"lz4/releases/download/v([0-9.]+)/"), "tag": "v{}"},
    {"key": "zstd", "name": "Zstandard (adb 안)", "kind": "tags", "url": "https://github.com/facebook/zstd.git",
     "pin": (ADB, r"zstd/releases/download/v([0-9.]+)/"), "tag": "v{}"},

    {"key": "openssl", "name": "OpenSSL 의 libcrypto (문라이트)", "kind": "tags", "url": "https://github.com/openssl/openssl.git",
     "pin": (JNI + "openssl/build.sh", r"(?m)^version=(\S+)"), "tag": "openssl-{}", "series": 2,
     "judged": {"CVE-2026-72896": "CCM 의 결함이다. 문라이트는 AES 의 GCM·CBC·ECB 만 쓴다 (PlatformCrypto.c)"}},
    {"key": "opus", "name": "Opus (문라이트의 소리)", "kind": "tags", "url": "https://github.com/xiph/opus.git",
     "pin": (MOONLIGHT, r"opus ([0-9.]+), arm64"), "tag": "v{}"},
    {"key": "go", "name": "Go (게스트의 중계 데몬을 짓는다)", "kind": "tags", "url": "https://go.googlesource.com/go",
     "pin": (".github/workflows/vm-kit.yml", r"go-version: '([0-9.]+)'"), "tag": "go{}", "series": 2,
     "osv": {"ecosystem": "Go", "name": "stdlib"}},
    {"key": "okhttp", "name": "OkHttp (문라이트의 HTTP)", "kind": "maven", "maven": "com.squareup.okhttp3:okhttp", "series": 1,
     "pin": ("android/moonlight/build.gradle", r"com\.squareup\.okhttp3:okhttp:([0-9.]+)")},
    {"key": "bouncycastle", "name": "Bouncy Castle (문라이트의 인증서)", "kind": "maven", "maven": "org.bouncycastle:bcprov-jdk18on",
     "pin": ("android/moonlight/build.gradle", r"org\.bouncycastle:bcprov-jdk18on:([0-9.]+)")},
    {"key": "jcodec", "name": "JCodec (문라이트의 H.264 머리)", "kind": "maven", "maven": "org.jcodec:jcodec",
     "pin": ("android/moonlight/build.gradle", r"org\.jcodec:jcodec:([0-9.]+)")},
    {"key": "hiddenapibypass", "name": "hiddenapibypass (AVF 의 숨은 API 를 부른다)", "kind": "maven",
     "maven": "org.lsposed.hiddenapibypass:hiddenapibypass",
     "pin": ("android/app/build.gradle", r"org\.lsposed\.hiddenapibypass:hiddenapibypass:([0-9.]+)")},
    {"key": "ndk", "name": "안드로이드 NDK (앱의 네이티브 코드에 런타임이 들어간다)", "kind": "sdk", "package": "ndk", "series": 1,
     "pin": ("android/app/build.gradle", r"ndkVersion '([0-9.]+)'")},

    # 코드를 가져오지 않고 방식만 본다. 본 뒤에는 seen 과 issue 를 그때의 것으로 고친다
    {"key": "podroid", "name": "Podroid (AVF 로 리눅스를 돌리는 앱)", "kind": "reference", "url": "https://github.com/ExTV/Podroid.git",
     "seen": "v1.3.1-dev1", "license": "GPL-2.0"},
    {"key": "hyperwin", "name": "HyperWin (AVF 로 윈도우를 돌리는 앱)", "kind": "reference", "url": "https://github.com/nanofuxion/hyperwin.git",
     "seen": "v0.1.4-issue11-test", "license": "MIT"},
    # 2026-12-28 에 GitHub 에서 옮겨 왔고 이력은 이어진다. 가지 072 는 여기서 온 코드를 쓴다
    {"key": "droiddeck", "name": "DroidDeck (가상 머신 없이 리눅스와 데스크탑을 돌리는 앱)", "kind": "reference",
     "url": "https://gitlab.com/droiddeck/DroidDeck.git", "seen": "0.9.2", "license": "gpl-3.0"},
    {"key": "droiddeck-components", "name": "DroidDeck 의 부품 (우분투 묶음과 그 Mesa)", "kind": "reference",
     "url": "https://gitlab.com/droiddeck/DroidDeck-Components.git", "seen": "fex-2612-r43", "license": "gpl-3.0+"},
    {"key": "droiddeck-drivers", "name": "DroidDeck 의 드라이버 (Turnip, 퀄컴의 GPU)", "kind": "reference",
     "url": "https://gitlab.com/droiddeck/Drivers.git", "seen": "DD-Turnip-v2.0.0", "license": "gpl-3.0+"},
    {"key": "radv-issues", "name": "radv-xclipse 의 이슈 (같은 드라이버를 쓰는 사람들의 증상)", "kind": "reference", "url": "https://github.com/JimVulkan/radv-xclipse.git", "repo": "mesa",
     "seen": "v2.0.0", "license": "MIT", "issue": 62},
    {"key": "sunshine", "name": "Sunshine (스트림 PC 의 서버)", "kind": "reference", "url": "https://github.com/SunshineStream/Sunshine.git",
     "seen": "v2026.914.233613", "license": "GPL-3.0"},
    {"key": "apollo", "name": "Apollo (스트림 PC 의 서버)", "kind": "reference", "url": "https://github.com/ClassicOldSong/Apollo.git",
     "seen": "v0.4.7-alpha.1", "license": "GPL-3.0"},
]
