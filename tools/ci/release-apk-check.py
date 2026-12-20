#!/usr/bin/env python3
"""release APK 에서만 빠지거나 열리는 것을 CI 가 잡는다 (#28, ADR-0039).

usage: tools/ci/release-apk-check.py <debug.apk> <release.apk>     aapt2 가 있어야 한다 ($ANDROID_HOME/build-tools)
       tools/ci/release-apk-check.py --selftest

폰에서는 debug 로 시험하고 밖에는 release 를 낸다. 그래서 둘을 견준다:
 1. release 의 manifest: debuggable·testOnly·profileable 이 아니고 allowBackup 은 꺼짐, 시험 화면(DEBUG_ONLY)이 없음.
    구성 요소는 그 밖에 debug 와 같고, exported 인 것은 EXPORTED 와 OPEN_PROVIDERS 뿐.
    OPEN_PROVIDERS 는 provider 이고 grantUriPermissions 가 꺼져 있으며 uri 권한·경로 권한을 달지 않는다.
 2. 클래스: debug 에 있으면 release 에도 있다. 코드 줄이기가 켜지면 네이티브와 리플렉션이 이름으로 찾는 것이 사라진다.
 3. 네이티브: 같은 라이브러리가 들었고, 자바가 부르는 함수(Java_*, JNI_OnLoad)가 똑같이 보인다. 최적화와 링크가 둘이 다르다.
 4. assets 의 파일 목록이 같다 (게스트에 넣을 파일·스킬·라이선스).
"""
import glob
import io
import os
import re
import struct
import subprocess
import sys
import zipfile

PKG = "io.github.gjaku1031.pocketop"
DEBUG_ONLY = {PKG + ".vt.VtTestActivity"}
# 폰의 다른 앱이 부를 수 있는 것. 늘리려면 왜 안전한지 AndroidManifest.xml 에 적고 여기 더한다
EXPORTED = {PKG + ".PocketopActivity", PKG + ".PocketopDebug", PKG + ".AutoStartReceiver"}
# 권한 없이 exported 인 provider 와 그 까닭. 꼴(provider, grantUriPermissions=false, 아래에 grant-uri-permission·path-permission 없음)도 본다
OPEN_PROVIDERS = {
    # ADR-0074: 셸 uid 의 상주 셋이 `content call` 로 앱의 문 서명 공개 키를 받는 곳. call 의 method "key" 하나에 공개 키만 답하고,
    # query·insert·update·delete·getType 은 비었으며 파일을 내주지 않는다 (DoorKeysTest 가 지킨다). 공개 키는 비밀이 아니다
    PKG + ".connectrace.DoorKeyProvider": "상주가 문 서명의 공개 키를 받는 곳 (ADR-0074)",
}
# exported 이되 권한을 가진 쪽만 부를 수 있어야 하는 것: adb 디버그 인텐트의 입구는 shell 만 가진 DUMP (docs/DEBUGGING.md)
GUARDED = {PKG + ".PocketopDebug": "android.permission.DUMP"}
# 안드로이드의 클래스. D8 이 debug 에만, 낮은 판에 없는 것의 빈 껍데기를 이 이름으로 넣는다 (폰에서는 안드로이드의 것이 이긴다)
PLATFORM = ("Landroid/", "Ldalvik/")
# D8 의 도우미. debug 에는 쓰지 않는 것까지 들어가니 release 의 코드가 가리키는 것만 본다 (annotations 는 실행에 쓰이지 않는다)
HELPER, HELPER_NOTE = "Lcom/android/tools/r8/", "Lcom/android/tools/r8/annotations/"
PARTS = ("activity", "activity-alias", "service", "receiver", "provider")


def dex_classes(data):
    """dex 하나가 (정의한 클래스, 가리키는 D8 도우미) 의 이름들"""
    u32 = lambda at: struct.unpack_from("<I", data, at)[0]
    strings, types, defs, at = u32(0x3C), u32(0x44), u32(0x60), u32(0x64)
    names = []
    for i in range(u32(0x40)):
        s = u32(strings + 4 * u32(types + 4 * i))
        while data[s] & 0x80:   # 글자 수 (uleb128)
            s += 1
        names.append(data[s + 1:data.index(b"\0", s + 1)].decode("utf-8", "replace"))
    return ({names[u32(at + 32 * i)] for i in range(defs)},
            {n for n in names if n.startswith(HELPER) and not n.startswith(HELPER_NOTE)})


def jni(data):
    """aarch64 ELF 가 밖에 보이는 자바 진입점들"""
    shoff, = struct.unpack_from("<Q", data, 0x28)
    size, count = struct.unpack_from("<HH", data, 0x3A)
    heads = [struct.unpack_from("<IIQQQQIIQQ", data, shoff + size * i) for i in range(count)]
    out = set()
    for h in heads:
        if h[1] != 11:   # SHT_DYNSYM
            continue
        names = heads[h[6]][4]
        for at in range(h[4], h[4] + h[5], 24):
            name, _, _, shndx = struct.unpack_from("<IBBH", data, at)
            n = data[names + name:data.index(b"\0", names + name)].decode()
            if shndx and (n.startswith("Java_") or n == "JNI_OnLoad"):
                out.add(n)
    return out


def contents(apk):
    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        classes, helpers = set(), set()
        for n in names:
            if re.fullmatch(r"classes\d*\.dex", n):
                defined, used = dex_classes(z.read(n))
                classes |= defined
                helpers |= used
        return classes, {n: jni(z.read(n)) for n in names if n.startswith("lib/")}, {n for n in names if n.startswith("assets/")}, helpers


def manifest(tree):
    """aapt2 dump xmltree 의 글 → (application 의 속성, {구성 요소 이름: exported})"""
    app, parts, now = {}, {}, None
    for line in tree.splitlines():
        e = re.match(r"\s*E: ([\w.-]+)", line)
        if e:
            tag = e.group(1)
            if tag == "profileable":
                app["profileable"] = "true"
            now = app if tag == "application" else {} if tag in PARTS else None
            if tag in PARTS:
                parts[len(parts)] = now
            continue
        a = re.match(r'\s*A: (?:http://schemas\.android\.com/apk/res/android:)?(\w+)(?:\(0x[0-9a-f]+\))?=(?:"([^"]*)"|(\S+))', line)
        if a and now is not None:
            now[a.group(1)] = a.group(2) if a.group(2) is not None else a.group(3)
    return app, {p.get("name"): p.get("exported") == "true" for p in parts.values()}


def provider_shape(tree):
    """aapt2 dump xmltree 의 글 → {provider 이름: (grantUriPermissions 값, 아래 요소 이름들)}"""
    out, now, depth = {}, None, 0
    for line in tree.splitlines():
        e = re.match(r"(\s*)E: ([\w.-]+)", line)
        if e:
            d, tag = len(e.group(1)), e.group(2)
            if now is not None and d > depth:
                now["children"].append(tag)
                continue
            now, depth = ({"children": []}, d) if tag == "provider" else (None, 0)
            if now is not None:
                out[len(out)] = now
            continue
        a = re.match(r'\s*A: (?:http://schemas\.android\.com/apk/res/android:)?(name|grantUriPermissions)(?:\(0x[0-9a-f]+\))?=(?:"([^"]*)"|(\S+))', line)
        if a and now is not None and not now["children"]:
            now[a.group(1)] = a.group(2) if a.group(2) is not None else a.group(3)
    return {p.get("name"): (p.get("grantUriPermissions"), p["children"]) for p in out.values()}


def permissions(tree):
    """aapt2 dump xmltree 의 글 → {구성 요소 이름: 부르는 데 드는 권한}"""
    out, now = {}, None
    for line in tree.splitlines():
        e = re.match(r"\s*E: ([\w.-]+)", line)
        if e:
            now = {} if e.group(1) in PARTS else None
            if now is not None:
                out[len(out)] = now
            continue
        a = re.match(r'\s*A: (?:http://schemas\.android\.com/apk/res/android:)?(name|permission)(?:\(0x[0-9a-f]+\))?="([^"]*)"', line)
        if a and now is not None:
            now[a.group(1)] = a.group(2)
    return {p.get("name"): p.get("permission") for p in out.values()}


def check(debug, release):
    """둘 다 (manifest 글, 클래스, 네이티브, assets, 가리키는 D8 도우미). 돌려주는 값: 틀린 것들"""
    bad = []
    app, parts = manifest(release[0])
    _, debug_parts = manifest(debug[0])
    for flag in ("debuggable", "testOnly", "profileable"):
        if app.get(flag, "false") != "false":
            bad.append(f"release 가 {flag}")
    if app.get("allowBackup") != "false":
        bad.append("release 의 allowBackup 이 꺼져 있지 않음")
    if not parts:
        bad.append("release 의 manifest 에서 구성 요소를 읽지 못함")
    bad += [f"시험 화면이 release 에 있음: {n}" for n in sorted(DEBUG_ONLY & set(parts))]
    bad += [f"release 에 없는 구성 요소: {n}" for n in sorted(set(debug_parts) - set(parts) - DEBUG_ONLY)]
    bad += [f"다른 앱이 부를 수 있는 구성 요소가 늘었음: {n}" for n in sorted(n for n, x in parts.items() if x and n not in EXPORTED and n not in OPEN_PROVIDERS)]
    shapes = provider_shape(release[0])
    for n in sorted(OPEN_PROVIDERS):
        if n not in parts:
            continue
        if n not in shapes:
            bad.append(f"권한 없이 여는 provider 가 provider 가 아님: {n}")
            continue
        grant, children = shapes[n]
        if grant != "false":
            bad.append(f"권한 없이 여는 provider 의 grantUriPermissions 가 꺼져 있지 않음: {n}")
        if set(children) & {"grant-uri-permission", "path-permission"}:
            bad.append(f"권한 없이 여는 provider 에 uri·경로 권한이 달림: {n}")
    perms = permissions(release[0])
    bad += [f"권한 없이 부를 수 있음: {n} (드는 권한 {p})" for n, p in sorted(GUARDED.items()) if n in parts and perms.get(n) != p]

    ours = {"L" + n.replace(".", "/") + ";" for n in DEBUG_ONLY}
    # 이름이 종류에 따라 바뀌는 것은 컴파일러가 만든 합성 클래스뿐이다
    gone = sorted(c for c in debug[1] - release[1] if "$$" not in c and not c.startswith((*PLATFORM, HELPER)) and not any(c.startswith(o[:-1]) for o in ours))
    if gone:
        bad.append(f"release 에 없는 클래스 {len(gone)}개: " + " ".join(gone[:20]))
    gone = sorted(release[4] - release[1])
    if gone:
        bad.append("release 의 코드가 가리키는데 싣지 않은 D8 도우미: " + " ".join(gone[:20]))
    for lib in sorted(set(debug[2]) | set(release[2])):
        if lib not in debug[2] or lib not in release[2]:
            bad.append(f"{'release' if lib in debug[2] else 'debug'} 에 없는 라이브러리: {lib}")
        elif debug[2][lib] - release[2][lib]:
            bad.append(f"{lib}: release 에서 안 보이는 함수 " + " ".join(sorted(debug[2][lib] - release[2][lib])[:20]))
    gone = sorted(debug[3] - release[3])
    if gone:
        bad.append(f"release 에 없는 assets {len(gone)}개: " + " ".join(gone[:20]))
    return bad


def aapt2():
    found = glob.glob(os.path.join(os.environ.get("ANDROID_HOME", ""), "build-tools", "*", "aapt2"))
    if not found:
        sys.exit("release-apk-check: aapt2 가 없음 (ANDROID_HOME 확인)")
    return sorted(found)[-1]


def read(apk):
    tree = subprocess.run([aapt2(), "dump", "xmltree", "--file", "AndroidManifest.xml", apk], check=True, capture_output=True, text=True).stdout
    return (tree, *contents(apk))


def selftest():
    def dex(*names, used=()):
        head, strings, body = bytearray(0x70), [], b""
        defs, names = len(names), (*names, *used)
        n = len(names)
        s_at, t_at, c_at = 0x70, 0x70 + 4 * n, 0x70 + 8 * n
        data = c_at + 32 * defs
        for x in names:
            strings.append(data + len(body))
            body += bytes([len(x)]) + x.encode() + b"\0"
        for at, v in ((0x3C, s_at), (0x40, n), (0x44, t_at), (0x60, defs), (0x64, c_at)):
            struct.pack_into("<I", head, at, v)
        return (bytes(head) + b"".join(struct.pack("<I", s) for s in strings) + b"".join(struct.pack("<I", i) for i in range(n))
                + b"".join(struct.pack("<I", i) + bytes(28) for i in range(defs)) + body)

    def elf(*names):
        strs = b"\0" + b"".join(n.encode() + b"\0" for n in names)
        syms, at = bytes(24), 1
        for n in names:
            syms += struct.pack("<IBBHQQ", at, 0x12, 0, 5, 0, 0)
            at += len(n) + 1
        syms += struct.pack("<IBBHQQ", 1, 0x12, 0, 0, 0, 0)   # 밖에서 가져오는 것은 세지 않는다
        sec = lambda t, off, size, link: struct.pack("<IIQQQQIIQQ", 0, t, 0, 0, off, size, link, 0, 0, 0)
        head = bytearray(0x40)
        struct.pack_into("<Q", head, 0x28, 0x40 + len(strs) + len(syms))
        struct.pack_into("<HH", head, 0x3A, 64, 2)
        return bytes(head) + strs + syms + sec(3, 0x40, len(strs), 0) + sec(11, 0x40 + len(strs), len(syms), 0)

    def apk(classes, funcs, assets, used=()):
        b = io.BytesIO()
        with zipfile.ZipFile(b, "w") as z:
            z.writestr("classes.dex", dex(*classes, used=used))
            z.writestr("lib/arm64-v8a/libx.so", elf(*funcs))
            for a in assets:
                z.writestr(a, "")
        return contents(b)

    def tree(parts, flags=""):
        ns = "http://schemas.android.com/apk/res/android:"
        out = f"E: manifest (line=2)\n  E: application (line=9)\n    A: {ns}allowBackup(0x01010280)=false\n{flags}"
        for name, exported, *perm in parts:
            out += f'      E: activity (line=3)\n        A: {ns}name(0x01010003)="{PKG}.{name}" (Raw: "x")\n        A: {ns}exported(0x01010010)={exported}\n'
            if perm:
                out += f'        A: {ns}permission(0x01010006)="{perm[0]}" (Raw: "x")\n'
        return out

    def provider(tree_text, grant="false", child=""):
        ns = "http://schemas.android.com/apk/res/android:"
        out = (f'      E: provider (line=9)\n        A: {ns}name(0x01010003)="{PKG}.connectrace.DoorKeyProvider" (Raw: "x")\n'
               f'        A: {ns}exported(0x01010010)=true\n')
        if grant is not None:
            out += f'        A: {ns}grantUriPermissions(0x0101001b)={grant}\n'
        if child:
            out += f'        E: {child} (line=10)\n          A: {ns}grantUriPermissions(0x0101001b)=true\n'
        return tree_text + out

    main, vt = ("PocketopActivity", "true"), ("vt.VtTestActivity", "true")
    good = apk(["La/B;", "La/C;"], ["Java_a_B_x", "JNI_OnLoad", "other"], ["assets/x"])
    assert good[0] == {"La/B;", "La/C;"}, good
    assert good[1] == {"lib/arm64-v8a/libx.so": {"Java_a_B_x", "JNI_OnLoad"}}, good
    debug = (tree([main, vt]), *good)
    assert check(debug, (tree([main]), *good)) == [], check(debug, (tree([main]), *good))
    door = ("PocketopDebug", "true", "android.permission.DUMP")
    assert check((tree([main, door, vt]), *good), (tree([main, door]), *good)) == [], "DUMP 를 단 디버그 입구를 틀렸다고 셌다"
    stubs = (tree([main, vt]), *apk(["La/B;", "La/C;", "Landroid/app/New;", "Ldalvik/New;", HELPER + "X;", HELPER_NOTE + "Y;"], ["Java_a_B_x", "JNI_OnLoad"], ["assets/x"]))
    assert check(stubs, (tree([main]), *good)) == [], "D8 의 껍데기를 빠진 것으로 셌다"
    androidx = (tree([main, vt]), *apk(["La/B;", "La/C;", "Landroidx/D;"], ["Java_a_B_x", "JNI_OnLoad"], ["assets/x"]))
    assert check(androidx, (tree([main]), *good)), "androidx 는 우리가 싣는 것이라 세야 한다"
    opened = (provider(tree([main, vt])), *good)
    assert check(opened, (provider(tree([main])), *good)) == [], check(opened, (provider(tree([main])), *good))
    on = "    A: http://schemas.android.com/apk/res/android:debuggable(0x0101000f)=true\n"
    wrong = {
        "debuggable": (tree([main], on), *good),
        "시험 화면": (tree([main, vt]), *good),
        "늘었음": (tree([main, ("Other", "true")]), *good),
        "권한 없이": (tree([main, ("PocketopDebug", "true")]), *good),
        "없는 구성 요소": (tree([("Other", "false")]), *good),
        "없는 클래스": (tree([main]), *apk(["La/B;"], ["Java_a_B_x", "JNI_OnLoad"], ["assets/x"])),
        "싣지 않은 D8 도우미": (tree([main]), *apk(["La/B;", "La/C;"], ["Java_a_B_x", "JNI_OnLoad"], ["assets/x"], [HELPER + "X;", HELPER_NOTE + "Y;"])),
        "안 보이는 함수": (tree([main]), *apk(["La/B;", "La/C;"], ["JNI_OnLoad"], ["assets/x"])),
        "없는 assets": (tree([main]), *apk(["La/B;", "La/C;"], ["Java_a_B_x", "JNI_OnLoad"], [])),
        "읽지 못함": ("", *good),
        "grantUriPermissions 가 꺼져": (provider(tree([main]), grant=None), *good),
        "uri·경로 권한": (provider(tree([main]), child="path-permission"), *good),
        "provider 가 아님": (tree([main, ("connectrace.DoorKeyProvider", "true")]), *good),
    }
    for what, release in wrong.items():
        assert any(what in b for b in check(debug, release)), f"못 잡음: {what}"
    print("release-apk-check selftest 통과")


def main(argv):
    if argv == ["--selftest"]:
        return selftest()
    if len(argv) != 2:
        sys.exit(__doc__)
    debug, release = read(argv[0]), read(argv[1])
    bad = check(debug, release)
    for b in bad:
        print("::error::release APK: " + b)
    print(f"클래스 {len(release[1])} · 네이티브 {len(release[2])} · assets {len(release[3])} 견줌: {'틀림 ' + str(len(bad)) if bad else '같음'}")
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main(sys.argv[1:])
