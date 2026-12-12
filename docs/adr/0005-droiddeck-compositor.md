# 0005. 데스크탑은 DroidDeck 의 Wayland 컴포지터를 별도 프로세스에서 돌린다

- 상태: 채택 (2026-11-27)

## 결정
DroidDeck 의 Vulkan Wayland 컴포지터(`cpp/waylandcomp`)를 가져와 `:wayland` 프로세스의 `GuiService` 에서 돌린다. Presentation 의 Surface 를 Binder 로 넘긴다. JNI 때문에 클래스 이름 `com.droiddeck.launcher.wayland.WaylandCompositor` 는 바꿀 수 없다.

## 까닭
- 새로 만들기보다 이미 쓰이는 것이 낫다.
- 컴포지터의 `wl_display_run` 은 멈출 수 없어 끝낼 때 프로세스째 내려야 한다. 그래서 프로세스를 나눴다.

## 주의
DroidDeck 이 컴포지터를 초기화하는 순서(`CompositorHost.kt` 의 `pace()`, `SessionActivity`, `SessionService`)를 그대로 따른다. `nativeSetFpsLimit(-1)` 하나를 빠뜨려 데스크탑이 무너진 적이 있다 ([F-03](../FINDINGS.md#f-03)). 우리가 고친 파일은 첫머리에 적혀 있다.
