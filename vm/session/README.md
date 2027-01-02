# vm/session: 데스크탑의 세션에서 도는 것

기능마다 폴더 하나다. `vm/system/build.sh` 가 여기 있는 폴더를 모두 initrd 에 담는다. 새 폴더를 만들면 그 스크립트를 고치지 않아도 들어간다.

| 폴더 | 무엇 | 앱 쪽 |
|---|---|---|
| `clip/` | 클립보드 데몬 `pocketop-clip` | `gui/DesktopClip` |
| [`camera/`](camera/README.md) | 폰의 카메라를 `/dev/video0` 으로 보이는 데몬 `pocketop-camera` | `camera/` |
| `ime/` | 한글 입력기, 앱 메뉴를 알리는 KWin 스크립트, 자판 배열 넣기. 지금 판과 같은 파일이라 `guest/assets/linux/` 를 가리키는 링크다. `user-units/` 의 것은 가상 머신에만 있다: KWin 이 우리 자판의 키를 입력기에 주지 않게 한다 (F-193) | `gui/ImeLine`, `gui/DesktopMarks`, `gui/DesktopSetting` |
| `net/` | 우분투의 주소로 바로 들어오는 연결을 막는 방화벽, 폰의 네트워크가 바뀐 뒤 살피기 ([README](net/README.md)) | `net/` |
| `phone/` | 폰의 화면을 둘째 모니터로 쓰는 동안 KWin 이 두 화면을 어떻게 놓았는지 알리는 `pocketop-screens`. 데몬이 아니다: 앱이 그동안만 돌린다. 모니터가 바뀌면 배율도 맞춘다 | `gui/LayoutFeed`, `gui/MonitorScale` |
| `video/` | 영상을 폰의 칩으로 풀지 정하는 `pocketop-video`: 앱이 데스크탑을 켜기 직전에 부른다. 드라이버는 [`vm/video/`](../video/README.md) 가 짓는다 | `gui/GuestVideo` |
| `cursor/` | 커서의 모션 블러를 켜고 끄고 재는 `pocketop-cursor-blur`. KWin 만 새로 뜨면 데스크탑의 감시(`../system` 의 `pocketop-desktop watch`)가 불러 다시 싣고, KWin 이 스스로 잇달아 죽으면 그만둔다. 효과는 [`vm/kwin/`](../kwin/README.md) 가 짓는다 | `gui/DesktopSetting`, `guest/CursorBlur` |
| `import/` | 홈을 들여오고 내보내는 `pocketop-home`: 백업에서 옮겨 오기, 이 판의 백업, 꾸러미 깔기 | `backup/HomeTool` |

앱과 주고받는 바이트는 [PROTOCOL.md](../../docs/avf/PROTOCOL.md) 의 "세션의 데몬".

## 폴더 안의 자리

| 자리 | 게스트에서 | |
|---|---|---|
| `payload/` | `/run/pocketop/` | 앱을 갱신하면 늘 새것이다. 프로그램은 `payload/bin/` |
| `units/` | `/run/systemd/system/` | root 의 유닛. 켤 때 뜨는 것은 `multi-user.target.d/` 의 `Wants=` 로 |
| `user-units/` | `/run/systemd/user/` | `ubuntu` 의 유닛. 데스크탑과 함께 뜨는 것은 `plasma-workspace.target.d/` 의 `Wants=` 로 |
| `disk/` | `/` | 우분투의 디스크에 적는다. 사람이 고친 것은 그대로 둔다. 여기서 지워도 디스크에는 남으므로 사람이 바꿀 수 있어야 하는 설정만 둔다 |

## 시험

```sh
python3 vm/session/clip/test.py          # 가짜 KWin 과 가짜 앱. 40초, CI 도 돈다
python3 tools/ci/pocketop-ime-test.py    # 입력기
python3 vm/session/phone/test/test.py    # 가짜 KWin. 1초, CI 도 돈다
vm/session/phone/desktop-test.sh         # 둘째 모니터를 QEMU 의 KDE 에서 꽂고, 돌리고, 뺀다. 20분. 러너에서는 vm-system.yml 의 phone
vm/session/phone/desktop-test.sh monitor # 첫째 모니터를 다른 크기로 바꿔 꽂는다. 30분
vm/session/ime/test/run.sh               # 한글을 진짜 KWin 에서 Qt 와 GTK4 의 입력란에. 데스크탑의 꾸러미로 이미지를 만든다. docker, 1분
vm/session/import/test.sh                # 지어낸 백업을 진짜 relay 로 옮기고, 뜨고, 되돌린다. docker, 3분
vm/session/import/desktop-test.sh        # 같은 것을 QEMU 의 KDE 와 ext4 에서, 전원도 끊어 본다. 러너에서는 vm-system.yml 의 home
```

진짜 KWin 과 Plasma 에서 보는 것은 `test/run.py` 의 `session(vm)` 이다. 데스크탑이 떠 있는 QEMU 의 가상 머신에서 앱 노릇을 한다: Kate 와 Konsole 에 한글과 키를 번갈아, 섞어, 입력기가 멎은 사이에 치고, 앱 메뉴의 검색칸, 자판 배열, 클립보드(글, 비밀번호와 Klipper 의 기록, 넘기지 않는 그림), 데스크탑을 껐다 켤 때를 본다.
