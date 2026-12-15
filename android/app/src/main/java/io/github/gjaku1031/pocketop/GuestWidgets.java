package io.github.gjaku1031.pocketop;

import android.os.Handler;
import android.os.SystemClock;

import io.github.gjaku1031.pocketop.extension.AndroidExtensionPort;
import io.github.gjaku1031.pocketop.extension.DeclaredWidgets;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.GuestLanguage;
import io.github.gjaku1031.pocketop.widget.CommandRunner;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** 위젯 엔진의 폰 쪽: 시계와 게스트 명령. 폰 화면({@link PhoneWidgets})과 데스크탑 막대({@link DesktopBarWidgets})가 저마다 하나씩 만든다 */
final class GuestWidgets {
    private GuestWidgets() { }

    /**
     * @param h  엔진의 스레드 (메인)
     * @param up 우분투가 켜져 있다. 우분투를 통째로 만지는 중(설치·복원·백업)이면 묻지 않고 꺼진 것으로 친다: 그 일은 우분투의 프로세스가 다 끝나기를 기다린다
     */
    static WidgetEngine engine(Handler h, Map<String, WidgetEngine.Source> sources, BooleanSupplier up, WidgetEngine.Screen screen) {
        CommandRunner runner = new CommandRunner(GuestWidgets::launch, r -> h.post(r), Paths.get("/proc"), pid -> android.os.Process.sendSignal(pid, 9));
        return new WidgetEngine(sources, new WidgetEngine.Guest() {
            @Override public boolean up() { return GuestWork.PROCESS.now() == null && LinuxRuntime.available() && up.getAsBoolean(); }
            @Override public Runnable run(Widget.Command c, Consumer<WidgetEngine.Outcome> done) { return runner.run(c, done); }
        }, (ms, r) -> {
            Runnable once = r::run;
            h.postDelayed(once, ms);
            return () -> h.removeCallbacks(once);
        }, SystemClock::elapsedRealtime, screen);
    }

    /** env 를 거쳐 띄운다: PATH 에서 이름을 찾고, 스크립트의 첫 줄(#!)을 읽는 것은 우분투 안에서 해야 한다 */
    private static ProcessBuilder launch(Widget.Command c) {
        List<String> args = new ArrayList<>(c.argv());
        String folder = c.env().get(DeclaredWidgets.FOLDER);
        if (folder != null) args.addAll(0, List.of("-C", folder));   // 확장의 프로그램은 설치 폴더에서 돈다 (규격 4.2)
        ProcessBuilder pb = LinuxRuntime.process("/usr/bin/env", args.toArray(new String[0]));
        pb.environment().put("LANG", GuestLanguage.lang());   // 위젯의 글은 사람이 본다
        pb.environment().putAll(c.env());
        if (folder != null) AndroidExtensionPort.phone(pb.environment());
        return pb;
    }
}
