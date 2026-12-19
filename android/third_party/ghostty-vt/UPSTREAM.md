# 상류에서 가져온 것 (libghostty-vt)

`arm64-v8a/libghostty-vt.a` 는 [ghostty-org/ghostty](https://github.com/ghostty-org/ghostty) 의 libghostty-vt 를 미리 빌드한 정적 라이브러리, `include/` 는 그 빌드가 내놓은 헤더(상류 `include/ghostty/` 의 `vt.h`·`vt/` 와 같다). JNI 는 `android/app/src/main/cpp/pocketopvt.cpp`.

## 어디서 왔나

태그 `vt-1.1.0` = `58deb5fb92503433c9da25047f9e7932b0ef1a2c` (2026-12-10) 그대로다. 우리가 얹은 commit 은 없다.

전에 `vt-1.0.2` 에 골라 얹었던 넷(`7e87c995d`·`dd63f6986` Kitty 이미지 저장 한도, `9f5ca9111`·`dadd9bd85` 넓히기 리플로우 패닉, 머지 `55d44cc15`)은 모두 `vt-1.1.0` 의 조상이라 지웠다 (`git merge-base --is-ancestor`, 2026-12-20 확인). 1.1.0 의 release notes(`dist/doxygen/pages/release-notes.md`)도 둘을 적는다.

1.0.2 → 1.1.0 에서 헤더는 더하기만 했다 (win32-input-mode, `GHOSTTY_TERMINAL_DATA_MOUSE_SHIFT_CAPTURE`·`MODIFY_OTHER_KEYS_STATE_2`). `pocketopvt.cpp` 가 쓰는 것은 바뀌지 않아 그대로 둔다.
다음 vt 릴리스가 나오면 그 태그로 바꾼다.

## 다시 빌드하기

옵션: ReleaseFast, `-Dsimd=false`(simdutf·highway 를 넣지 않아 libc++ 가 필요 없다), zig 0.17.0 (`build.zig.zon` 의 `minimum_zig_version`), NDK 27.1.12297006.
NDK 는 libc 헤더와 sysroot 만 쓴다 (`pkg/android-ndk` 가 늘 `prebuilt/linux-x86_64/sysroot` 를 본다). 그래서 aarch64 리눅스에서도 NDK zip 의 그 폴더만 풀면 빌드된다. `-Dlib-version-string` 은 주지 않는다: 태그에서 빌드하면 `ghostty_build_info` 가 `1.1.0` 을 돌려준다.

```sh
git clone https://github.com/ghostty-org/ghostty.git && cd ghostty
git checkout vt-1.1.0
ANDROID_NDK_HOME=<NDK 27.1.12297006> zig build -Demit-lib-vt -Dtarget=aarch64-linux-android \
  -Dsimd=false -Doptimize=ReleaseFast --prefix out
# 아래 "빌드한 뒤에 한 일" 을 거쳐 <pocketop>/android/third_party/ghostty-vt/arm64-v8a/libghostty-vt.a 로 넣는다
diff -r out/include <pocketop>/android/third_party/ghostty-vt/include   # 헤더가 바뀌었으면 pocketopvt.cpp 를 맞춘다
```

### 빌드한 뒤에 한 일

넣어 둔 `.a` 는 빌드가 낸 그대로가 아니다. 빌드한 컴퓨터의 폴더 경로가 디버그 정보와 묶음 속 파일 이름에 남아서 걷어 낸다. 코드와 심볼은 그대로다.

1. 세 목적 파일을 꺼내 `llvm-strip --strip-debug` 로 디버그 정보를 걷는다 (NDK 의 것이나 LLVM 21 의 것. `zig objcopy` 는 목적 파일을 다루지 못한다).
2. 경로가 붙어 있던 목적 파일 이름을 `wuffs-v0.4.o`, `ghostty-vt-static_zcu.o`, `compiler_rt.o` 로 줄여 `llvm-ar rcsD` 로 다시 묶는다.
3. `strings -a` 로 빌드한 컴퓨터의 경로와 사용자 이름이 없는지 본다.

1.1.0 판 (2026-12-20, aarch64 리눅스에서 위대로, 걷기는 LLVM 21.1.8): 3,258,676 바이트 (1.0.2+넷 은 3,137,980), 본체 `ghostty-vt-static_zcu.o` 의 `.text` 1,599,440 (1,533,095 에서 +4.3%). wuffs·compiler_rt 는 바이트까지 같은 크기다.
시험: 같은 트리에서 `zig build test-lib-vt -Dsimd=false`.
