package io.github.gjaku1031.pocketop.capability;

/** 컴포지터의 GPU 길. {@code :wayland} 에서 부르므로 메인의 {@link Capabilities} 를 거치지 않고 장치 파일만 본다 */
public final class Gpu {
    private Gpu() { }

    /**
     * 컴포지터가 Turnip(Adreno 용 Vulkan 드라이버)을 깔고 쓸지 ({@code gui.GuiService}). Turnip 은 Adreno 에서만 돈다.
     *
     * @return KGSL 장치가 없다고 확인되지 않았으면 true (앱이 장치를 볼 수 없으면 지금까지처럼 써 본다)
     */
    public static boolean turnip() { return AndroidReadings.kgsl() != Readings.Found.NO; }

    /**
     * 우분투의 영상을 폰의 하드웨어 해독기로 풀어도 되는 기기인지 (ADR-0085, 0087). 해독기의 버릇이 기기마다 달라 실기로 확인한 것만이다.
     * 가상 머신의 우분투에서는 폰에 묻는다 ({@link VideoChip}).
     *
     * @return 확인한 모델이거나, 가상 머신 판이고 영상 칩이 있으면 true
     */
    public static boolean videoDecode() {
        return Capabilities.inVm() ? !VideoChip.codecs().isEmpty() : CapabilityTable.videoDecode(android.os.Build.MODEL);
    }
}
