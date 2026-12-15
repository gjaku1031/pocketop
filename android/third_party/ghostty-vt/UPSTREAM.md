# 상류에서 가져온 것 (libghostty-vt)

`arm64-v8a/libghostty-vt.a` 는 [ghostty-org/ghostty](https://github.com/ghostty-org/ghostty) 의 libghostty-vt 를 미리 빌드한 정적 라이브러리, `include/` 는 그 빌드가 내놓은 헤더(상류 `include/ghostty/` 와 같다). JNI 는 `android/app/src/main/cpp/pocketopvt.cpp`.

## 어디서 왔나

| 바탕 | 더한 상류 commit (cherry-pick, 상류 main 순서) | 왜 |
|---|---|---|
| 태그 `vt-1.0.2` = `573c4a21e02311ae87844af26b6a7a179f82858e` | `7e87c995d` terminal/kitty: apply the storage limit while chunks arrive | #328: Kitty 이미지 조각 전송에도 저장 한도 |
| | `dd63f6986` terminal/kitty: check the first chunk and return OutOfMemory (ghostty#15477) | #329: 첫 조각도 검사, ENOMEM 응답 |
| | `9f5ca9111`·`dadd9bd85` terminal: size a moved reflow row's page from the page it left (ghostty#15444, 머지 `55d44cc15`) | #331: 넓히기 리플로우 패닉 |

상류 main 을 통째로 올리지 않은 까닭: vt-1.0.2 뒤 main 은 아직 릴리스가 아닌 1.0.3-dev 이고 `src/terminal` 에 3천 줄쯤 다른 변경(Kitty 끌어 놓기, 프롬프트 클릭 등)이 섞여 있다. 고칠 것 셋은 `graphics_exec.zig`·`PageList.zig` 두 파일만 건드리고 충돌 없이 들어간다. 헤더는 바뀌지 않았다.
다음 vt 릴리스(1.0.3 이상)가 나오면 그 태그로 바꾸고 이 표의 cherry-pick 줄을 지운다.


## 다시 빌드하기

이전 판(1.0.2 그대로)과 같은 옵션이다: ReleaseFast, `-Dsimd=false`(simdutf·highway 를 넣지 않아 libc++ 가 필요 없다), zig 0.17.0 (`build.zig.zon` 의 `minimum_zig_version`).
1.0.2 그대로를 이 옵션으로 빌드하면 기존 .a 와 크기·`.text` 크기가 거의 같다 (2026-12-05 확인).

```sh
git clone https://github.com/ghostty-org/ghostty.git && cd ghostty
git checkout -b pocketop vt-1.0.2
git cherry-pick -x 7e87c995d dd63f6986 9f5ca9111 dadd9bd85
ANDROID_NDK_HOME=<NDK 27.1.12297006> zig build -Demit-lib-vt -Dtarget=aarch64-linux-android \
  -Dsimd=false -Doptimize=ReleaseFast -Dlib-version-string=1.0.2+pocketop.1 --prefix out
# 아래 "빌드한 뒤에 한 일" 을 거쳐 <pocketop>/android/third_party/ghostty-vt/arm64-v8a/libghostty-vt.a 로 넣는다
diff -r out/include <pocketop>/android/third_party/ghostty-vt/include   # 헤더가 바뀌었으면 pocketopvt.cpp 를 맞춘다
```

### 빌드한 뒤에 한 일

넣어 둔 `.a` 는 빌드가 낸 그대로가 아니다. 빌드한 컴퓨터의 폴더 경로가 디버그 정보와 묶음 속 파일 이름에 남아서 걷어 냈다 (2026-12-12). 코드와 심볼은 그대로다.

1. 디버그 정보에 든 이전 저장소 이름 3곳을 같은 길이의 다른 글자로 바꿨다. 2번에서 그 자리까지 걷혀 지금 파일에는 남은 것이 없다.
2. 세 목적 파일을 꺼내 NDK 의 `llvm-strip --strip-debug` 로 디버그 정보를 걷었다.
3. 경로가 붙어 있던 목적 파일 이름을 `wuffs-v0.4.o`, `ghostty-vt-static_zcu.o`, `compiler_rt.o` 로 줄여 `llvm-ar rcsD` 로 다시 묶었다.

새로 빌드하면 2·3 을 다시 하고, `strings` 로 빌드한 컴퓨터의 경로가 없는지 본다.

`-Dlib-version-string` 은 cherry-pick 판을 구별하려고 붙인다 (`ghostty_build_info` 가 `1.0.2+pocketop.1` 을 돌려준다). 바탕이나 더한 commit 이 바뀌면 `pocketop.N` 을 올린다.
시험: 같은 트리에서 `zig build test-lib-vt -Dsimd=false -Dtest-filter='storage limit'`, `-Dtest-filter=reflow`.
