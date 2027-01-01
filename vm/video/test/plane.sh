# 게스트의 GPU 가 둘째 면(색)을 읽는지 (plane.c). ROOT=chrome.ext4 로: EGL 까지 본다
sed 's#"library_path": *"[^"]*"#"library_path": "/pt/mesa/libvulkan_virtio.so"#' /pt/mesa/virtio_icd.json > /run/icd.json
export VK_DRIVER_FILES=/run/icd.json MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink D3D_ALWAYS_SOFTWARE=1
timeout 200 /pt/plane 2>&1 | sed 's/^/PT|plane|/'
