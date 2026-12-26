# Security

## Reporting a vulnerability

Please **do not open a public issue**. Use **Security → Report a vulnerability** on the GitHub page of this repository. Include the app version, the phone and Android version, and the steps. Remove personal data from logs.

Only the latest release is supported.

## What to look at

Pocketop holds more privileges than most apps. Problems in these places matter most:

- Another app on the phone reaching the guest, the command socket, the clipboard door, or the adb shell that Pocketop opens
- Debug commands being accepted while Developer options in Pocketop is off, or from another app instead of adb
- A risky command running without approval on the phone
- Secrets in logs, backups or exported files

By design, programs inside the Ubuntu guest run with the same permissions as the app. They can read the app's files and, when wireless debugging is paired, get an adb shell. Treat software you install in the guest as software you trust with the app. Reports about this alone are not vulnerabilities.

---

## 보안 문제 알리기

**공개 이슈로 올리지 않는다.** 이 저장소의 GitHub 화면에서 **Security → Report a vulnerability** 로 알린다. 앱 판, 기기와 안드로이드 판, 따라 할 순서를 적고, 로그의 개인 정보는 지운다. 가장 최근 판만 고친다.

게스트 우분투의 프로그램은 앱과 같은 권한으로 돈다. 앱의 파일을 읽을 수 있고, 무선 디버깅을 페어링했으면 adb 셸도 얻는다. 이것은 설계이므로 그 자체는 취약점으로 다루지 않는다.
