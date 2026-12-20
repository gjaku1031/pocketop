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
}
