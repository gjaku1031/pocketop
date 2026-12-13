# Pocketop

[English](README.md)

안드로이드 폰에 모니터를 꽂아 컴퓨터처럼 쓰는 앱이다. 모니터에는 우분투 데스크탑(KDE Plasma)이 뜨고, 폰은 조작판이 된다.

**만드는 중이다.** 아직 공개한 판이 없다. 화면 사진과 확인한 기기 표는 첫 공개 전에 채운다.

## 하는 일

- **모니터에 데스크탑**: 루트도 proot 도 없이 앱 안에서 우분투가 돈다. Adreno 폰은 GPU 가속이 된다.
- **폰은 조작판**: 타일, 폰 터미널, 카메라·마이크·소리 조절.
- **고주사율**: 외부 모니터를 60Hz 로 묶는 폰이 있다. 방법이 알려진 폰에서는 120Hz 넘게 낸다.
- **게임 스트리밍**: Apollo 를 돌리는 Windows PC 에서 받는다 (Moonlight 호환).
- **앱 안의 MCP 서버**: 우분투의 도우미가 설정을 바꾸고 로그를 읽는다. 위험한 일은 폰에서 허용해야 돈다.
- **확장과 마켓**: 우분투에서 도는 기능을 골라 깔고, 올리고, 지운다. [만드는 법](extensions/README.ko.md).

앞으로 할 일은 [기획서](docs/PRD.md) 에 있다.

## 집 밖에서 쓰기

ssh 로 내 컴퓨터에 붙거나 게임 스트리밍을 하려면 폰과 그 컴퓨터가 서로 닿아야 한다. 집 밖에서는 VPN 앱으로 둘을 같은 망에 넣는다. 예를 들어 [Tailscale](https://tailscale.com/download) 을 폰과 컴퓨터에 깔고 같은 계정으로 로그인한 뒤, Tailscale 이 준 주소로 붙는다. Pocketop 에서 켤 것은 없고, 다른 VPN 도 된다.

## 필요한 것

- Android 11 이상, arm64
- USB-C 화면 출력이 되는 폰과 모니터
- 영상이 되는 USB-C 케이블 (제품 설명에 '영상 출력' 이나 'DP Alt Mode' 가 있는 것. 충전용 케이블로는 안 된다). HDMI 모니터면 영상이 되는 USB-C → HDMI 어댑터
- 우분투와 데스크탑이 들어갈 저장 공간 몇 GB
- 120Hz 와 화면 박자 맞추기에는 무선 디버깅

글자 입력은 **영어와 한국어만** 된다. 다른 한자권 언어의 입력기는 지원하지 않는다.

## 개인 정보

사용 통계를 보내지 않는다. 크래시 자동 보고는 앞으로 넣으며, 동의했을 때만 보낸다.

## 더 보기

- 빌드와 기여: [CONTRIBUTING.md](CONTRIBUTING.md)
- 보안 문제 알리기: [SECURITY.md](SECURITY.md)
- 구조·결정·문제 기록: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/adr/](docs/adr/README.md), [docs/FINDINGS.md](docs/FINDINGS.md)
- 라이선스는 [GPL-3.0](LICENSE) 이다. 가져온 코드의 출처는 [docs/third-party.md](docs/third-party.md) 와 [영어 README](README.md#where-the-code-comes-from) 에 있다.
