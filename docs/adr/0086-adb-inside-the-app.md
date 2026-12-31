# 0086. avf 판의 adb 는 앱 안에 담는다

- 상태: 채택 (2026-12-31)
  - avf 판에서 [ADR-0025](0025-monitor-pacesetter-guest-adb.md) 의 결정 2(adb 는 우분투 안에)와 PRD 결정 49 를 뒤집는다. 지금 판은 그대로다.

## 배경
- 지금 판은 우분투 안의 `adb` 로 이 폰의 무선 디버깅에 붙는다.
- avf 판은 순서가 거꾸로다. 가상 머신을 켤 권한(`MANAGE_VIRTUAL_MACHINE`, `USE_CUSTOM_VIRTUAL_MACHINE`)을 먼저 `pm grant` 로 받아야 우분투가 뜬다. 우분투가 없을 때 셸이 있어야 한다.
- 켜진 뒤에도 가상 머신은 다른 기계다. 그 안에서는 폰의 `127.0.0.1` 에 붙지 못한다.

## 결정
1. **AOSP 의 adb 를 안드로이드용으로 지어 APK 에 담는다** (`tools/adb-build/build.sh`, 판 37.0.1). 이름은 `libpocketop_adb.so` 다: 안드로이드는 APK 의 네이티브 라이브러리를 푼 폴더에서만 실행을 허락하고, `lib*.so` 만 푼다.
2. **adb 위의 것은 하나도 바꾸지 않는다.** 서버 하나를 앱 전용 폴더의 유닉스 소켓에 띄우는 것, 붙고 끊는 때(`PhoneLink`), 포트 찾기, 페어링, 답 읽기(`AdbCommands`)가 두 판에서 같다. 어느 프로그램을 어떻게 띄우는지만 `LocalAdb` 아래에서 `GuestAdb` 와 `AppAdb` 로 갈린다.
3. **키는 앱 전용 폴더에만 있다** (`files/pacesetter-adb`). 백업에 담지 않고, 로그에는 키도 페어링 코드도 적지 않는다. 지금 판과 달리 우분투 안의 프로그램은 이 키를 읽지 못한다.
4. **USB 는 빼고 짓는다.** 이 폰에만 붙는다. USB 기기와 에뮬레이터의 포트를 훑지 않고, libusb(LGPL)를 들이지 않는다.
5. **무선 디버깅은 되도록 꺼 둔다.** 있던 규칙이 그대로 돈다: 셸 상주가 다 뜨면 끄고, 상주를 다시 띄워야 하면 잠깐 켰다 끄고(`WirelessAutoOff`), 폰을 다시 켠 뒤에는 와이파이가 붙으면 한 번 켠다(`WirelessReturn`). 우분투가 떠 있는지와 상관이 없다.

## 하지 않은 것
- adb 규약을 자바로 쓰거나 자바 라이브러리를 들이기: 페어링에 쓰는 SPAKE2 가 안드로이드의 공개 API 에 없어 암호 라이브러리를 또 들여야 한다. 지금 판에서 겪고 고친 것([F-47](../FINDINGS.md#f-47))을 새 구현으로 다시 겪는다.
- Termux 가 지은 adb 담기: 라이브러리 여럿으로 갈려 있고 Termux 의 폴더를 찾는다.

## 결과와 주의
- APK 가 adb 만큼 커진다. 저장소에는 지은 파일을 두지 않는다. CI 는 `build.yml` 의 `apk-avf` job 에서 짓고 `tools/adb-build/` 의 해시로 캐시한다. 손으로 지은 avf 판에 담으려면 `tools/adb-build/build.sh build/adb` 가 낸 `arm64-v8a/libpocketop_adb.so` 를 `android/app/src/avf/jniLibs/arm64-v8a/` 에 둔다.
- adb 의 판을 올리면 `AdbCommands` 가 읽는 글(접속 실패의 두 꼴, `Post-handshake SSL_peek failed`, `Wrong password`)이 그대로인지 본다.
- 무선 디버깅을 처음 켜고 페어링하는 것은 사람의 손이 든다. 안드로이드에 다른 길이 없다.
- 허용한 적 없는 와이파이에서는 앱이 무선 디버깅을 켜도 안드로이드가 바로 끄고 "이 네트워크에서 허용" 창을 띄운다. 사람이 "항상 허용" 을 골라야 다음부터 앱이 혼자 켠다.
- 틀린 코드에 37.0.1 은 `protocol fault (couldn't read status message)` 로 답한다. 앱은 성공한 답만 성공으로 읽어 다시 짝지으라고 안내한다.
- 에뮬레이터(Android 16, x86_64 가 arm64 를 번역)에서 우분투 없이 페어링, 셸, `WRITE_SECURE_SETTINGS` 의 `pm grant`, 폰을 다시 켠 뒤 다시 붙기, 짝을 지운 것 알아채기를 확인했다. 가상 머신 권한 둘과 실제 폰은 아직이다.
