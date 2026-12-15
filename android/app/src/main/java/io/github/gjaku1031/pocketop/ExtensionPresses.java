package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.ExtensionPress;
import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 확장의 타일과 위젯을 누른 뒤의 일 (#40, 규격 3.5·3.6): 어느 길로 띄울지 정하고, 뜨지 못한 것을 잠깐 보인다. 타일은 제 부제에,
 * 위젯은 자리가 없어 잠깐 알림에 보인다. 앱에 든 기능을 여는 것은 폰 화면이 한다 ({@link PhoneScreenTiles#press(ExtensionPress)}).
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 메인 스레드 전용.
 */
final class ExtensionPresses {
    /** 실패를 보이는 시간: 폰 터미널이 닫혀 홈이 다시 보인 뒤에 읽을 만큼 */
    static final long FAILED_MS = 6_000;

    /** 폰 화면과 세션의 것 */
    interface Port {
        /** 화면 없이 띄운다 */
        void background(ExtensionRun run, Runnable failed);
        /** 폰 터미널에 연다. 이미 돌고 있으면 그것을 보인다. 열린 뒤의 실패는 {@link #failed} 로 온다 */
        void terminal(ExtensionRun run, Runnable failed);
        /** 모니터 앱으로 띄우거나 앞으로 가져온다. 그 뒤의 실패는 {@link #failed} 로 온다 */
        void monitor(ExtensionRun run, String label);
        /** 데스크탑이 모니터에 떠 있다 */
        boolean desktopShown();
        /** 잠깐 알림 */
        void tell(String text);
        void later(long ms, Runnable r);
        /** 타일을 다시 그린다 */
        void changed();
    }

    private final Port port;
    /** 실패를 보이는 타일의 홈 이름 → 몇 번째 실패인가: 앞 실패의 시간이 다 되어도 새 실패는 남는다 */
    private final Map<String, Integer> failed = new HashMap<>();
    /** 누른 것의 이름: 실패가 나중에 올 때 쓴다 */
    private final Map<ExtensionRun, String> labels = new HashMap<>();
    private int count;

    ExtensionPresses(Port port) { this.port = port; }

    /** 실패를 보일 타일의 홈 이름 */
    Set<String> failed() { return new HashSet<>(failed.keySet()); }

    void press(ExtensionPress p) {
        boolean desktop = p.how() == ExtensionPress.How.MONITOR && p.inDesktop() && port.desktopShown();
        ExtensionRun run = p.run(switch (p.how()) {
            case GUEST -> ExtensionRun.How.GUEST;
            case TERMINAL -> ExtensionRun.How.TERMINAL;
            case MONITOR -> desktop ? ExtensionRun.How.DESKTOP : ExtensionRun.How.MONITOR;
            case BUILTIN -> throw new IllegalArgumentException("앱에 든 기능: " + p.builtin());
        });
        labels.put(run, p.label());
        if (failed.remove(home(run)) != null) port.changed();
        switch (run.how()) {
            case TERMINAL -> port.terminal(run, () -> failed(run));
            case MONITOR -> port.monitor(run, p.label());
            default -> port.background(run, () -> failed(run));
        }
    }

    /** 띄우지 못했거나 뜨자마자 실패했다 */
    void failed(ExtensionRun run) {
        if (run.kind() != ExtensionRun.Kind.TILE) {
            port.tell(labels.getOrDefault(run, run.id()) + ": " + Texts.get(R.string.home_extension_failed));
            return;
        }
        int n = ++count;
        failed.put(home(run), n);
        port.changed();
        port.later(FAILED_MS, () -> { if (failed.remove(home(run), n)) port.changed(); });
    }

    /** 타일의 홈 이름 ({@code ExtensionTile.home}). 위젯의 것은 쓰이지 않는다: 위젯과 타일의 id 는 겹칠 수 있다 */
    private static String home(ExtensionRun run) { return run.kind() == ExtensionRun.Kind.TILE ? run.ext() + "/" + run.id() : ""; }
}
