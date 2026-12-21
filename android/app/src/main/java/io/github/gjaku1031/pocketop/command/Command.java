package io.github.gjaku1031.pocketop.command;


import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 명령 코어의 명령 하나 (ADR-0070). 같은 명령이 게스트 명령 {@code pocketop} 이자 디버그 인텐트 {@code pocketop "<명령>"}(개발 VM)이다:
 * 이름·설명·인자·위험 여부·등급을 한 곳에 적고 모든 입구(설정 화면, 게스트 명령 {@code pocketop}, adb)와 도움말·docs/COMMANDS.md 가 같이 읽는다.
 * 안드로이드 API 를 쓰지 않는다 (CommandsTest).
 * <pre>Command.of("settings_set", "설정 바꾸기").fromServer().desc("…").str("key", "설정 키").str("value", "새 값").grade(Grade.DEVELOPER).body(call -> …)</pre>
 * 명령줄의 이름은 선언 이름의 {@code _} 를 빈칸으로 바꾼 것이고({@code settings set}), 다르게 부르려면 {@link #cli} 로 적는다.
 */
public final class Command {
    /** 언제 답하는가 */
    public enum Run {
        /** 바로 하고 답한다 */
        NOW,
        /** 오래 걸린다: 끝날 때까지 진행을 한 줄씩 알린다 (게스트 명령은 표준 오류, 디버그 인텐트는 로그) */
        TASK,
        /** 부른 쪽(게스트·Pocketop)을 끝내는 일: 예약하고 바로 답한다. 결과는 files/mcp/last-job.json 과 폰 머리줄 ({@link CommandStatus}) */
        SCHEDULED
    }

    /** 명령의 몸통. 아무 스레드에서나 불린다 (게스트 명령의 연결 스레드·설정 화면의 뒷 스레드·디버그 인텐트의 뒷 스레드) */
    public interface Body {
        /**
         * 명령의 일을 한다. 인자 확인·등급·폰 허용은 코어가 이미 지났다.
         *
         * @param call 이 부름 (인자와 부른 쪽에 닿는 길)
         * @return 부른 쪽에 줄 답
         * @throws Exception 실패. 코어가 사용자 글 한 줄로 바꾸고 원문은 로그로 보낸다 ({@link Call.BadArgs} 는 글 그대로)
         */
        Reply run(Call call) throws Exception;
    }

    /** 명령의 부름을 보고 글 하나를 낸다 ({@link #check}·{@link #warn}) */
    public interface Say {
        /**
         * 이 부름에 맞는 글을 만든다.
         *
         * @param call 이 부름
         * @return 글 (부른 쪽의 언어), 낼 것이 없으면 null
         * @throws Exception 글을 만들지 못했다 (코어가 실패로 답한다)
         */
        String text(Call call) throws Exception;
    }

    /** 명령의 부름을 보고 폰 허용을 받을지 정한다 ({@link #asksWhen}) */
    public interface Ask {
        /**
         * 이 부름이 폰 허용을 받아야 하는가.
         *
         * @param call 이 부름
         * @return 받아야 하면 true
         * @throws Exception 틀린 인자면 {@link Call.BadArgs}
         */
        boolean now(Call call) throws Exception;
    }

    /** 인자 하나 */
    public static final class Param {
        public final String name, type, description;
        public final boolean required;
        /** 고를 값들 (없으면 null) */
        public final String[] choices;
        /** 명령줄에서 이름으로만 받는다 ({@code --이름 값}·{@code 이름=값}): 차례로 받는 인자의 셈에 들지 않는다 */
        public final boolean named;

        Param(String name, String type, String description, boolean required, String[] choices, boolean named) {
            this.name = name; this.type = type; this.description = description; this.required = required; this.choices = choices; this.named = named;
        }
    }

    /** 선언 이름: 명령줄 이름({@link #cli})의 바탕이고 시험·로그가 이것으로 찾는다 ({@code settings_set} = {@code pocketop settings set …}) */
    public final String name;
    /** 사람이 읽는 짧은 이름 (폰 모달·머리줄) */
    public final String title;
    private String description = "";
    private final List<Param> params = new ArrayList<>();
    private boolean dangerous, asksItself, inTurn, fromServer, paths, takesScreen, adbOnly;
    private boolean freeByHand;
    private Grade grade;
    private String cli;
    private Run run = Run.NOW;
    private Body body;
    private Say check, warning;
    private Ask asks;

    private Command(String name, String title) { this.name = name; this.title = title; }

    /**
     * 명령 선언을 시작한다. 이어 적은 뒤 {@link Commands#add} 로 넣는다.
     *
     * @param name  선언 이름, 소문자와 {@code _} ({@code settings_set})
     * @param title 사람이 읽는 짧은 이름 (폰 모달·머리줄, 앱의 언어)
     * @return 새 선언
     */
    public static Command of(String name, String title) { return new Command(name, title); }

    /**
     * 도움말과 docs/COMMANDS.md 에 보일 설명을 적는다.
     *
     * @param d 설명 (앱의 언어, 여러 문장 가능)
     * @return 이 선언 (이어 적기)
     */
    public Command desc(String d) { description = d; return this; }
    /**
     * 꼭 줘야 하는 글 인자.
     *
     * @param name 인자 이름
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command str(String name, String desc) { return param(name, "string", desc, true, null); }
    /**
     * 안 줘도 되는 글 인자.
     *
     * @param name 인자 이름
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command optStr(String name, String desc) { return param(name, "string", desc, false, null); }
    /**
     * 고를 값이 정해진 글 인자. 도움말이 값들을 보인다.
     *
     * @param name     인자 이름
     * @param desc     설명 (앱의 언어)
     * @param required 꼭 줘야 하면 true
     * @param choices  받는 값들
     * @return 이 선언 (이어 적기)
     */
    public Command choice(String name, String desc, boolean required, String... choices) { return param(name, "string", desc, required, choices); }
    /**
     * 안 줘도 되는 정수 인자.
     *
     * @param name 인자 이름
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command optInt(String name, String desc) { return param(name, "integer", desc, false, null); }
    /**
     * 꼭 줘야 하는 정수 인자.
     * @param name 인자 이름
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command integer(String name, String desc) { return param(name, "integer", desc, true, null); }
    /**
     * 안 줘도 되는 참·거짓 인자 (차례로 준 낱말로도 받는다. 이름으로만 받으려면 {@link #optFlag}).
     *
     * @param name 인자 이름
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command optBool(String name, String desc) { return param(name, "boolean", desc, false, null); }
    /**
     * 꼭 줘야 하는 참·거짓 인자.
     *
     * @param name 인자 이름
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command bool(String name, String desc) { return param(name, "boolean", desc, true, null); }

    /**
     * 꼭 줘야 하는 경로 인자: 폰 우분투(게스트)의 파일. 경로를 받는 명령에는 {@link #fromServer} 를 달 수 없다 (서버로는 폰의 파일을 열지 않는다, docs/REMOTE.md).
     * 글 인자로 경로를 받지 않는다: {@code FromServerTest} 가 인자 이름·설명으로 잡는다.
     * @param name 인자 이름 (보통 {@code "path"})
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command path(String name, String desc) { paths = true; serverStillOk(); return param(name, "string", desc, true, null); }

    /**
     * 안 줘도 되는 경로 인자 ({@link #path} 와 같다).
     * @param name 인자 이름
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command optPath(String name, String desc) { paths = true; serverStillOk(); return param(name, "string", desc, false, null); }

    /**
     * 원격 통로(서버, {@link Entrance#REMOTE})로도 부를 수 있는 명령. 기본은 서버 거부다: 이 표시가 없으면 {@link Gate} 가 끝 {@link Exit#NOT_FROM_SERVER} 로 거절한다
     * (docs/REMOTE.md 의 허용 목록, {@code FromServerTest} 가 목록을 못 박는다). 달아도 되는 것:
     * 폰의 기록·개인 정보를 돌려주지 않는 읽기, 알림 보내기, 통로 닫기, 그리고 일을 잃게 하지 않고 폰에 창을 띄우지 않으며 폰이 밖으로 붙지 않는 바꾸기.
     * 폰 허용을 받는 명령({@link #dangerous})과 경로 인자({@link #path})가 있는 명령에는 달 수 없다 (선언할 때 {@link IllegalStateException}).
     * @return 이 선언 (이어 적기)
     */
    public Command fromServer() { fromServer = true; serverStillOk(); return this; }

    /** 서버 허용 표시와 어긋나는 선언을 막는다: 서버에서는 폰에 허용 창을 띄우지 않고, 폰의 파일을 열지 않는다 */
    private void serverStillOk() {
        if (fromServer && (dangerous || paths || adbOnly)) throw new IllegalStateException(name + ": 서버 허용 표시는 폰 허용·경로 인자가 있는 명령에 달 수 없음");
    }

    /**
     * 폰 화면이나 모니터를 빼앗는 명령 (데스크톱·스트리밍·터미널 열기, 잡기, 종료, 타일 누르기, 주소 열기): 화면 밖 입구마다 되풀이 한도를 {@link Gate} 가 지킨다
     * ({@link ScreenTakeLimit}). 되풀이로 사람이 폰 화면에서 개발자 옵션을 끄러 가지 못하게 하는 길을 막는다.
     * @return 이 선언 (이어 적기)
     */
    public Command takesScreen() { takesScreen = true; return this; }

    /**
     * 안 줘도 되는 참·거짓 인자인데 명령줄에서는 {@code --이름} 으로만 받는다 (차례로 준 낱말이 이 인자로 새지 않게).
     * @param name 인자 이름 (명령줄에서는 {@code --name})
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command optFlag(String name, String desc) {
        params.add(new Param(name, "boolean", desc, false, null, true));
        return this;
    }

    /**
     * 안 줘도 되는 글 인자인데 명령줄에서는 {@code --이름 값} 으로만 받는다 (차례로 준 낱말이 이 인자로 새지 않게).
     * @param name 인자 이름 (명령줄에서는 {@code --name})
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command optNamed(String name, String desc) {
        params.add(new Param(name, "string", desc, false, null, true));
        return this;
    }

    private Command param(String name, String type, String desc, boolean required, String[] choices) {
        params.add(new Param(name, type, desc, required, choices, false));
        return this;
    }

    /**
     * 폰 모달에서 '허용' 을 눌러야 도는 명령 (초기화·백업·토큰 지우기·우분투 교체처럼 되돌릴 수 없는 일). 등급은 {@link Grade#PHONE} 이 된다.
     *
     * @return 이 선언 (이어 적기)
     */
    public Command dangerous() { dangerous = true; if (grade == null) grade = Grade.PHONE; serverStillOk(); return this; }

    /**
     * {@link #dangerous} 이지만 폰 화면에서 사람이 스위치를 누른 것({@link Call#byHand})에는 묻지 않는다: 누른 것이 곧 허용이고, 몸통이 안드로이드의
     * 권한 창을 따로 띄우는 켜기에만 쓴다. 게스트·adb 에서 부르면 그대로 묻는다.
     *
     * @return 이 선언 (이어 적기)
     */
    public Command freeByHand() { freeByHand = true; return this; }

    /**
     * 등급을 정한다. 명령마다 꼭 정한다 ({@link Commands#add} 가 빠진 것을 막는다).
     * {@link Grade#PHONE} 은 {@link #dangerous} 와 같다: 둘 중 하나만 적어도 된다.
     * @param g 등급 (null 이 아니다)
     * @return 이 선언 (이어 적기)
     */
    public Command grade(Grade g) {
        grade = java.util.Objects.requireNonNull(g);
        if (g == Grade.PHONE) dangerous = true;
        serverStillOk();
        return this;
    }

    /**
     * 명령줄에서 부르는 낱말을 선언 이름과 다르게 둔다 ({@code pocketop_status} → {@code status}).
     * @param words 빈칸으로 이은 낱말들, 소문자·숫자·{@code -} 만 (예: {@code "stream status"})
     * @return 이 선언 (이어 적기)
     */
    public Command cli(String words) { cli = words; return this; }

    /**
     * 위험한 명령인데 물을지와 무엇을 물을지가 하다 보아야 나온다 (확장, ADR-0055): 허용은 몸통이 부르는 쪽이 제 확인창으로 받는다.
     * 코어는 묻지 않는다. 언제 묻는지는 명령의 설명에 적는다
     *
     * @return 이 선언 (이어 적기)
     */
    public Command asksItself() { dangerous = true; asksItself = true; serverStillOk(); return this; }
    /**
     * 늘 위험하지는 않은데 어떤 인자면 폰 허용을 받는 명령 (켜려면 폰 허용이 필요한 설정 열쇠, {@code settings.AskToTurnOn}).
     * 등급은 그대로이고, 참이면 {@link #dangerous} 와 같은 자리·같은 글({@link Commands} 의 approvalText)로 묻는다. 인자 확인과 {@link #check} 뒤, 줄 서기 전에 부른다.
     * @param when 이 부름이 폰 허용을 받아야 하면 true. 틀린 인자면 {@link Call.BadArgs} 를 던져도 된다
     * @return 이 선언 (이어 적기)
     */
    public Command asksWhen(Ask when) { asks = when; return this; }
    /**
     * 설정을 바꾸는 명령: 화면과 명령줄에서 같이 와도 하나씩 돈다 ({@link Commands#run}). 사람을 기다리는 일은 몸통에서 하지 않는다.
     *
     * @return 이 선언 (이어 적기)
     */
    public Command inTurn() { inTurn = true; return this; }
    /**
     * 오래 걸리는 명령으로 둔다 ({@link Run#TASK}): 끝날 때까지 진행을 한 줄씩 알린다.
     *
     * @return 이 선언 (이어 적기)
     */
    public Command task() { run = Run.TASK; return this; }
    /**
     * 부른 쪽을 끝내는 일로 둔다 ({@link Run#SCHEDULED}): 예약하고 바로 답한다.
     *
     * @return 이 선언 (이어 적기)
     */
    public Command scheduled() { run = Run.SCHEDULED; return this; }
    /**
     * 할 수 없으면 그 까닭을 내는 검사 (할 수 있으면 null). 위험한 명령이면 사람에게 묻기 전에 본다: 허용받고서 못 한다고 하지 않게.
     *
     * @param why 까닭 글을 내는 것 (할 수 있으면 null 을 낸다)
     * @return 이 선언 (이어 적기)
     */
    public Command check(Say why) { check = why; return this; }
    /**
     * 허용 모달에 인자 대신 보일 글: 무엇이 지워지고 무엇이 남는지.
     *
     * @param text 모달 본문을 내는 것 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command warn(Say text) { warning = text; return this; }
    /**
     * 명령의 몸통을 단다. 명령마다 꼭 있어야 한다.
     *
     * @param b 몸통
     * @return 이 선언 (이어 적기)
     */
    public Command body(Body b) { body = b; return this; }

    /** @return 설명 (앱의 언어), 적지 않았으면 "" */
    public String description() { return description; }
    /** @return 선언한 차례의 인자들 (바꿀 수 없는 목록) */
    public List<Param> params() { return Collections.unmodifiableList(params); }
    /** @return 폰 허용을 받는 명령인가 ({@link #dangerous}·{@link #asksItself}) */
    public boolean isDangerous() { return dangerous; }
    /** @return 허용을 몸통이 스스로 받는가 ({@link #asksItself}) */
    public boolean isAskingItself() { return asksItself; }
    /** @return 하나씩 도는 명령인가 ({@link #inTurn}) */
    public boolean isInTurn() { return inTurn; }
    /**
     * 개발 컴퓨터의 adb 디버그 입구({@link Entrance#ADB})에서만 부를 수 있다: 게스트·서버에서는 {@link Gate} 가 거절하고 도움말에도 보이지 않는다
     * (명령 {@code debug}: 답이 한국어 로그 줄이고 앱을 죽이는 시험용 낱말이 있다). 서버 허용 표시와 같이 달 수 없다.
     * @return 이 선언 (이어 적기)
     */
    public Command adbOnly() { adbOnly = true; serverStillOk(); return this; }

    /** @return adb 입구에서만 부를 수 있는가 ({@link #adbOnly}) */
    public boolean isAdbOnly() { return adbOnly; }

    /** @return 원격 통로(서버)로도 부를 수 있는가 ({@link #fromServer}). 아니면 서버에서는 거절 */
    public boolean isFromServer() { return fromServer; }
    /** @return 경로 인자({@link #path})가 있는가 */
    public boolean takesPath() { return paths; }
    /** @return 화면을 빼앗는 명령인가 ({@link #takesScreen}) */
    public boolean isTakingScreen() { return takesScreen; }
    /** @return 언제 답하는가 (기본 {@link Run#NOW}) */
    public Run run() { return run; }
    /** @return 선언한 등급. 아직 정하지 않은 선언이면 null */
    public Grade grade() { return grade; }
    /** @return 명령줄의 낱말들, 빈칸으로 이은 것 ({@code "settings set"}) */
    public String cli() { return cli != null ? cli : name.replace('_', ' '); }
    Body body() { return body; }
    Say check() { return check; }
    Say warning() { return warning; }

    /**
     * @param call 이 부름
     * @return 코어가 폰 허용을 받아야 하는가 ({@link #dangerous} 이고 스스로 묻지 않거나 (사람이 누른 {@link #freeByHand} 는 빼고), {@link #asksWhen} 이 참)
     */
    boolean asksPhone(Call call) throws Exception { return dangerous && !asksItself && !(freeByHand && call.byHand()) || asks != null && asks.now(call); }

    /** @return 쓰는 법 한 줄: {@code settings set <key> <value>} (꼭 줄 인자는 {@code <>}, 안 줘도 되는 것은 {@code []}) */
    public String usage() {
        StringBuilder sb = new StringBuilder(cli());
        for (Param p : params) sb.append(p.named && p.type.equals("boolean") ? " [--" + p.name + "]" : p.named ? " [--" + p.name + " <" + p.name + ">]" : p.required ? " <" + p.name + ">" : " [" + p.name + "]");
        return sb.toString();
    }
}
