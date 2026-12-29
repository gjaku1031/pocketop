# 0006. 게스트 GPU 는 zink → DD-Turnip(KGSL), 렌더 노드는 가짜로 만든다

- 상태: 채택 (2026-11-27)

## 결정
- 게스트의 OpenGL 은 Mesa zink, Vulkan 은 DD-Turnip 이 맡는다. DD-Turnip 은 `/dev/kgsl-3d0` 을 직접 쓴다.
- Chrome 은 DRM 렌더 노드를 찾는다. 그래서 KGSL 을 `/dev/dri/renderD128` 로, 가짜 sysfs 와 함께 바인드한다 (`LinuxRuntime.gpuBinds`).
- Chrome 은 libdrm 을 정적으로 묶어서 ioctl 에서 답해야 한다. `libpocketopgpu.so` 가 그 일을 한다 (원본 `guest/libpocketopgpu`).
- 컴포지터 쪽은 adrenotools 로 올린 Turnip 을 쓴다. 퀄컴 순정 드라이버는 게스트의 dmabuf 를 받지 못한다.

## DD-Turnip 판
- 판과 sha256 은 `GuestManifest.TURNIP` 한 곳에만 둔다. CI 의 `tools/ci/turnip-pin-check.py` 가 받아서 확인한다.
- 드라이버는 판 이름 없는 `/usr/local/lib/dd-turnip/` 에 둔다. ICD 파일 이름 `ddturnip1_icd.json` 은 바꾸지 않는다. 못 찾으면 우분투의 freedreno 로 떨어진다.
- 판을 올리면 이미 깐 게스트도 앱이 뜰 때 바꾼다 (`TurnipUpdate`). 그대로 두기로 한 판(`KEPT`, 지금은 1.8.0)이 깔려 있으면 2단계를 다시 돌려도 바꾸지 않는다. 1.9.0 은 새로 까는 폰만 받는다: 1.8.0 은 상류가 옮긴 곳에 파일이 없고, 1.9.0 은 아직 폰에서 재지 않았다.
- 실제로 쓰는 판은 프로그램의 `/proc/<pid>/maps` 에서 `dd-turnip` 을 찾아 본다.
