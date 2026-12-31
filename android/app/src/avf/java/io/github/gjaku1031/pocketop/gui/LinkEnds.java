package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;

/**
 * 렌더러가 잇달아 끝나는지 센다 ({@link DesktopRestarts}). {@code :gpu} 가 죽어도 이어서 센다: 렌더러는 이 프로세스에서 돌아서, 드라이버가 죽이거나
 * 멈추지 못하면 프로세스째 새로 뜬다. 그때마다 처음부터 세면 열어 둔 창을 닫으며 끝없이 되풀이한다.
 * {@link ScreenOwner} 만 부르고, 그 자물쇠를 쥐고 부른다
 */
final class LinkEnds {
    private final File file;
    /** 폰이 켜진 번째. 시각은 켜질 때마다 0 부터라 앞의 것은 버린다 */
    private final int boot;
    private final DesktopRestarts restarts = new DesktopRestarts();
    /** restarts 가 보는 것과 같은 때들 */
    private final ArrayDeque<Long> ends = new ArrayDeque<>();
    private boolean shown, died, tooMany;

    /**
     * @param file 적어 둘 파일
     * @param boot 폰이 켜진 번째
     * @param now  지금 (elapsedRealtime ms)
     */
    LinkEnds(File file, int boot, long now) {
        this.file = file;
        this.boot = boot;
        if (!file.exists()) return;
        try {
            String[] s = new String(Files.readAllBytes(file.toPath()), StandardCharsets.US_ASCII).split(" ");
            if (Integer.parseInt(s[0]) != boot) return;
            for (int i = 2; i < s.length; i++) add(Long.parseLong(s[i]));
            died = s[1].equals("shown");
        } catch (IOException | RuntimeException e) {
            Log.w(DesktopCodes.TAG, "렌더러가 끝난 때를 읽지 못함: 처음부터 셈", e);
        }
        if (died) tooMany = !ended(now);
    }

    /** 앞 프로세스가 화면을 보이던 채로 죽었고 이것이 그 뒤 첫 물음이다 */
    boolean takeDied() {
        boolean d = died;
        died = false;
        return d;
    }

    /** 그 죽음까지 세면 더 잇지 않을 만큼 잦다 */
    boolean tooMany() { return tooMany; }

    /** 렌더러가 모니터에 그리는 동안 켜 둔다. 켜진 채 프로세스가 죽으면 다음 프로세스가 한 번 끝난 것으로 센다 */
    void shown(boolean on) {
        if (on == shown) return;
        shown = on;
        save();
    }

    /** 렌더러가 끝났다. 다시 이어도 되면 true */
    boolean ended(long now) {
        boolean again = add(now);
        save();
        return again;
    }

    /** 처음부터 다시 센다 */
    void reset() {
        died = tooMany = false;
        if (ends.isEmpty()) return;
        ends.clear();
        restarts.reset();
        save();
    }

    private boolean add(long at) {
        if (ends.size() == DesktopRestarts.MAX) ends.removeFirst();
        ends.addLast(at);
        return restarts.ended(at);
    }

    private void save() {
        StringBuilder s = new StringBuilder().append(boot).append(shown ? " shown" : " hidden");
        for (long at : ends) s.append(' ').append(at);
        try {
            Files.write(file.toPath(), s.toString().getBytes(StandardCharsets.US_ASCII));
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "렌더러가 끝난 때를 적지 못함", e);
        }
    }
}
