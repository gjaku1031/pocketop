# 0008. 데스크탑 한글은 앱이 조합하고 pocketop-ime 가 넣는다

- 상태: 채택 (2026-11-27)

## 배경
한글 조합은 폰 터미널과 게임 스트리밍에도 있어야 해서 앱이 이미 한다. 데스크탑에 입력기(fcitx5)를 따로 두면 조합하는 곳이 둘이 된다. Chrome 은 Wayland text-input 만 써서 D-Bus 입력기로도 돌아갈 수 없다.

## 결정
- 한/영 전환과 두벌식 조합은 앱의 `HangulComposer` 하나가 한다. 폰 터미널과 데스크탑이 같다.
- 게스트의 `pocketop-ime`(`guest/assets/linux/pocketop-ime`, DroidDeck 의 `droiddeck-ime` 구조)가 KWin 의 입력기 자리(`zwp_input_method_v1`)에 앉는다. 앱이 보낸 조합 글자를 `preedit_string`, 완성 글자를 `commit_string` 으로 넣는다.
- 제어는 게스트의 `/run/pocketop/pocketop-ime.sock` 으로 하고 앱은 relay 를 지나 붙는다 ([규약](../avf/PROTOCOL.md)). `C`(확정)는 답을 기다려, 뒤따르는 키보다 먼저 들어가게 한다. 누름 뒤의 글자도 KWin 이 그 누름까지 왔다는 답을 기다린다 (`gui/InputOrder`, [F-55](../FINDINGS.md#f-55), 2026-12-31).
- 입력란이 있는지는 `/run/pocketop/pocketop-ime.active` 의 번호로 안다. 없으면 키를 그대로 보낸다. 번호가 바뀌면 조합기를 비운다.
- 막 열린 KDE 앱 메뉴는 입력란으로 친다. 첫 글자 전에 검색칸의 단축키(Ctrl+F)를 보내 포커스를 받게 한다. 이미 입력란에 들어간 글을 지우고 바꾸는 일은 하지 않는다 ([F-171](../FINDINGS.md#f-171), 2026-12-14).
- 포커스가 떠나거나 마우스를 누르기 전에는 조합 중인 글자를 먼저 확정한다.

## 결과
모든 Wayland 입력란에서 같게 돈다. fcitx5 는 쓰지 않는다. 한자 변환은 없고, 한글 밖의 조합 입력은 지원하지 않는다 (결정 73).
