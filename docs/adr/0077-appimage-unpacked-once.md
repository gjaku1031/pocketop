# 0077. AppImage 는 실행기를 돌리지 않고 한 번 풀어 두고 연다

- 상태: 채택 (2026-12-22, 0.7.0)

## 맥락
- AppImage 는 제 안의 squashfs 를 FUSE 로 붙여서 돈다. 폰의 우분투에는 FUSE 가 없어, 내려받은 파일을 두 번 눌러도 아무 일이 없었다.
- 공식 실행기(2형)는 정적 프로그램이다. 게스트의 경로는 `LD_PRELOAD` 훅이 바꾸는데 정적 프로그램에는 실리지 않는다 ([ADR-0003](0003-proot-free-guest.md), [UPSTREAM](../UPSTREAM.md)). 실행기는 안드로이드의 진짜 경로만 보므로 `/tmp` 에 풀 수도, 푼 `AppRun` 의 `/bin/bash` 나 `ld.so` 를 찾을 수도 없다.
- 표준의 파일 형식 `application/vnd.appimage` 는 실행 파일의 한 갈래(`application/x-executable`)다. KDE 는 실행 파일이면 연결된 프로그램을 부르지 않고 스스로 띄우거나, 띄우기를 막는다 (우분투 26.04 의 `kde-open` 은 "launching executables is not allowed in this context").

## 결정
1. **`/usr/local/bin/pocketop-appimage` 하나가 묻고, 풀고, 돌리고, 메뉴에 넣고 뺀다.** 파일 관리자·`xdg-open`·명령 `pocketop appimage open` 이 모두 같은 창으로 묻는다. 열 때마다 묻는다. 메뉴에 넣은 것은 사람이 고른 것이라 묻지 않는다.
2. **푸는 것은 우분투의 `unsquashfs`** (`squashfs-tools`, 데스크탑 팩에 들어 있다). squashfs 의 자리는 실행기 ELF 의 끝으로 셈한다. 묻기 전에는 파일의 코드가 하나도 돌지 않고, 실행 권한도 필요 없다.
3. **파일 형식을 따로 둔다** (`application/x-pocketop-appimage`, 실행 파일의 갈래가 아님, 표준보다 앞섬). KDE 는 이 형식을 문서처럼 다뤄 실행 권한과 상관없이 우리에게 넘긴다. KDE 의 실행 물음과 겹치지 않는다.
4. **푼 것은 `~/.local/share/pocketop/appimages` 에 두고 다시 쓴다.** 폴더 이름에 파일의 크기·시각·앞뒤 내용으로 만든 표가 들어가, 파일이 바뀌면 새로 푼다. 임시 이름으로 풀고 다 되면 이름을 바꾼 뒤 기록을 쓴다: 기록이 가리키지 않는 폴더는 끊긴 것이라 다음에 풀 때 지운다.
5. **`Exec` 은 옮기지 않는다.** 메뉴 항목의 `Exec` 에는 우리 명령과 id 만 적고, 안의 desktop 파일이 요구하는 실행 옵션은 돌릴 때 읽어 셸 없이 인자로 넘긴다. 옮기는 값은 한 줄로 다듬는다. 아이콘·desktop 파일·`AppRun` 은 푼 폴더 밖을 가리키는 링크면 쓰지 않는다.
6. **`APPIMAGE` 환경 변수를 주지 않는다.** 스스로 업데이트하는 프로그램은 그 경로의 파일을 바꾸고 다시 띄우는데, 게스트에서는 그 파일이 바로 뜨지 않는다.
7. **1형과 squashfs 가 아닌 것(DwarFS 등)은 이유를 말하고 멈춘다.** 1형은 ISO 라 권한과 링크를 살려 풀 도구가 데스크탑에 없고, arm64 로 나온 것이 드물다.

## 버린 것
- **게스트 환경에 `APPIMAGE_EXTRACT_AND_RUN=1` 두기** (터미널의 `./x.AppImage`): 위의 까닭으로 공식 실행기에는 듣지 않는다. 듣는 실행기가 있어도 돌릴 때마다 수백 MB 를 `/tmp` 에 풀고, 모든 프로그램의 환경에 남는다. 터미널에서는 `pocketop appimage open <파일>` 이나 `xdg-open <파일>` 로 연다. 훅이 정적 프로그램의 경로를 다루게 되면(UPSTREAM 의 지켜볼 것) 다시 본다.
- **AppImage 의 `--appimage-extract` 로 풀기**: 사람이 고르기 전에는 돌릴 수 없고, 같은 정적 실행기의 문제에 기댄다.
- **`libappimage`·AppImageLauncher 들이기**: 앞의 것은 메뉴 항목만 만들고 돌리지 못한다. 뒤의 것은 `binfmt_misc` 와 FUSE 에 기댄다.
- **메뉴에서 띄울 때 파일이 바뀌었는지 보기**: 바뀐 파일을 묻지 않고 돌리게 된다. 새 파일을 한 번 열면 메뉴 항목도 새것을 띄운다.

## 결과
- 푼 만큼 자리를 더 쓴다 (AppImage 의 2~4배). `pocketop appimage list` 가 크기를 보이고 `remove` 로 지운다. 홈에 있어 백업에도 들어간다.
- 특정 프로그램의 이름이나 고침은 없다. 만든 곳이 desktop 파일에 `--no-sandbox` 를 적지 않은 Chromium 계열 프로그램은 뜨지 않는다 (게스트는 root, [우분투에서 각자 하는 것](../UBUNTU.md)). 그때 끝 코드를 창으로 알린다.
- 시험: `tools/rootfs/appimage-test.py` (가짜 AppImage, CI), `tools/rootfs/appimage-kde-test.sh` (진짜 KDE 의 열기와 창, docker, 손으로).
