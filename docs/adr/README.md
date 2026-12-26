# 설계 결정 기록 (ADR)

- 번호는 이전 비공개 저장소의 것을 그대로 쓴다. 코드 주석과 기획서가 그 번호를 가리킨다. 빠진 번호는 옮기지 않은 것이다.
- 제품 결정은 [기획서](../PRD.md)가 앞선다. "결정 N" 은 그 안의 번호다.
- 본문의 "문라이트" 는 게임 스트리밍(Moonlight 호환) 기능의 코드 이름이다.
- 상태가 "대체됨" 인 것은 파일을 지웠다. 번호와 줄은 아래 표에 남고, 링크는 태그 `v0.6.0` 의 원문으로 간다 (`git show v0.6.0:docs/history/adr/<파일>`). 그 가운데 지금 코드가 아직 따르는 것은 [맨 아래](#대체됐지만-코드가-아직-따르는-것)에 있다. "일부 대체" 는 여기 남는다.

| 번호 | 무엇 | 상태 |
|---|---|---|
| [0001](0001-presentation-not-dex.md) | 모니터 출력은 DeX 가 아니라 Presentation | 채택 |
| [0002](0002-phone-as-stream-deck.md) | 폰 화면은 스트림덱 타일 | 채택 |
| [0003](0003-proot-free-guest.md) | 우분투를 proot 없이 앱 안에서 | 채택 |
| [0004](0004-glibc-patch-on-apt.md) | apt 뒤 glibc 다시 패치 | 채택 |
| [0005](0005-droiddeck-compositor.md) | DroidDeck 컴포지터를 별도 프로세스에서 | 채택 |
| [0006](0006-guest-gpu-path.md) | 게스트 GPU: zink → Turnip | 채택 |
| [0007](0007-audio-pipe.md) | 소리와 마이크 파이프 | 채택 |
| [0008](0008-desktop-hangul-ime.md) | 데스크탑 한글 | 채택 |
| [0009](0009-frames-to-monitor.md) | 모니터로 프레임 내기 (0009·0010·0019) | 채택 |
| 0010, 0019 | 프레임 내기의 뒤 결정 둘 | [0009](0009-frames-to-monitor.md) 에 합침 |
| [0012](0012-quality-gates.md) | 품질 관문 | 채택 |
| [0013](0013-update-token-pasted-on-phone.md) | 비공개 동안의 업데이트 토큰 | 끝남 (결정 132: 저장소 공개, 토큰 없앰) |
| [0016](0016-moonlight-embedded-artemis-apollo.md) | 게임 스트리밍과 자체 페이서 | 채택 |
| 0017 | 앱 안의 Tailscale | 옮기지 않음: 앱에서 뺐고, 집 밖의 통로는 공식 Tailscale 앱이 맡는다 |
| [0022](0022-public-release-signing-updates-ci.md) | 배포·서명·CI | 일부 대체 |
| [0023](0023-pocketop-backup-encrypted.md) | 암호화한 백업 하나 | 채택 |
| [0024](0024-official-base-patched-on-phone.md) | 공식 Ubuntu base 를 폰에서 패치 | 일부 대체 |
| [0025](0025-monitor-pacesetter-guest-adb.md) | 기준 화면을 모니터로 | 일부 대체 |
| [0026](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0026-settings-via-mcp-phone-hands-only.md) | 설정은 MCP 로 | 대체됨 |
| [0027](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0027-pocketop-mcp-server-in-app.md) | 앱 안의 MCP 서버 | 대체됨 (ADR-0070) |
| [0029](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0029-monitor-is-herdr-tui.md) | 모니터 터미널 | 대체됨 |
| [0030](0030-connect-race-resident-shell-process.md) | 꽂는 순간 120Hz | 채택 |
| [0031](0031-monitor-is-desktop-and-moonlight.md) | 모니터 앱과 그 사이의 전환 | 일부 대체 (결정 112: 앱이 브라우저를 깔지 않음) |
| [0033](0033-guest-binaries-same-ubuntu.md) | 게스트 바이너리를 빌드하는 우분투 판 | 채택 |
| [0034](0034-pocketop-notices-phone-modal.md) | Pocketop 알림: 사람의 답은 폰 모달에서만 | 채택 |
| [0035](0035-settings-screen-same-commands.md) | 설정 화면은 명령줄과 같은 명령을 부른다 | 일부 대체 (ADR-0070: MCP 대신 명령줄) |
| [0036](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0036-extension-engine-records-and-apt.md) | 확장 엔진의 기록과 apt 패키지 가르기 | 대체됨 (ADR-0069) |
| [0037](0037-input-read-in-shell.md) | 입력을 셸에서 읽기 | 채택 |
| [0038](0038-monitor-modal-same-queue.md) | 모니터 모달: 같은 요청의 줄, 모니터에서는 하기와 거절만 | 채택 |
| [0039](0039-two-channels-release-builds.md) | 안정판과 개발판은 둘 다 release 종류로 | 채택 |
| [0040](0040-keyboard-layout-from-glyphs-kwin-only.md) | 키보드 배열: 글자를 읽어 알아내고 데스크탑의 KWin 에만 | 채택 |
| [0041](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0041-extension-model-one-consent-gate.md) | 확장 모델: 가두지 않고, 사람의 허용 하나를 지나야 깔린다 | 대체됨 (ADR-0069) |
| [0042](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0042-extension-index-signed-branch.md) | 확장 목록: 원본은 main, 앱이 받는 것은 서명한 브랜치 | 대체됨 (ADR-0069) |
| [0043](0043-setup-guide-chains-existing-parts.md) | 설치 가이드: 누구에게 뜨는지, 알림을 묻는 때 | 채택 |
| [0044](0044-setup-guide-wireless-before-desktop.md) | 설치 가이드: 데스크탑 앞의 무선 디버깅, 자동 켜기 | 채택 |
| [0045](0045-widgets-engine-parts-and-layout.md) | 위젯: 선언 하나, 시간 규칙은 엔진 하나, 머리줄의 경고는 위젯이 아님 | 일부 대체 (ADR-0069: 오른쪽 칸은 정해진 구성, 머리줄 경고는 그대로) |
| [0046](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0046-extension-update-commit-and-services.md) | 확장의 업데이트와 서비스: "됐다" 는 파일 하나로, 띄울 것은 기록에서 | 대체됨 (ADR-0069) |
| [0047](0047-problem-report-allowlist-and-preview.md) | 문제 보고: 적힌 것만 담고, 가리고, 보인 그대로 | 채택 |
| [0048](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0048-extension-asks-caller-from-process.md) | 확장의 부탁과 MCP 소켓: 누가 불렀는지는 프로세스의 조상에서 | 대체됨 (ADR-0069·0070) |
| [0050](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0050-extension-actions-and-settings.md) | 확장의 타일과 설정: 명령은 엔진의 기록에서, 값은 게스트 파일 하나, apply 는 끝날 때까지 남긴다 | 대체됨 (ADR-0069) |
| [0051](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0051-themes-phone-values-desktop-copies.md) | 테마: 폰 화면은 값으로, 데스크탑은 파일의 사본으로, 배경화면은 바탕화면마다의 값으로 되돌린다 | 대체됨 (ADR-0069) |
| [0052](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0052-extensions-return-after-ubuntu-changes.md) | 우분투가 바뀐 뒤의 확장: 장부와 묶음을 폰에 두고, 한 번 묻고 그 판 그대로 다시 깐다 | 대체됨 (ADR-0069) |
| [0053](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0053-market-compares-desk-orders.md) | 마켓: 견준 한 장, 시킨 일은 하나, 깔 때는 지금 목록에서 다시 | 대체됨 (ADR-0069) |
| [0054](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0054-app-features-switch-in-app-settings.md) | 앱에 든 기능의 켜짐: 깔림은 앱 설정이 쥐고, 판정은 한 곳 | 대체됨 |
| [0055](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0055-agent-extension-requests.md) | Claude 가 청한 확장 일: 물을지는 확장 쪽이, 묻지 않은 일은 알림에 | 대체됨 (ADR-0069·0070) |
| [0056](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0056-crash-reports-consent-and-stack-only.md) | 크래시 자동 보고: 사람이 켠 동의, 스택만, 하루 한도 | 대체됨 (결정 115: 크래시 자동 보고 없앰) |
| [0057](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0057-files-that-stay-after-removal.md) | 확장을 지워도 남는 파일: 따로 선언하고, 엔진은 손대지 않는다 | 대체됨 (ADR-0069) |
| [0058](0058-favourite-tiles-written-on-the-phone.md) | 즐겨찾기 타일: 쓰는 길은 폰의 화면 하나, 할 일은 앱이 알고 우분투의 일은 스크립트 하나 | 일부 대체 (ADR-0070: 명령으로도 만든다) |
| [0059](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0059-extension-assets-after-consent.md) | 확장이 따로 받는 파일: 허용한 뒤에 앱이 받고, 앱과 엔진이 저마다 견준다 | 대체됨 (ADR-0069) |
| [0060](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0060-extension-desktop-wallpaper-by-engine.md) | 확장이 거는 모니터 배경: 선언하면 엔진이 걸고, 걷을 때 앞의 것으로 | 대체됨 (ADR-0069) |
| [0061](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0061-search-box-app-feature-for-official.md) | 모니터 검색창: 앱에 든 기능이고 공식 확장만 켠다, 키는 앱이 가로채고 클립보드 기록은 메모리에만 | 대체됨 (0.5.6 에서 검색창을 뺐다) |
| [0062](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0062-widget-pack-and-desktop-cards.md) | 위젯 묶음은 깔 때 한 번 배치를 바꾸고, 바탕 위 위젯은 막대와 같은 길로 그린다 | 대체됨 (ADR-0069) |
| [0063](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0063-alert-targets.md) | 알림의 대상: 확장이 적고, 사람이 시킨 에이전트가 끈다 | 대체됨 (ADR-0069) |
| [0064](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0064-extensions-made-in-ubuntu.md) | 우분투의 Claude 가 만든 확장: 새 출처 `made`, id 는 `my.*`, 폴더는 한 번 떠서 그 사본만 본다 | 대체됨 (ADR-0069) |
| [0065](0065-retired-guest-files-by-hash.md) | 물러난 게스트 파일: 낸 적 있는 내용의 해시로 우리 것인지 가리고, 앱이 지운다 | 채택 |
| [0066](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0066-server-agents-use-mcp.md) | 서버의 에이전트도 MCP 를 쓴다: 개발자 옵션 하나, 앱이 여는 ssh 통로 (0.5.6 개정) | 대체됨 (ADR-0070) |
| [0067](https://github.com/gjaku1031/pocketop/blob/v0.6.0/docs/history/adr/0067-one-starter-and-taking-over.md) | 공식 확장을 '스타터' 하나로, 옛 확장은 엔진이 이어받는다 (`replaces` 여럿 → 하나), 파일로 깐 확장도 MCP 를 받는다 | 대체됨 (ADR-0069) |
| [0068](0068-old-name-removed.md) | 이전 이름을 걷어낸다: 별칭 없이 바꾸고, 쓰던 폰은 앱이 한 번 옮긴다 | 일부 대체 (결정 120: 옛 백업을 읽지 않음) |
| [0069](0069-app-features-and-ubuntu-features.md) | 앱의 기능과 우분투의 기능: 마켓과 확장 엔진을 없앤다 | 채택 |
| [0070](0070-command-line-and-grades.md) | MCP 대신 명령줄 `pocketop` 하나, 등급 넷, 모든 기능은 명령으로 | 채택 |
| [0071](0071-wine-one-prefix-and-wrapper.md) | Wine 은 앱 기능: `wine` 감싸개 하나, 윈도우 폴더는 `~/.wine` 하나 | 채택 |
| [0072](0072-screen-command-feature-and-comments.md) | 화면 → 명령 → 기능의 한 방향, 기능별 패키지, 공부하는 사람이 읽는 주석 | 채택 (결정 2 하지 않음) |
| [0073](0073-shell-worker-resident.md) | 일꾼 상주: 꽂힌 동안의 셸 일(메모리 정리·기준 화면·폰 사용량)을 셸 uid 의 상주에게 정해 둔 일로만 | 채택 |
| [0074](0074-resident-doors-keystore-signature.md) | 상주 셋의 문: 토큰 대신 Android Keystore 서명으로 앱만 닿게 좁힌다 | 채택 |
| [0075](0075-back-off-unstable-refresh-rate.md) | 못 버티는 고주사율에서 스스로 물러나기: 이어서 두 번이면 절반이나 선호 모드로, 모니터마다 기억 | 채택 |
| [0076](0076-debug-settings-may-be-hidden.md) | 디버깅 설정값이 앱에 가려질 수 있다: 0 을 "꺼짐" 이 아니라 "모름" 으로 읽고, 상주에게 묻거나 물러나며 붙어 본다 | 채택 |
| [0077](0077-appimage-unpacked-once.md) | AppImage 는 실행기를 돌리지 않고 한 번 풀어 두고 연다 | 채택 |
| [0078](0078-phone-files-in-ubuntu.md) | 우분투에서 폰 파일 쓰기: 늘 가리고, 켰을 때 사용자가 쓰는 프로그램에만 보인다 | 채택 |
| [0079](0079-clipboard-watch-while-behind.md) | 폰에서 다른 앱을 쓰는 동안 복사한 글은 셸의 상주가 읽어 준다 | 채택 |
| [0080](0080-phone-screen-off.md) | 폰 화면만 끄기: 패널은 셸이 끄고, 되살리기는 지킴이 프로세스·일꾼 상주·앱의 세 겹 | 채택 |
| [0081](0081-phone-as-second-output.md) | 폰 화면은 KWin 의 둘째 출력으로: 켠 적 있는 폰에서만 출력 둘, 배치는 KDE, 마우스 넘김은 앱 | 채택 |
| [0084](0084-fixed-kwin-package.md) | KWin 의 버퍼 누수: 상류의 고침 하나를 얹은 `libkwin6` 를 우리가 지어, 아는 판일 때만 바꾼다 | 채택 |
| [0085](0085-guest-video-decode.md) | 우분투 영상의 하드웨어 해독 | 채택 |

새 ADR 은 빈 번호 가운데 가장 큰 것 다음을 쓴다. 되돌리기 어렵거나, 코드만 봐서는 까닭을 알 수 없는 결정만 적는다.

## 대체됐지만 코드가 아직 따르는 것

- **0026**: 홈에는 그 자리에서 손으로 누를 것만 둔다. 사람이 알아야 할 상태는 폰 머리줄의 짧은 글로 보인다 (`headline/PhoneHeadline`). 카메라·마이크는 런타임 권한이라 안드로이드 권한 창으로 묻는다 (`screen/guide/PermissionRows`).
- **0029**: 모니터 터미널은 없다. 앱이 연 로컬 셸은 폰 터미널에서만 보인다 (`screen/terminal/PhoneTerminal`).
- **0055**: 폰 확인창은 한 번만 뜬다. 스스로 묻는 명령을 위한 예외(`Command.asksItself`)는 쓰는 명령이 없어져 0.7.0 에서 없앴다.
- **0056**: 죽는 순간에는 스택만 담은 파일 하나를 쓴다. 0.6.0 부터 보내지 않고 문제 보고에만 담는다 ([0047](0047-problem-report-allowlist-and-preview.md)).
- **0063 결정 3**: 알림 목록에 낼 글은 메모리에만 둔다. 남이 쓴 글이라 파일과 로그에 남기지 않는다 (`notify/SideAlerts`).
- **0064 결정 6**: 본인 확인이 없는 '허용'(`ALLOW`)도 폰에서만 끝난다. 모니터의 입력은 같은 uid 의 게스트가 흉내 낼 수 있다 ([0038](0038-monitor-modal-same-queue.md)).
