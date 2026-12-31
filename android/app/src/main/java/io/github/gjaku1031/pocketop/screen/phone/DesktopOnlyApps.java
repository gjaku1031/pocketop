package io.github.gjaku1031.pocketop.screen.phone;

import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.appstop.DesktopOnly;
import io.github.gjaku1031.pocketop.appstop.DesktopOnly.App;
import io.github.gjaku1031.pocketop.appstop.DesktopOnly.Fate;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.screen.settings.SettingsView;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 데스크톱 전용 모드의 창: 켜면 잃는 것, 꺼지는 앱, 남는 앱. 꺼지는 앱을 누르면 남기고, 남긴 앱을 누르면 다시 끈다. 모드는 여기의 단추로만 켜진다 */
final class DesktopOnlyApps {
    /** 명령을 부르는 길 */
    interface Command {
        /** @param then 잘 됐을 때 이어 할 일. 있으면 답을 알리지 않는다 */
        void run(String name, Map<String, String> args, Runnable then);
    }

    private final PocketopActivity act;
    private final PhoneScreen screen;
    private final Command command;

    DesktopOnlyApps(PocketopActivity act, PhoneScreen screen, Command command) {
        this.act = act;
        this.screen = screen;
        this.command = command;
    }

    /** 폰에 물어 띄운다 (몇 초). 그새 창을 닫았으면 띄우지 않는다 */
    void open() {
        DesktopOnly only = DesktopOnly.get();
        if (only == null) return;
        String title = Texts.get(R.string.only_title);
        screen.ask(title, Texts.get(R.string.only_reading), Map.of());
        int mine = screen.picks();
        new Thread(() -> {
            DesktopOnly.Plan plan = null;
            String failed = null;
            try {
                plan = only.plan();
            } catch (IOException e) {
                failed = FailureText.text(e);
            }
            DesktopOnly.Plan p = plan;
            String why = failed;
            act.runOnUiThread(() -> {
                if (act.isDestroyed() || screen.picks() != mine) return;
                if (p == null) screen.ask(title, why, Map.of());
                else screen.pick(title, body(p, only.look().on()));
            });
        }, "pocketop-only-list").start();
    }

    private LinearLayout body(DesktopOnly.Plan p, boolean on) {
        LinearLayout all = SettingsView.column(act);
        add(all, p.notice(), 15, TileGrid.TEXT, null);
        if (!on) add(all, Texts.get(R.string.only_turn_on), 17, TileGrid.ON, () -> {
            screen.closePick();
            command.run("only_on", Map.of(), null);
        });
        List<App> stop = p.apps().stream().filter(a -> a.fate() == Fate.STOP || a.fate() == Fate.BUSY).collect(Collectors.toList());
        List<App> keep = p.apps().stream().filter(a -> !stop.contains(a)).collect(Collectors.toList());
        add(all, Texts.get(R.string.only_stop_head, stop.size()) + "\n" + Texts.get(R.string.only_tap_keep), 15, TileGrid.SUB, null);
        for (App a : stop) add(all, a.label() + (a.fate() == Fate.BUSY ? "\n" + Texts.get(R.string.only_in_use) : ""), 17, TileGrid.TEXT, () -> command.run("only_keep", Map.of("app", a.pkg()), this::open));
        add(all, Texts.get(R.string.only_keep_head, keep.size()), 15, TileGrid.SUB, null);
        for (App a : keep) add(all, a.label() + "\n" + a.why(), 15, a.fate() == Fate.CHOSEN ? TileGrid.TEXT : TileGrid.SUB,
                a.fate() == Fate.CHOSEN ? () -> command.run("only_unkeep", Map.of("app", a.pkg()), this::open) : null);
        return all;
    }

    private void add(LinearLayout to, String text, float sp, int color, Runnable press) {
        TextView t = SettingsView.text(act, text, sp, color, press != null);
        t.setGravity(Gravity.CENTER_VERTICAL);
        if (press != null) SettingsView.press(act, t, TileGrid.TILE, press);
        to.addView(t, SettingsView.gap(act));
    }
}
