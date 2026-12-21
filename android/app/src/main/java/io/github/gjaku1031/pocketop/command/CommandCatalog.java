package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.backup.BackupRunner;
import io.github.gjaku1031.pocketop.notify.Notifier;
import io.github.gjaku1031.pocketop.phonefiles.PhoneFilesSwitch;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.function.Supplier;

/**
 * 앱의 모든 명령을 한곳에서 넣는다: 무엇이 명령인지는 이 파일과 여기서 부르는 {@code *Commands.add} 만 보면 안다.
 * 운영({@code PocketopCommands})과 문서를 만드는 단위 시험(CommandsDocTest)이 같은 함수를 불러, docs/COMMANDS.md 가 운영의 명령 표와 같다.
 * 새 기능의 명령은 그 기능의 {@code *Commands.add(Commands, Port)} 를 만들고 여기 한 줄과 {@link Ports} 에 칸 하나를 더한다.
 * <p>
 * 스프링에 견주면 컨트롤러들을 등록하는 설정 클래스다. 몸통은 포트(기능 쪽 인터페이스)만 부르고, 포트의 구현은 앱({@code PocketopCommands})이 넣는다.
 * 선언만 할 때(문서)는 포트가 null 이어도 된다: 넣을 때는 몸통을 부르지 않는다.
 */
public final class CommandCatalog {
    /**
     * 명령의 몸통이 부르는 기능들. 문서를 만들 때는 모두 null 이어도 된다.
     * @param status     {@code status} 의 글 (여러 줄)
     * @param backups    백업 진행 module
     * @param restart    가져온 설정·우분투로 Pocketop 을 다시 띄운다
     * @param jobs       예약한 일
     * @param notifier   폰 알림
     * @param remote     원격 통로 (docs/REMOTE.md)
     * @param phoneFiles 우분투에서 폰 파일 쓰기
     * @param screens    폰 화면의 기능 (모니터·홈·카메라와 마이크·진행 중인 일)
     * @param appImages  우분투의 AppImage 열기·목록·지우기
     */
    public record Ports(Supplier<String> status, SettingsCommands.Port settings, LogCommands.Port log, FileCommands.Port files,
                        UpdateCommands.Port update, GuestCommands.Port guest, UbuntuFacts facts, BackupRunner backups, Runnable restart,
                        Jobs jobs, MoonlightCommands.Port moonlight, PacesetterCommands.Port pacesetter, DeveloperCommands.Port developer,
                        Notifier notifier, io.github.gjaku1031.pocketop.remote.RemoteTunnel remote,
                        PhoneFilesSwitch phoneFiles, ScreenPorts screens,
                         AppImageCommands.Port appImages) {
        /** @return 모든 칸이 null 인 묶음 (문서 만들기) */
        public static Ports none() { return new Ports(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null); }
    }

    private CommandCatalog() { }

    /**
     * 모든 명령을 코어에 넣는다. 앱의 언어가 바뀌면 코어가 다시 부른다 (제목·설명이 넣을 때의 언어로 굳는다).
     *
     * @param cs 채울 명령 코어
     * @param p  기능들
     */
    public static void fill(Commands cs, Ports p) {
        Help.add(cs);
        cs.add(Command.of("pocketop_status", Texts.get(R.string.pocketop_status_title)).fromServer().grade(Grade.ALWAYS).cli("status")
                .desc(Texts.get(R.string.pocketop_status_desc))
                .body(call -> Reply.ok(p.status().get())));
        NotifyCommands.add(cs, p.notifier());
        SettingsCommands.add(cs, p.settings());
        LogCommands.add(cs, p.log());
        FileCommands.add(cs, p.files(), p.jobs());
        UpdateCommands.add(cs, p.update(), p.jobs());
        GuestCommands.add(cs, p.guest(), p.jobs(), p.facts());
        BackupCommands.add(cs, p.backups(), p.restart(), p.jobs(), p.facts());
        MoonlightCommands.add(cs, p.moonlight());
        PacesetterCommands.add(cs, p.pacesetter());
        DeveloperCommands.add(cs, p.developer());
        RemoteCommands.add(cs, p.remote());
        PhoneFilesCommands.add(cs, p.phoneFiles());
        ScreenPorts.add(cs, p.screens(), p.settings());
        AppImageCommands.add(cs, p.appImages());
    }
}
