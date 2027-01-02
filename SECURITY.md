# Security

## Reporting a vulnerability

Please **do not open a public issue**. Use **Security → Report a vulnerability** on the GitHub page of this repository. Include the app version, the phone and Android version, and the steps. Remove personal data from logs.

Only the latest release is supported.

## What to look at

Pocketop holds more privileges than most apps. Problems in these places matter most:

- Another app on the phone reaching the virtual machine, the command socket, the clipboard door, or the adb shell that Pocketop opens
- A program in the Ubuntu virtual machine reaching the app's files, the adb key, or phone files while that switch is off
- Another device reaching Ubuntu without the approval that `port open` asks for
- Debug commands being accepted while Developer options in Pocketop is off, or from another app instead of adb
- A risky command running without approval on the phone
- Secrets in logs, backups or exported files

By design, programs inside Ubuntu can use what the app offers to the virtual machine: the `pocketop` commands (each with its grade), the clipboard, the microphone and camera while they are turned on, the network, and your phone files if you turn that switch on. Ports that Ubuntu listens on open on the phone's `localhost`, where other apps on the phone can reach them. Treat software you install in Ubuntu as software you trust with these. Reports about this alone are not vulnerabilities.

---

## 보안 문제 알리기

**공개 이슈로 올리지 않는다.** 이 저장소의 GitHub 화면에서 **Security → Report a vulnerability** 로 알린다. 앱 판, 기기와 안드로이드 판, 따라 할 순서를 적고, 로그의 개인 정보는 지운다. 가장 최근 판만 고친다.

우분투는 가상 머신에서 돌아 앱의 파일과 adb 키에 닿지 못해야 한다. 닿는 길을 찾았으면 알린다. 앱이 가상 머신에 내주는 것은 쓸 수 있다: 등급이 붙은 `pocketop` 명령, 클립보드, 켜 둔 마이크와 카메라, 네트워크, 스위치를 켰을 때의 폰 파일. 우분투가 듣는 포트는 폰의 `localhost` 에 열려 폰의 다른 앱도 닿는다. 이것은 설계이므로 그 자체는 취약점으로 다루지 않는다.
