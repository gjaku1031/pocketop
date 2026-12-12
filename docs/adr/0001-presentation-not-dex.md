# 0001. 모니터 출력은 DeX 가 아니라 Presentation 으로 직접 그린다

- 상태: 채택 (2026-11-26)

## 배경
- DeX 를 끈 삼성 폰에서 외부 모니터는 다른 앱의 화면을 받지 않는다. `am start --display` 는 "display that cannot host tasks" 로 실패한다.
- `force_desktop_mode_on_external_displays` 같은 우회도 안 된다. 재부팅하면 삼성이 되돌린다.

## 결정
앱 하나가 `android.app.Presentation` 으로 모니터에 직접 그린다.

## 결과
- 다른 안드로이드 앱은 모니터에 띄울 수 없다. 필요한 기능은 앱 안에 넣는다 (우분투 데스크탑, 게임 스트리밍).
- DeX 가 켜지면 모니터를 가져가고 우리 Presentation 을 멈춘다. DeX 자동 시작을 꺼야 한다 (결정 57).
- 모니터가 60Hz 로만 붙던 한계는 [0030](0030-connect-race-resident-shell-process.md) 으로 풀렸다.
