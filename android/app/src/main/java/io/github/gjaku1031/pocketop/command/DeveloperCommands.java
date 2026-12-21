package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 개발자 옵션 스위치 (결정 35·93). 켜기는 위험한 명령이라 어느 입구로 와도 본인 확인을 지난다.
 * 그 안의 '생체 확인 건너뛰기' 는 명령으로 두지 않는다: 에이전트가 제 관문을 여는 길이 된다.
 * 개발자 옵션을 켜면 우분투의 프로그램·adb·폰의 다른 앱이 개발자 옵션 등급의 명령을 부를 수 있다: 켤 때 폰 모달에 그 경고를 보인다.
 */
public final class DeveloperCommands {
    /** 개발자 옵션 값을 저장하는 곳 (settings) */
    public interface Port {
        /**
         * 개발자 옵션을 켜거나 끈다. 다음 부름의 등급부터 따른다.
         *
         * @param on 켜면 true
         */
        void set(boolean on);
        /** @return 지금 켜져 있는가 */
        boolean on();
    }

    private DeveloperCommands() { }

    /**
     * {@code developer_on}(폰 허용 뒤 켜기)과 {@code developer_off} 를 넣는다.
     *
     * @param cs   넣을 명령 코어
     * @param port 개발자 옵션 값
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("developer_on", Texts.get(R.string.developer_on_title)).grade(Grade.SCREEN)
                .desc(Texts.get(R.string.developer_on_desc))
                .dangerous()
                .inTurn()
                .warn(call -> Texts.get(R.string.developer_on_warn))
                .body(call -> { port.set(true); return Reply.ok(Texts.get(R.string.developer_on_done)); }));
        cs.add(Command.of("developer_off", Texts.get(R.string.developer_off_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.developer_off_desc))
                .inTurn()
                .body(call -> { port.set(false); return Reply.ok(Texts.get(R.string.developer_off_done)); }));
    }
}
