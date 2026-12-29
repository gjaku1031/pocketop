# 0024. 게스트는 공식 Ubuntu base 를 폰에서 받아 패치한다

- 상태: 채택 (2026-11-30). 설치 화면은 결정 14·15, 데스크탑 구성은 **결정 60·93·112 로 대체됨** (순정 그대로, 브라우저는 앱이 깔지 않는다)

## 배경
APK 만으로 설치돼야 하고, 무엇을 어디서 받는지 분명해야 한다. APK 에 rootfs 를 넣으면 수백 MB 가 되고 우분투 패키지의 소스를 제공할 의무도 따라온다.

## 결정
1. **1단계, 최소 우분투** (`GuestInstall`)
   - Canonical 의 Ubuntu base 를 받는다. 주소·크기·sha256 은 APK 에 고정한다 (`GuestManifest`). 고정값을 바꿀 때 `tools/rootfs/verify-base.sh` 로 Canonical 의 서명을 확인한다.
   - 앱의 tar 리더(`TarExtract`)로 풀고 `ld.so`·`libc` 를 패치한다 ([0004](0004-glibc-patch-on-apt.md)).
   - `files/linuxfs.new` 에 만들어 이름을 바꾼 뒤, 게스트에서 `pocketop-guest-setup` 을 돌린다. 여러 번 돌려도 된다.
2. **2단계, 데스크탑** (`DesktopPack`)
   - 받는 곳은 `GuestManifest` 한 곳에 적고, 파일마다 둘 이상의 주소를 차례로 해 본다. 어디서 받든 고정한 sha256 과 같아야 쓴다. 12-28 에 상류의 GitHub 조직이 통째로 없어져 새 설치가 막혔다. 지금은 상류가 옮겨 간 GitLab 하나이고, 둘째 자리(우리 Release)는 비어 있다.
   - Mesa 의 deb 는 상류가 rc9 부터 따로 내지 않는다. 런타임 묶음(378MB) 안의 앞쪽에 들어 있어 앞 64MB 만 받아 꺼낸다 (`GuestManifest.DEBS`).
   - DroidDeck 의 데스크탑 팩을 판과 sha256 을 고정해 받는다. 이미 있는 파일은 덮지 않는다. dpkg 상태와 계정 파일은 `desktop_pack.py` 가 합친다.
   - 팩의 KWin·Mesa 는 `apt-mark hold` 로 묶는다.
   - Valve 의 테마·아이콘과 그것을 가리키는 설정은 풀지 않는다. 기본은 Breeze Dark 다.
   - DroidDeck 로고가 든 배경·글자 그림과 작업 표시줄을 바꾸는 스크립트도 풀지 않는다. 터미널은 팩의 Konsole 이다.
   - 브라우저는 깔지 않는다 (결정 105·112). 팩에서 풀린 Firefox 는 걷고, snapd 와 함께 다시 들어오지 않게 apt 규칙으로 막는다 (`removed_apps.py`).
   - 지우기(`pocketop-desktop-remove`)는 깔 때 적어 둔 패키지 목록으로 한다. 무엇이 남아야 하는지는 apt 가 정한다: 들어온 패키지를 저절로 깔린 것으로 표시하고 새로 생긴 autoremove 후보만 지운다. 목록을 적기 전에 깐 데스크탑은 따로 지울 수 없다.
3. **게스트 파일은 APK 가 맞춘다** (`GuestFiles`). APK 가 바뀐 뒤 처음 게스트를 띄울 때, 내용이 다른 파일만 바꾼다. 훅은 새 것으로 프로그램을 돌려 보고 될 때만 바꾼다.

## 무엇이 언제 바뀌나
| 무엇 | 언제 |
|---|---|
| 게스트 스크립트·훅·libpocketopgpu | APK 를 올린 뒤 다음에 켤 때 |
| 패키지나 설정이 바뀌는 갱신 | `guest-rev` 를 올리면 '우분투 갱신' 이 `pocketop-guest-setup` 을 다시 돌림 |
| 우분투 패키지 | 사용자의 `apt upgrade` |
| base·데스크탑 팩·DD-Turnip 의 새 판 | `GuestManifest` 를 고침. 새로 까는 사람만. DD-Turnip 은 깔린 폰도 바꾸되 `TurnipUpdate.KEPT` 의 판(1.8.0)은 그대로 둔다 |

## 알아 둘 것
- base 의 coreutils 는 uutils 다. 실행 파일 이름으로 명령을 가리는데 게스트는 모든 것을 `ld.so` 로 띄우므로 전부 죽는다. 그래서 첫 apt 로 GNU coreutils 를 깐다.
- `LOCPATH` 때문에 `locale-archive` 는 읽히지 않는다. 로캘은 폴더로 만든다 (`localedef --no-archive`).
- 훅은 절대 심링크를 만들 때 앱 데이터의 호스트 경로를 앞에 붙인다. 패키지 이름이나 rootfs 폴더가 바뀌면 그 링크를 고쳐야 한다.
- 데스크탑을 다시 설치해도 KDE·KWin 은 처음 깐 팩의 판에 머문다. 새 판으로 가려면 우분투를 새로 깐다.
- 바꾸기 전에 게스트 프로그램이 정말 끝났는지 `/proc` 으로 본다 (`GuestStop`). 남은 것이 있으면 바꾸지 않는다.
- 다시 설치할 때는 쓰던 rootfs 를 옆으로 치우고 바꾼다. 중간에 끊겨도 다음에 되돌리거나 마무리한다.
- `/etc/apt/apt.conf.d/50pocketop` 은 APK 가 덮는다. apt 설정을 바꾸려면 다른 이름의 파일을 더한다.
- 크기 (2026-12 기준): 1단계는 받기 약 100MB, 설치 뒤 약 340MB. 2단계는 받기 약 1.1GB(한국어는 번역까지 약 1.2GB, F-115), 설치 뒤 3.6GB 더.
