package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.moonlight.StreamAnswer;
import io.github.gjaku1031.pocketop.notify.Notifier;
import io.github.gjaku1031.pocketop.notify.NotifyFlood;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 운영과 같은 명령 표({@link CommandCatalog})를 가짜 기능으로: 설정 저장소와 폰 알림만 진짜처럼 쥐고 나머지는 빈 답 */
final class TestCatalog {
    boolean developer;
    long now;
    final Map<String, Object> stored = new HashMap<>();
    /** 저장소에 쓴 열쇠와 '적용' 한 열쇠 (운영의 applied 가 안드로이드의 무선 디버깅 스위치를 켠다: PocketopApp) */
    final java.util.List<String> touched = new ArrayList<>();
    final List<String> shown = new ArrayList<>();
    final List<String> devSwitch = new ArrayList<>();
    boolean notifyOn = true;
    final FakePhone phone = new FakePhone();
    /** commands 보다 먼저: Commands 는 만들 때 표를 채운다 */
    private final NotifyFlood flood = new NotifyFlood(() -> now);
    /** 원격 통로의 가짜 우분투: 띄운 것과 닫은 것을 적는다 */
    final List<String> remoteDid = new ArrayList<>();
    /** ssh -G 로 읽은 닿을 곳 (null 이면 그 Host 는 열 수 없다는 글로 실패), 통로에 준 닿을 곳, 알림을 보일 수 있는가, 통로로 온 부름의 통로가 아직 열려 있는가 */
    String remoteResolves = "me@192.0.2.10:22", remoteTo;
    boolean remoteCanShow = true;
    volatile boolean remoteLive = true;
    final io.github.gjaku1031.pocketop.remote.RemoteTunnel remote = new io.github.gjaku1031.pocketop.remote.RemoteTunnel(
            new io.github.gjaku1031.pocketop.remote.RemoteTunnel.Port() {
                @Override public io.github.gjaku1031.pocketop.remote.RemoteTunnel.Running start(String host, String destination, String token, long seconds) {
                    remoteDid.add("start " + host + " " + seconds);
                    remoteTo = destination;
                    return new io.github.gjaku1031.pocketop.remote.RemoteTunnel.Running() {
                        @Override public boolean alive() { return true; }
                        @Override public boolean lost() { return false; }
                        @Override public void stop() { remoteDid.add("stop " + host); }
                    };
                }
                @Override public String resolve(String host) throws java.io.IOException {
                    if (remoteResolves == null) throw new io.github.gjaku1031.pocketop.failure.ShownFailure("이 Host 에는 통로 밖의 것(remoteforward)이 설정되어 있어 열지 않음");
                    return remoteResolves;
                }
                @Override public long now() { return now; }
                @Override public long wall() { return now; }
            },
            new io.github.gjaku1031.pocketop.remote.RemoteTunnel.Display() {
                @Override public boolean canShow() { return remoteCanShow; }
                @Override public void shown(String host, long until) { remoteDid.add("shown " + host); }
                @Override public void hidden() { remoteDid.add("hidden"); }
                @Override public void lost(String host) { remoteDid.add("lost " + host); }
            });
    /** 안드로이드의 저장소 권한: 지금 있는가, 권한 창의 답 (null 이면 답이 오지 않는다), 창을 띄운 수 */
    boolean storageGranted;
    Boolean storageAnswer = true;
    int storageAsked;
    boolean storageDropping;
    final io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch phoneFiles = new io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch(
            new io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch.Port() {
                @Override public boolean stored() { return "on".equals(stored.get("phoneFiles")); }
                @Override public void store(boolean on) { stored.put("phoneFiles", on ? "on" : "off"); }
                @Override public boolean granted() { return storageGranted; }
                @Override public boolean held() { return storageGranted; }
                @Override public void drop() { storageDropping = true; }
                @Override public boolean dropping() { return storageDropping; }
                @Override public boolean ask() {
                    storageAsked++;
                    if (storageAnswer != null) storageGranted = storageAnswer;
                    return storageAnswer != null;
                }
            });
    final Commands commands = new Commands(c -> CommandCatalog.fill(c, ports()), new Gate(from -> developer));

    @SuppressWarnings("unchecked")
    static <T> T empty(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            Class<?> r = m.getReturnType();
            return r == String.class ? "ok" : r == boolean.class ? (Object) false : r == int.class ? (Object) 0 : r == List.class ? List.of()
                    : r == StreamAnswer.class ? new StreamAnswer(StreamAnswer.Kind.DONE, () -> "ok") : null;
        });
    }

    private CommandCatalog.Ports ports() {
        SettingsCommands.Port settings = new SettingsCommands.Port() {
            @Override public Object stored(String key) { return stored.get(key); }
            @Override public void store(String key, Object value) { touched.add("store " + key); if (value == null) stored.remove(key); else stored.put(key, value); }
            @Override public void applied(String key) { touched.add("applied " + key); }
            @Override public String unsupported(String key) { return null; }
        };
        Notifier.Phone notifyPhone = new Notifier.Phone() {
            @Override public boolean enabled() { return notifyOn; }
            @Override public io.github.gjaku1031.pocketop.notify.Picture decode(byte[] png) { return new io.github.gjaku1031.pocketop.notify.Picture(1, 1, new int[1]); }
            @Override public int show(String title, String text, String group, io.github.gjaku1031.pocketop.notify.Picture icon, String tap) { shown.add(title + "|" + text + "|" + group + (icon == null ? "" : "|그림") + (tap == null ? "" : "|" + tap)); return shown.size(); }
            @Override public void fold(int count, String title) { shown.add("묶음 " + count + "|" + title); }
        };
        return new CommandCatalog.Ports(() -> "status line", settings, empty(LogCommands.Port.class), empty(FileCommands.Port.class),
                empty(UpdateCommands.Port.class), empty(GuestCommands.Port.class), empty(UbuntuFacts.class), null, () -> { }, null,
                empty(MoonlightCommands.Port.class), empty(PacesetterCommands.Port.class),
                new DeveloperCommands.Port() {
                    @Override public void set(boolean on) { devSwitch.add(on ? "켬" : "끔"); }
                },
                new Notifier(notifyPhone, flood), remote, phoneFiles,
                new ScreenPorts(empty(MonitorCommands.Port.class), empty(MediaCommands.Port.class), empty(HomeCommands.Port.class), empty(WorkCommands.Port.class), empty(InputCommands.Port.class), empty(DebugCommands.Port.class)), empty(AppImageCommands.Port.class));
    }

    /** 그 입구의 주고받기 */
    Exchange exchange(Entrance from) {
        return from == Entrance.REMOTE ? new Exchange(commands, phone, from, "dev", () -> remoteLive) : new Exchange(commands, phone, from, null);
    }

    /** 낱말들을 그 입구로 */
    Exchange.Result run(Entrance from, String... argv) { return exchange(from).run(List.of(argv), t -> { }); }
}
