package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.*;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 명령으로 비밀값을 읽거나 넣는 길이 없다 (#16, 결정 42·70) */
class NoSecretToolTest {
    private static final String SECRET = "github_pat_EXAMPLE";
    @TempDir File dir;
    /** 저장하는 쪽이 받은 값 */
    private final List<String> saved = new ArrayList<>();

    /** 모든 포트의 가짜: 글을 묻는 메서드에는 'ok', 나머지는 빈 값 */
    @SuppressWarnings("unchecked")
    private <T> T port(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            if (m.getName().equals("saveToken")) saved.add(new String((char[]) a[0]));
            Class<?> r = m.getReturnType();
            return r == String.class ? "ok" : r == boolean.class ? (Object) true : r == int.class ? (Object) 0 : r == List.class ? List.of() : null;
        });
    }

    /** 운영과 같은 명령 표 (command.CommandCatalog): 새 명령도 이 시험을 지난다 */
    private Commands all() {
        Commands cs = new Commands();
        Jobs jobs = new Jobs(dir, r -> { }, why -> { });
        io.github.gjaku1031.pocketop.notify.Notifier notifier = new io.github.gjaku1031.pocketop.notify.Notifier(
                port(io.github.gjaku1031.pocketop.notify.Notifier.Phone.class), new io.github.gjaku1031.pocketop.notify.NotifyFlood(() -> 0));
        io.github.gjaku1031.pocketop.command.CommandCatalog.fill(cs, new io.github.gjaku1031.pocketop.command.CommandCatalog.Ports(
                () -> "ok", port(SettingsCommands.Port.class), port(LogCommands.Port.class), port(FileCommands.Port.class),
                port(UpdateCommands.Port.class), port(GuestCommands.Port.class), port(UbuntuFacts.class), null, () -> { }, jobs,
                port(MoonlightCommands.Port.class), port(PacesetterCommands.Port.class), port(DeveloperCommands.Port.class),
                notifier, null, new ScreenPorts(port(MonitorCommands.Port.class), port(MediaCommands.Port.class), port(HomeCommands.Port.class), port(WorkCommands.Port.class), port(InputCommands.Port.class), port(DebugCommands.Port.class))));
        return cs;
    }

    @Test void 비밀값을_받는_인자도_비밀값인_설정도_없다() throws IllegalAccessException {
        for (Command c : all().all())
            for (Command.Param p : c.params())
                assertFalse(secret(p.name), c.name + " 의 인자 " + p.name);
        for (java.lang.reflect.Field f : PocketopSettings.class.getFields())
            if (f.getType() == String.class && java.lang.reflect.Modifier.isStatic(f.getModifiers())) assertFalse(secret(String.valueOf(f.get(null))), f.getName());
    }

    /** 코어의 허용을 지나지 않는 위험한 명령은 없다 (ADR-0055). 제 확인창이 있던 확장 명령은 마켓과 함께 없앴다 (ADR-0069) */
    @Test void 코어가_묻지_않는_위험한_명령은_없다() {
        assertEquals(List.of(), all().all().stream().filter(Command::isAskingItself).map(c -> c.name).toList());
    }

    private static boolean secret(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        return n.contains("token") || n.contains("password") || n.contains("secret") || n.contains("passphrase") || n.contains("unlock") || n.contains("biometric");
    }

    @Test void 이름에_비밀값이_든_도구는_입력_요청과_지우기뿐이다() {
        List<String> names = new ArrayList<>();
        for (Command c : all().all()) if (secret(c.name)) names.add(c.name);
        assertEquals(List.of("update_token_set", "update_token_clear"), names);
    }

    @Test void 폰에서_넣은_토큰은_답과_진행_글에_없다() {
        Commands cs = all();
        Fakes.FakePhone phone = new Fakes.FakePhone();
        phone.secret = SECRET.toCharArray();
        StringBuilder seen = new StringBuilder();
        Reply r = cs.run(new Call(cs.find("update_token_set"), new JSONObject(), Commands.phoneIo(phone, seen::append)));
        assertFalse(r.error, r.text);
        assertEquals(List.of(SECRET), saved, "저장하는 쪽에는 간다");
        seen.append(r.text).append(cs.run(new Call(cs.find("update_status"), new JSONObject(), Commands.phoneIo(phone, seen::append))).text);
        assertFalse(seen.toString().contains(SECRET), seen.toString());
        assertEquals(0, phone.secret[0], "다 쓴 배열은 지운다");
    }
}
