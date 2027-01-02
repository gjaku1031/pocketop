#!/usr/bin/env python3
"""avf 판의 APK 에 가상 머신의 커널과 렌더러, 영상 해독이 지은 그대로 들어 있는지 본다 (vm/README.md).

usage: tools/ci/avf-vm-check.py <apk> <vm/kit.sh 의 출력 폴더 vm/out>
       tools/ci/avf-vm-check.py --selftest

앱은 이것이 빠져도 지어지고 폰에서야 가상 머신을 켜지 못한다. 견주는 것은 kit.json 의 해시다: 폴더의 파일이 바뀐 것도 여기서 걸린다.
"""
import hashlib
import json
import os
import sys
import tempfile
import zipfile

# vm/out 의 자리 → APK 의 자리. guest/ 의 것은 initrd 에 담기므로 여기서 보지 않는다
PLACES = {
    "assets/vm/Image": "assets/vm/Image",
    "assets/vm/initrd": "assets/vm/initrd",
    "assets/vm/system.json": "assets/vm/system.json",
    "jniLibs/arm64-v8a/libpocketop_venus.so": "lib/arm64-v8a/libpocketop_venus.so",
    "jniLibs/arm64-v8a/libvulkan_radeon.so": "lib/arm64-v8a/libvulkan_radeon.so",
    "jniLibs/arm64-v8a/libpocketopvideo.so": "lib/arm64-v8a/libpocketopvideo.so",
}


def check(apk, out):
    """틀린 것의 글 목록"""
    with open(os.path.join(out, "kit.json"), encoding="utf-8") as f:
        want = json.load(f)["sha256"]
    bad = []
    with zipfile.ZipFile(apk) as z:
        names = set(z.namelist())
        for ours, packed in PLACES.items():
            if packed not in names:
                bad.append("APK 에 없음: " + packed)
            elif hashlib.sha256(z.read(packed)).hexdigest() != want.get(ours):
                bad.append("지은 것과 다름: %s (지은 것 %s)" % (packed, want.get(ours)))
    return bad


def selftest():
    with tempfile.TemporaryDirectory() as d:
        with open(os.path.join(d, "kit.json"), "w", encoding="utf-8") as f:
            json.dump({"sha256": {p: hashlib.sha256(p.encode()).hexdigest() for p in PLACES}}, f)

        def apk(files):
            path = os.path.join(d, "t.apk")
            with zipfile.ZipFile(path, "w") as z:
                for name, data in files.items():
                    z.writestr(name, data)
            return path

        good = {packed: ours.encode() for ours, packed in PLACES.items()}
        assert check(apk(good), d) == []
        for packed in good:
            assert len(check(apk({k: v for k, v in good.items() if k != packed}), d)) == 1, "빠진 것: " + packed
            assert len(check(apk({**good, packed: b"other"}), d)) == 1, "다른 것: " + packed
    print("avf-vm-check.py selftest 통과")


if __name__ == "__main__":
    if sys.argv[1:] == ["--selftest"]:
        selftest()
    elif len(sys.argv) != 3:
        sys.exit(__doc__)
    elif wrong := check(sys.argv[1], sys.argv[2]):
        sys.exit("\n".join("::error::" + w for w in wrong))
    else:
        print("avf-vm-check: APK 의 커널, initrd, 렌더러, RADV, 영상 해독이 지은 것과 같음")
