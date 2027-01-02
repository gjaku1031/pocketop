package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.function.Consumer;

/**
 * 렌더러와 가상 머신이 잇달아 끝나는지 따로 센다 ({@link DesktopRestarts}). {@code :gpu} 가 죽어도 이어서 센다: 렌더러는 이 프로세스에서 돌아서,
 * 드라이버가 죽이거나 멈추지 못하면 프로세스째 새로 뜬다. 그때마다 처음부터 세면 열어 둔 창을 닫거나 가상 머신을 켜며 끝없이 되풀이한다.
 * {@link ScreenOwner} 만 부르고, 그 자물쇠를 쥐고 부른다
 */
final class LinkEnds {
    /** 끝난 때들 */
    private static final class Count {
        private final DesktopRestarts restarts = new DesktopRestarts();
        /** restarts 가 보는 것과 같은 때들 */
        private final ArrayDeque<Long> times = new ArrayDeque<>();
        /** 마지막 것까지 세면 그만둘 만큼 잦다 */
        private boolean tooMany;

        boolean add(long at) {
            if (times.size() == DesktopRestarts.MAX) times.removeFirst();
            times.addLast(at);
            tooMany = !restarts.ended(at);
            return !tooMany;
        }

        void clear() {
            times.clear();
            restarts.reset();
            tooMany = false;
        }
    }

    private final File file;
    private final String era;
    private final Count links = new Count(), machines = new Count();
    private final Consumer<GpuDriver.Why> lost;
    private boolean shown, died;

    /**
     * @param file 적어 둘 파일
     * @param era  {@code <폰이 켜진 번째>/<앱을 깐 때>}. 다르면 앞의 것을 버린다: 시각은 폰이 켜질 때마다 0 부터고, 앱을 새로 깔면 떠 있던
     *             화면이 죽지만 렌더러 탓이 아니다
     * @param now  지금 (elapsedRealtime ms)
     * @param lost 렌더러가 끝날 때마다, 그리고 화면을 보이던 채로 폰이 다시 켜졌으면 듣는다. GPU 드라이버 탓일 수 있다
     */
    LinkEnds(File file, String era, long now, Consumer<GpuDriver.Why> lost) {
        this.file = file;
        this.era = era;
        this.lost = lost;
        if (!file.exists()) return;
        try {
            String[] s = new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII).split(" ");
            if (!s[0].equals(era)) {
                if (s[1].equals("shown") && !boot(s[0]).equals(boot(era))) lost.accept(GpuDriver.Why.PHONE_RESTARTED);
                return;
            }
            for (int i = 2; i < s.length; i++) (s[i].charAt(0) == 'm' ? machines : links).add(Long.parseLong(s[i].substring(1)));
            died = s[1].equals("shown");
        } catch (IOException | RuntimeException e) {
            Log.w(DesktopCodes.TAG, "끝난 때를 읽지 못함: 처음부터 셈", e);
        }
        if (died) linkEnded(now);
    }

    private static String boot(String era) { return era.substring(0, era.indexOf('/') + 1); }

    /** 앞 프로세스가 화면을 보이던 채로 죽었고 이것이 그 뒤 첫 물음이다 */
    boolean takeDied() {
        boolean d = died;
        died = false;
        return d;
    }

    /** 렌더러가 마지막에 끝난 것까지 세면 더 잇지 않을 만큼 잦다 */
    boolean linksTooMany() { return links.tooMany; }

    /** 가상 머신이 마지막에 죽은 것까지 세면 더 켜지 않을 만큼 잦다 */
    boolean machinesTooMany() { return machines.tooMany; }

    /** 렌더러를 만들 때부터 창에서 손을 뗄 때까지 켜 둔다. 켜진 채 프로세스가 죽으면 다음 프로세스가 렌더러가 한 번 끝난 것으로 센다 */
    void shown(boolean on) {
        if (on == shown) return;
        shown = on;
        save();
    }

    /** 렌더러가 끝났다. 다시 이어도 되면 true */
    boolean linkEnded(long now) {
        boolean again = links.add(now);
        save();
        lost.accept(GpuDriver.Why.ENDED);
        return again;
    }

    /** 돌던 가상 머신이 스스로 죽었다. 다시 켜도 되면 true */
    boolean machineDied(long now) {
        boolean again = machines.add(now);
        save();
        return again;
    }

    /** 렌더러를 처음부터 다시 센다 */
    void forgetLinks() {
        links.clear();
        save();
    }

    /** 모두 처음부터 다시 센다 */
    void reset() {
        died = false;
        machines.clear();
        forgetLinks();
    }

    private void save() {
        StringBuilder s = new StringBuilder(era).append(shown ? " shown" : " hidden");
        for (long at : links.times) s.append(" l").append(at);
        for (long at : machines.times) s.append(" m").append(at);
        try {
            Files.write(file.toPath(), s.toString().getBytes(StandardCharsets.US_ASCII));
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "끝난 때를 적지 못함", e);
        }
    }
}
