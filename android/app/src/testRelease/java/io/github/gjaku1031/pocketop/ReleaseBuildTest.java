package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.command.Call;
import io.github.gjaku1031.pocketop.command.Command;
import io.github.gjaku1031.pocketop.command.Commands;
import io.github.gjaku1031.pocketop.command.Reply;
import io.github.gjaku1031.pocketop.command.NoticePhone;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage;
import io.github.gjaku1031.pocketop.screen.settings.SettingsUbuntu;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 밖에 내는 종류(안정판·개발판): 개발자 옵션을 켜도 건너뛰기가 없고 켜지지도 않는다. 이 시험은 release 로 빌드한 코드에서 돈다 (#15) */
@Timeout(30)
class ReleaseBuildTest {
    @Test void 밖에_내는_종류에는_건너뛰기가_없다() {
        UnlockSkip skip = UnlockSkip.ofThisBuild();
        assertFalse(skip.set(true));
        SettingsPage.Values v = new SettingsPage.Values(Map.of(PocketopSettings.DEVELOPER, true), List.of(), skip.devBuild(), skip.on(), "", "", SettingsPage.Connection.NONE, SettingsUbuntu.Ubuntu.NONE, SettingsPage.Token.NONE);
        assertFalse(SettingsPage.rows(SettingsPage.Group.ABOUT, v).stream().anyMatch(r -> r.id().equals("skip")));
    }

    /** 위험한 명령은 앱의 큰 권한으로 돈다: 밖에 내는 종류에서는 건너뛰기를 켜려 해도 사람이 잠금을 풀지 않으면 돌지 않는다 */
    @Test void 밖에_내는_종류에서는_생체_확인_없이_위험한_명령이_돌지_않는다() throws Exception {
        Notices notices = TestNotices.make();
        int[] ran = {0};
        Commands commands = new Commands().add(Command.of("wipe", "다 지우기").dangerous().body(c -> { ran[0]++; return Reply.ok("지움"); }));
        UnlockSkip skip = UnlockSkip.ofThisBuild();
        skip.set(true);
        CompletableFuture<Reply> f = CompletableFuture.supplyAsync(() -> commands.run(new Call(commands.find("wipe"), new JSONObject(),
                Commands.phoneIo(new NoticePhone(notices), t -> { }))));
        long id = TestNotices.first(notices).id();
        assertEquals(Notices.Allow.UNLOCKING, notices.allow(id, TestNotices.locked(skip)), "허용을 눌러도 잠금 확인을 기다린다");
        assertEquals(1, notices.waiting().size());
        assertEquals(0, ran[0]);
        notices.deny(id);
        assertTrue(f.get(20, TimeUnit.SECONDS).error);
        assertEquals(0, ran[0], "명령이 돌았다");
    }
}
