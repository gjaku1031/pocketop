package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.notify.Notifier;
import io.github.gjaku1031.pocketop.notify.NotifyFlood;
import io.github.gjaku1031.pocketop.terminal.TermTheme;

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
    final io.github.gjaku1031.pocketop.remote.RemoteTunnel remote = new io.github.gjaku1031.pocketop.remote.RemoteTunnel(
            new io.github.gjaku1031.pocketop.remote.RemoteTunnel.Port() {
                @Override public io.github.gjaku1031.pocketop.remote.RemoteTunnel.Running start(String host, String token, long seconds) {
                    remoteDid.add("start " + host + " " + seconds);
                    return new io.github.gjaku1031.pocketop.remote.RemoteTunnel.Running() {
                        @Override public boolean alive() { return true; }
                        @Override public void stop() { remoteDid.add("stop " + host); }
                    };
                }
                @Override public long now() { return now; }
                @Override public long wall() { return now; }
            },
            new io.github.gjaku1031.pocketop.remote.RemoteTunnel.Display() {
                @Override public void shown(String host, long until) { remoteDid.add("shown " + host); }
                @Override public void hidden() { remoteDid.add("hidden"); }
            });
    final Commands commands = new Commands(c -> CommandCatalog.fill(c, ports()), new Gate(from -> developer));

    @SuppressWarnings("unchecked")
    static <T> T empty(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            Class<?> r = m.getReturnType();
            return r == String.class ? "ok" : r == boolean.class ? (Object) false : r == int.class ? (Object) 0 : r == List.class ? List.of() : null;
        });
    }

    private CommandCatalog.Ports ports() {
        SettingsCommands.Port settings = new SettingsCommands.Port() {
            @Override public Object stored(String key) { return stored.get(key); }
            @Override public void store(String key, Object value) { touched.add("store " + key); if (value == null) stored.remove(key); else stored.put(key, value); }
            @Override public void applied(String key) { touched.add("applied " + key); }
            @Override public String unsupported(String key) { return null; }
            @Override public boolean hasUserFont() { return false; }
            @Override public List<TermTheme> importedThemes() { return new ArrayList<>(); }
        };
        Notifier.Phone notifyPhone = new Notifier.Phone() {
            @Override public boolean enabled() { return notifyOn; }
            @Override public void show(String title, String text, String group) { shown.add(title + "|" + text + "|" + group); }
            @Override public void fold(int count, String title) { shown.add("묶음 " + count + "|" + title); }
        };
        return new CommandCatalog.Ports(() -> "상태", settings, empty(LogCommands.Port.class), empty(FileCommands.Port.class),
                empty(UpdateCommands.Port.class), empty(GuestCommands.Port.class), empty(UbuntuFacts.class), null, () -> { }, null,
                empty(MoonlightCommands.Port.class), empty(PacesetterCommands.Port.class),
                new DeveloperCommands.Port() {
                    @Override public void set(boolean on) { devSwitch.add(on ? "켬" : "끔"); }
                    @Override public boolean on() { return developer; }
                },
                new Notifier(notifyPhone, flood), remote);
    }

    /** 그 입구의 주고받기 */
    Exchange exchange(Entrance from) { return new Exchange(commands, phone, from, from == Entrance.REMOTE ? "dev" : null); }

    /** 낱말들을 그 입구로 */
    Exchange.Result run(Entrance from, String... argv) { return exchange(from).run(List.of(argv), t -> { }); }
}
