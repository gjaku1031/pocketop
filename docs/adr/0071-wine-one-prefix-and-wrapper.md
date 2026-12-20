# 0071. Wine 은 앱 기능: `wine` 감싸개 하나, 윈도우 폴더는 `~/.wine` 하나

- 상태: 채택 (2026-12-20, 0.6.0). 사용자 결정(폴더 하나, '여는 중' 은 폰)과 기술 결정. 기획서 결정 116. 결정 107 의 프로그램마다 폴더와 능력 `wine` 을 바꾼다

## 맥락
- 0.5.6 에서 Wine 은 앱 기능이 되었지만(결정 107), 실행 명령 `pocketop-wine` 은 카카오톡 확장이 쓰라고 만든 것이었다. 프로그램마다 윈도우 폴더를 따로 주고, Wine 의 바로가기 만들기(winemenubuilder)를 꺼 두었다.
- 그래서 사람이 `.exe` 를 그냥 깔면 앱 메뉴 항목·아이콘·창 짝짓기가 생기지 않았다. 확장 `kakaotalk` 은 이 셋을 카카오톡 하나에만 손으로 채웠다. 맨 Wine(`/usr/bin/wine`)으로 깔면 메뉴는 생기지만 한글 입력·글꼴·트레이 같은 Pocketop 설정이 붙지 않았다.
- 마켓이 없어지면(ADR-0069) 카카오톡의 손질도 없어진다. 프로그램 이름을 모르는 일반 고침이 필요하다.

## 결정
1. **`wine` 명령 자체를 감싸개로 덮는다** (`/usr/local/bin/wine`, 게스트 PATH 에서 `/usr/bin` 보다 앞). 감싸개가 Pocketop 설정을 입히고 `/usr/bin/wine` 을 부른다. `.exe` 두 번 누르기, 메뉴 항목, 터미널의 `wine` 이 모두 같은 설정을 얻는다.
2. **winemenubuilder 를 켜고 파일 연결만 끈다.** 메뉴 항목·아이콘·창 짝짓기는 상류 Wine 이 하는 대로 생긴다. '다음으로 열기' 연결은 만들지 않는다. 바탕화면 바로가기는 만들지 않는다.
3. **윈도우 폴더는 `~/.wine` 하나다** (상류 기본). `WINEPREFIX` 를 주면 그 폴더를 쓴다. 트레이·그림 붙여넣기·창 앞으로 부르기를 돕는 프로그램은 프로그램마다가 아니라 폴더마다 하나 띄운다.
4. **Wine 을 직접 빌드하지 않는다.** Hangover 를 공식 Release 에서 받는 길(결정 107)을 그대로 쓰고, 상류 밖의 패치가 하던 일은 도우미로 한다. 상류가 푼 것은 상류 것을 가져오고 우리 것을 뺀다.
5. **기본값**: 그리기는 GPU(zink → Turnip), `POCKETOP_WINE_GPU=0` 이면 CPU (처음에는 CPU 로 정했다가 폰에서 GPU 가 확인되어 바꿨다, 아래 덧붙임), 앱 언어가 한국어일 때만 한국어 윈도우(글꼴 대체·한글 배열은 늘), Wine Mono·Gecko 는 끔 (감싸개의 `WINEDLLOVERRIDES=mscoree,mshtml=`: 폴더를 맞추는 wineboot 와 프로그램 실행 모두. 묻는 창이 뜨지 않는다).
   .NET 프로그램을 쓰려면 Wine 의 판에 맞는 `wine-mono-<판>-x86.msi` 를 <https://dl.winehq.org/wine/wine-mono/> 에서 받아 `wine msiexec /i wine-mono-<판>-x86.msi` 로 깔고, 그 프로그램은 `WINEDLLOVERRIDES= wine 프로그램.exe` 로 띄운다 (사람이 준 값은 감싸개가 그대로 둔다).
   감싸개 없이 맨 Wine(`/usr/bin/wine`)으로 부르면 처음 폴더를 만들 때 'Wine Mono 설치 관리자' 창이 뜬다: '취소' 를 누르면 Mono 없이 이어진다 (12-20 S24U, 감싸개를 잇기 전의 앞 판 Wine 에서. Windows 프로그램 준비가 감싸개를 잇는다).
6. **'여는 중' 은 폰 알림이다.** 처음 준비와 x86 번역으로 창이 늦게 뜨는 동안 데스크탑 구석이 아니라 폰에 알린다. 미리 데워 두지 않는다: 얻는 것은 1~2초이고 그동안 메모리를 늘 쥔다.
7. **옛 프로그램마다의 폴더는 옮기지 않는다.** 카카오톡은 문서 한 쪽으로 안내하고 새로 깐다.

## 버린 것
- **프로그램마다 폴더**: 깔기 전에 폴더 이름을 묻는 화면이 필요하고, 인터넷의 설명서·`winetricks` 와 어긋난다. "그냥 설치" 에 맞지 않는다.
- **`dpkg-divert` 로 `/usr/bin/wine` 을 옮겨 덮기**: 더 단단하지만 Hangover 의 업데이트·지우기와 얽힌다. `/usr/bin/wine` 을 절대 경로로 부르는 남의 스크립트는 감싸개를 건너뛴다: 받아들인다.
- **winemenubuilder 를 끈 채 우리가 메뉴 항목을 만들기**: 바로가기 읽기를 우리가 다시 짜야 한다.
- **Wine 을 미리 데우기**: 결정 6.

## 덧붙임 (12-20, PRD 결정 129)
- Wine 은 데스크탑의 일부가 되어 설정 › 우분투의 스위치와 `wine on`·`wine off` 가 없어졌다. 데스크탑 설치가 함께 깔고, 데스크탑이 있는데 Wine 이 없거나 모자란 폰은 'Windows 프로그램 준비'(`Job.WINE_FINISH`)가 맞춘다. 판정은 실제 상태(dpkg 의 Hangover, 감싸개 링크, FEX 표시)로 한다.
- 아래 결과의 "Wine 을 끌 때 함께 지운다" 는 이제 "데스크탑을 지울 때" 다.

## 결과
- 사람이 깐 어떤 윈도우 프로그램도 메뉴·아이콘·창 짝짓기·한글 입력을 얻는다. 카카오톡만의 코드가 앱에서 빠진다.
- 한 프로그램이 폴더를 망가뜨리면 같은 폴더의 프로그램이 함께 영향을 받는다.
- 트레이의 '끝내기' 는 폴더가 아니라 그 프로그램만 끝내도록 고쳐야 한다.
- `/usr/local/bin/wine` 은 `pocketop-` 이름이 아니므로 Wine 을 끌 때 함께 지운다.

## 구현 (0.6.0)
- 감싸개 `guest/rootfs/usr/local/lib/pocketop/wine/wine` (Python): 환경(Wayland·그리기·한글 배열·FEX 캐시·mimalloc·Qt 의 vblank 스레드 끄기 `WINEQT_D3D_NO_VBLANK_THREAD=1`, F-177) → 데스크탑에서 띄우는 부름이면 '여는 중' → 폴더 맞추기(표시 `.pocketop-wine`, 잠금으로 하나만) → x86 번역 캐시를 FEX 의 판에 맞춤 → 데스크탑에서 불렸으면 폴더의 도우미 → `exec /usr/bin/wine`.
  '여는 중' 을 맞추기 앞에 두는 것은 처음 준비(폰에서 1분쯤)가 가장 길어서다 (결정 6). 앱의 언어만 바뀌었을 때 그 폴더에 사람이 띄운 프로그램이 돌면 맞추지 않고 다음으로 미룬다 (맞추려면 모두 끝내야 한다).
  Wine 이 폴더에 복사한 제 파일을 패키지로 잇는 링크로 바꾸지 않는다: 설치 프로그램이 system32 의 dll 을 덮으면 링크 너머 `/usr/lib/wine` 의 파일이 바뀐다. 전에 만든 링크는 다음에 맞출 때 복사본이 된다.
  새 폴더를 맞추는 동안에는 winemenubuilder 를 끈다: 세션마다 처음 도는 `winemenubuilder -a -r` 이 파일 연결 끄기가 레지스트리에 들어가기 전에 '다음으로 열기' 항목을 만들었다 (컨테이너에서 6개).
- 폴더의 도우미 `tray.py` + `tray.exe` (소스 `guest/wine-tray/tray.c`): 아이콘의 이름은 tray.exe 가 알려 주는 실행 파일 이름. '끝내기' 는 tray.exe 가 그 프로세스의 창에 `WM_QUERYENDSESSION`·`WM_ENDSESSION` 을 보내고, 10초 뒤에도 남았으면 `taskkill /f`. 사람이 띄운 프로그램도 아이콘도 없이 60초가 지나면 끝나 wineserver 도 끝나게 한다. 남은 프로그램은 `/proc` 의 명령줄(윈도우 경로)과 환경의 `WINEPREFIX` 로 센다 (`programs.py`).
- '여는 중': 감싸개가 띄운 `opening.py` 가 1.5초 안에 창이 안 뜨면 `/run/pocketop/wine-opening/<번호>`(내용은 보일 이름)를 두고, KWin 에 `.exe` 창이 생기거나 프로그램이 끝나면(또는 180초) 지운다. 앱의 `wine/AndroidWineOpenings` 가 그 폴더를 지켜보며 낮은 중요도의 알림을 둔다. 터미널에서 띄운 것은 알리지 않는다.
- FEX: Hangover 의 FEX 꾸러미 둘 대신 공식 PPA 의 `fex-emu-wine` 2612.1 을 sha256 으로 고정해 받는다. 받는 곳은 Launchpad `+files` → PPA pool 차례다 (PPA 는 옛 판을 30일 뒤 지운다). 이 저장소의 Release 에는 올리지 않는다 (PRD 결정 127). 어디서도 받지 못하거나 해시가 다르면 Hangover 의 FEX 로 둔다: Wine 켜기는 그 때문에 실패하지 않고, 맞바꿈은 새 FEX 를 확인한 뒤 한 번의 apt 로 한다. 어느 것인지는 `/var/lib/pocketop/wine-fex` 와 `pocketop-wine-install --status` 에 보인다. 앱은 Hangover 의 FEX 로 둔 폰에서 다음 앱 판에 한 번 더 받아 본다 (`Job.WINE_FINISH`).
  공식 FEX 일 때만 `FEX_DISKCACHE=1`, `FEX_DISKCACHEANONCACHING=0`. 캐시는 폴더 안 `AppData/Local/fex-emu/DiskCache`, FEX dll 의 크기·시각이 바뀌거나 1 GiB 를 넘으면 비운다. 32비트는 Hangover 의 기본(wowbox64)을 그대로 둔다.
- 데스크탑이 도는 동안 앱이 Wi-Fi 멀티캐스트 잠금을 쥔다 (`gui/DesktopOwner.Port.running`). 같은 망의 기기 찾기(mDNS·SSDP)가 막히지 않게.
- 시험: `tools/rootfs/wine-script-test.sh`(감싸개·스위치, 1분), `wine-app-test.sh`(진짜 Hangover·FEX·KWin), `wine-tray-test.sh`, `wine-raise-test.sh`, `wine-paste-test.sh`.

## 덧붙임 (12-20, 그리기와 mimalloc)
- 결정 5 의 "그리기는 CPU" 를 GPU(zink → Turnip)로 바꾼다. 폰에서 Qt6·D3D 를 쓰는 x64 프로그램의 창이 zink 로 떴다. CPU 로 그리던 llvmpipe 는 CPU 이름을 보고 SVE 명령을 만드는데, 커널이 SVE 를 열어 주지 않는 폰(SM8650)에서는 GL 문맥을 만들자마자 SIGILL 로 죽었다 (Wine 없이 `es2gears_wayland` 도 같다). GL·D3D 를 쓰는 모든 Wine 프로그램이 해당한다.
- `POCKETOP_WINE_GPU=0` 이면 CPU 로 그린다. llvmpipe 는 `/proc/cpuinfo` 의 Features 에 `sve` 가 있을 때만, 아니면 softpipe(느리지만 죽지 않음). 데스크탑의 안전 모드가 준 llvmpipe 도 같은 규칙으로 바꾼다. 정석은 Mesa 의 llvmpipe 가 HWCAP 에 없는 SVE 를 끄는 것이다 (우리 Mesa 꾸러미에 고칠 거리).
- 감싸개가 `MIMALLOC_DISABLE_REDIRECT=1` 을 기본으로 준다 (사람이 준 값은 그대로). Wine 의 ucrtbase 에 `_msize_base`·`_expand_base`·`_recalloc_base` 가 없어 mimalloc-redirect 가 반만 걸리고, 할당기가 섞여 `mimalloc.dll` 에서 죽었다 (Wine 버그 56227 과 같은 갈래). Wine 의 ucrtbase 가 그 셋을 갖추면 뺀다.
