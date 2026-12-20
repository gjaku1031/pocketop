# 우분투에서 각자 하는 것

Pocketop 은 데스크탑, Wine, 알림, 폰 화면만 맡는다 ([ADR-0069](adr/0069-app-features-and-ubuntu-features.md)). 브라우저 같은 프로그램과 꾸미기는 쓰는 사람이 우분투에서 한다. 이 글은 그때 Pocketop 의 우분투라서 알아야 하는 것만 적는다. 앱은 여기 나오는 프로그램의 이름을 모르고, 이 파일들을 놓지도 지우지도 않는다.

## 우분투는 root 로 돈다

게스트의 사용자는 root 하나다. 그래서 Chromium 계열 브라우저(Chrome, Chromium, Brave, Edge 등)와 Electron 앱(VS Code 등)은 샌드박스 없이만 뜬다: 실행 줄에 `--no-sandbox` 가 있어야 하고, 없으면 "Running as root without --no-sandbox is not supported" 로 끝난다.

### Chrome 의 '지원되지 않는 명령줄 플래그 --no-sandbox' 경고 줄

Chromium 계열은 `--no-sandbox` 로 뜨면 창 위에 지원되지 않는 명령줄 플래그(`--no-sandbox`)라 안정성과 보안에 문제가 생긴다는 경고 줄을 띄운다. Electron 앱에는 이 줄이 없다. 끄는 길은 둘이다.

1. **실행 줄에 `--test-type` 을 더한다.** 그 실행 줄로 띄운 창에만 듣는다. 예: 홈의 실행 항목 `~/.local/share/applications/google-chrome.desktop` 의 `Exec=` 줄마다 `--no-sandbox --test-type`. 패키지의 항목(`/usr/share/applications/`)을 홈에 베껴 고치면 홈의 것이 이긴다.
2. **브라우저의 관리 정책으로 끈다.** 어느 길로 띄워도 듣는다. 정책 `CommandLineFlagSecurityWarningsEnabled` 를 `false` 로 둔다. 정책이 하나라도 있으면 브라우저 메뉴에 "조직에서 관리" 표시가 나온다.

   ```bash
   # Chrome (정책 폴더는 브라우저마다 다르다: Chromium 은 /etc/chromium/policies/managed, Brave 는 /etc/brave/policies/managed)
   mkdir -p /etc/opt/chrome/policies/managed
   printf '{"CommandLineFlagSecurityWarningsEnabled": false}\n' > /etc/opt/chrome/policies/managed/flag-warning.json
   # 되돌리기
   rm /etc/opt/chrome/policies/managed/flag-warning.json
   ```

   브라우저를 모두 닫았다가 다시 열어야 듣는다 (`chrome://policy` 에 보이면 된 것이다).

0.6.0 전에는 공식 확장(`chrome`, 뒤의 `starter`)이 1번처럼 홈의 실행 항목에 `--no-sandbox --test-type` 을 적어 두었다. 확장을 없앤 뒤로는 사람이 고친다.
