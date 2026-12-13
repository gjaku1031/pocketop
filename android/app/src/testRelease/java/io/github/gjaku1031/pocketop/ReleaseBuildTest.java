package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.gjaku1031.pocketop.extension.Extensions;
import io.github.gjaku1031.pocketop.extension.FakeExtensionPort;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.settings.DeckSettings;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 밖에 내는 종류(안정판·개발판): 개발자 옵션을 켜도 건너뛰기가 없고 켜지지도 않는다. 이 시험은 release 로 빌드한 코드에서 돈다 (#15) */
@Timeout(30)
class ReleaseBuildTest {
    @Test void 밖에_내는_종류에는_건너뛰기가_없다() {
        UnlockSkip skip = UnlockSkip.ofThisBuild();
        assertFalse(skip.set(true));
        SettingsPage.Values v = new SettingsPage.Values(Map.of(DeckSettings.DEVELOPER, true), List.of(), skip.devBuild(), skip.on(), "", "", SettingsPage.Connection.NONE, SettingsUbuntu.Ubuntu.NONE, SettingsPage.Keyboard.NONE, SettingsPage.Token.NONE);
        assertFalse(SettingsPage.rows(SettingsPage.Group.ABOUT, v).stream().anyMatch(r -> r.id().equals("skip")));
    }

    /** 확장은 앱의 모든 권한을 갖는다 (#34): 밖에 내는 종류에서는 사람이 잠금을 풀지 않으면 어느 길로도 깔리지 않는다 */
    @Test void 밖에_내는_종류에서는_생체_확인_없이_확장이_깔리지_않는다(@TempDir File dir) throws Exception {
        FakeExtensionPort port = new FakeExtensionPort(dir);
        Notices notices = TestNotices.make();
        Extensions extensions = new Extensions(port, notices);
        UnlockSkip skip = UnlockSkip.ofThisBuild();
        skip.set(true);
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(), Set.of(), (other, from) -> null));
        long id = TestNotices.first(notices).id();
        assertEquals(Notices.Allow.UNLOCKING, notices.allow(id, TestNotices.locked(skip)), "허용을 눌러도 잠금 확인을 기다린다");
        assertEquals(1, notices.waiting().size());
        assertEquals(List.of("check"), port.commands());
        notices.deny(id);
        assertFalse(f.get(20, TimeUnit.SECONDS).done());
        assertEquals(List.of("check"), port.commands(), "설치가 시작됨");
    }

    /** 다른 앱도 보낼 수 있는 인텐트다 (DeckActivity 는 exported). 파일에서 까는 길은 debug 종류에만 있다: 개발자 옵션을 켜도 안 된다 */
    @Test void 밖에_내는_종류에서는_개발자_옵션을_켜도_디버그_명령으로_확장을_깔지_못한다() {
        List<String> ran = new ArrayList<>(), said = new ArrayList<>();
        DebugCommands d = new DebugCommands(Runnable::run, said::add, () -> true);
        d.keyLater(DebugCommands.EXT, (command, answer) -> ran.add(command));
        d.take(key -> key.equals(DebugCommands.EXT) ? "install ~/x.tar.gz" : null);
        assertEquals(List.of(), ran);
        assertEquals(List.of("ext install → " + DebugCommands.NOT_DEBUGGABLE), said);
    }
}
