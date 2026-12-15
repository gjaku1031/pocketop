package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.BackupRunner;
import io.github.gjaku1031.pocketop.input.MouseCircle;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * PocketopActivity 가 디버그 명령 등록표({@link DebugCommands}, #483)에 붙이는 키·낱말: 해석은 {@link DebugWords}, 여기는 그것을 이 Activity 의
 * 일에 잇기만 한다. 폰 화면의 낱말(usage·headline·toast·page·monitor)은 {@link PhoneScreen#attachDebug} 가 따로 붙이고 뗀다
 */
final class PocketopDebugWords {
    private PocketopDebugWords() { }

    /** onCreate 에서, 명령을 꺼내기 전에 */
    static void attach(PocketopActivity a, DebugCommands d) {
        Handler main = new Handler(Looper.getMainLooper());
        DebugWords.Delay delay = main::postDelayed;

        d.key(DebugCommands.GUICMD, DebugWords.guicmd(a.gui));
        d.key(DebugCommands.MOON, DebugWords.moon(a.session::gameStreaming, () -> a.session.monitorApp(), a::openApp, c -> a.session.moonlight().debug(c)));
        d.key(DebugCommands.WEB, a::webDebug);
        d.key(DebugCommands.FONT, a::fontDebug);
        d.key(DebugCommands.MOUSE, DebugWords.mouseInput(() -> a.session.monitorApp(), new DebugWords.MouseEntry() {
            @Override public String blocked() { return a.mouseBlocked(); }
            @Override public void move(int x, int y) { a.mouseMove(x, y); }
        }));
        d.keyLater(DebugCommands.POCKETOP, (c, answer) -> PocketopMcp.get(a).debug(c, answer));
        d.keyLater(DebugCommands.RACE, (c, answer) -> io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(a).debug(c, answer));
        PocketopApp pocketop = (PocketopApp) a.getApplication();
        d.keyLater(DebugCommands.EXT, (c, answer) -> {
            if (c.equals("services")) answer.accept(pocketop.services().describe());
            else pocketop.extensions().debug(c, path -> PocketopMcp.guestFile(path), answer);
        });

        d.attach("app", DebugWords.app(a::openApp));
        d.attach("feature", DebugWords.feature(((PocketopApp) a.getApplication()).features()));
        d.attach("quit", DebugWords.quit(a::quitDesktop));
        // 종료 타일의 시험용 길 (#496): Pocketop 을 통째로 끈다. 무선 디버깅은 그대로 (VM 의 adb 가 끊기지 않게). 진행은 로그 PocketopQuit
        d.attach("pocketopquit", DebugWords.pocketopQuit(() -> a.quitPocketop(false)));
        d.attach("wireless", DebugWords.wireless(a::toggleWireless, backSeconds -> {
            // 디버그만: 끄면 VM 의 adb 도 끊기니 그만큼 지나 다시 켠다
            Context app = a.getApplicationContext();
            main.postDelayed(() -> {
                io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.Failure why = io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.set(app, true);
                Log.i(PocketopActivity.TAG, "무선 디버깅 다시 켬 (디버그 " + backSeconds + "초) → " + (why == null ? "켜짐" : why));
            }, backSeconds * 1000L);
        }));
        // 컴포지터 박자: pace off | on [오프셋us] | commit [오프셋us] | raw [초] [기다림초] (#13, docs/DEBUGGING.md)
        d.attach("pace", a.gui::pace);
        // 진단 도구가 읽을 로그 복사 (#28): run-as 가 안 되는 release 종류에서
        d.attach("files", rest -> DebugFiles.copy(a));
        d.attach("export", DebugWords.export(pw -> DebugWords.startExport(backups(a), pw, DebugWords.THREAD)));
        d.attach("restoretest", DebugWords.restoreTest(pw -> DebugWords.startRestoreTest(backups(a), pw, DebugWords.THREAD)));
        d.attach("guest", DebugWords.guest(sub -> io.github.gjaku1031.pocketop.guest.GuestInstall.get(a).debug(sub)));
        // 설치 가이드 (#24): guide [status] | open | reset (앱 데이터를 지우지 않고 처음부터, 다음에 앱을 열 때 뜬다)
        d.attach("guide", c -> {
            io.github.gjaku1031.pocketop.setup.Guide g = io.github.gjaku1031.pocketop.setup.Guide.of(a);
            if (c.equals("reset")) g.reset();
            else if (c.equals("open")) a.showGuide();
            return g.toString();
        });
        // 크래시 자동 보고 (#23): crash java | native | look | status | server <주소>
        d.attach("crash", c -> io.github.gjaku1031.pocketop.report.AndroidCrash.of(a).debug(c));
        d.attach("move", DebugWords.move(a.gui));
        DebugWords.Point point = (x, y) -> {
            a.mouse.pointAt(x, y);   // 보임은 입력 잡기 module 의 규칙대로 (#281·#352)
            a.cursor.update();
        };
        d.attach("click", DebugWords.click(false, a.gui, point, delay));
        d.attach("rclick", DebugWords.click(true, a.gui, point, delay));
        d.attach("key", DebugWords.key(a.gui, delay));
        d.attach("combo", DebugWords.combo(a.gui, delay));
        d.attach("mouse", DebugWords.mouse(new DebugWords.MouseMeasure() {
            @Override public boolean circle(MouseCircle c) { a.mouse.circle(c, a.capture.mouse()); return a.capture.mouse(); }
            @Override public boolean stop() { return a.mouse.stopCircle("mouse stop"); }
            @Override public String lag(int seconds, int waitSeconds) { return a.startMouseLag(seconds, waitSeconds); }
            @Override public String unbuffered(boolean on) { return a.setMouseUnbuffered(on); }
            @Override public String probe(String way) { return a.setMouseProbe(way); }
        }));
        // 고르기(use)는 설정 반영 표를 거친다 (#459): 쓰는 중이면 바로 바꾸고 폰 타일 부제도
        d.attach("mic", c -> io.github.gjaku1031.pocketop.media.Mic.of(a).debug(c, mediaHeadline(a)));
        d.attach("capture", DebugWords.capture(() -> a.capture.toggleKeyboard(InputCapture.Cause.DEBUG),
                () -> a.capture.toggleMouse(InputCapture.Cause.DEBUG), a.capture::describe));
        // 데스크탑 위 막대 (#421): Pocketop 이 위젯에 넘기는 값 (pocketop-bar.json)
        d.attach("desktop-bar", c -> DesktopBarFeed.of(a.session).debug(c));
        d.attach("clip", c -> clip(a, c));
        // 키보드 배열 (#30): 고른 값, 바깥 키보드에서 읽은 것, 게스트에 넘긴 것
        d.attach("keyboard", c -> a.keyboardLayouts.describe());
        // 입력을 셸에서 읽는 길 (ADR-0037, 기본 끔): shellinput on|off|status|stats [reset]
        d.attach("shellinput", c -> io.github.gjaku1031.pocketop.shellinput.ShellInput.of(a).debug(c));
        d.attach("camera", DebugWords.camera(n -> io.github.gjaku1031.pocketop.camera.CameraFeed.use(a, n),
                () -> io.github.gjaku1031.pocketop.camera.CameraFeed.status(mediaHeadline(a))));
    }

    private static BackupRunner backups(PocketopActivity a) { return ((PocketopApp) a.getApplication()).backups(); }

    /** 관문이 읽는 '머리줄 [...]' 안: 폰 화면 머리줄과 같은 module 의 카메라·마이크 부분 (#461) */
    private static String mediaHeadline(PocketopActivity a) { return a.session.headline().media(io.github.gjaku1031.pocketop.media.MediaInUse.now()); }

    @NotShown("디버그 인텐트의 답")
    private static String clip(PocketopActivity a, String c) { return a.clips == null ? "클립보드 없음" : a.clips.debug(c); }
}
