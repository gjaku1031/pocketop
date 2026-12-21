package io.github.gjaku1031.pocketop.command;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 설정 화면이 명령 코어를 부르는 길 (ADR-0035). 화면은 값을 스스로 저장하지 않고 명령줄과 같은 명령을 부른다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class ScreenCalls {
    private final Commands commands;
    private final Phone phone;
    private final Executor taps, pool;

    /**
     * 설정 화면의 길을 만든다.
     *
     * @param commands 명령 코어
     * @param phone    폰 모달로 묻는 길 (위험한 명령의 '허용')
     * @param taps 스레드 하나: 설정을 바꾸는 누름이 누른 차례로 돈다
     * @param pool 그 밖의 것: 사람의 허용을 몇 분 기다리거나 파일을 쓰는 동안 다른 누름이 막히지 않게
     */
    public ScreenCalls(Commands commands, Phone phone, Executor taps, Executor pool) {
        this.commands = commands; this.phone = phone; this.taps = taps; this.pool = pool;
    }

    /**
     * 명령을 뒷 스레드에서 돈다.
     * @param name 선언 이름 ({@code settings_set})
     * @param args 돌 차례가 왔을 때 읽는다: ＋ 를 잇달아 눌러도 앞의 누름이 바꾼 값에서 한 칸씩 간다
     * @param answer 답. 뒷 스레드에서 불린다
     */
    public void run(String name, Supplier<Map<String, String>> args, Consumer<Reply> answer) { run(name, args, null, answer); }

    /**
     * 사람이 고른 파일을 붙여 명령을 뒷 스레드에서 돈다.
     *
     * @param name   선언 이름
     * @param args   돌 차례가 왔을 때 읽는 인자
     * @param picked 사람이 시스템 파일 창에서 고른 파일 ({@link Call#picked}). 없으면 null
     * @param answer 답. 뒷 스레드에서 불린다
     */
    public void run(String name, Supplier<Map<String, String>> args, String picked, Consumer<Reply> answer) {
        Command c = commands.find(name);
        if (c == null) throw new IllegalArgumentException(name);
        (c.isInTurn() && !c.isDangerous() ? taps : pool).execute(() ->
                answer.accept(commands.run(new Call(c, new JSONObject(args.get()), new HandIo(picked)))));
    }

    /** 사람이 폰 앞에 있다: 머리줄의 '명령이 폰 답을 기다림' 을 띄우지 않는다 */
    private final class HandIo implements Call.Io {
        private final String picked;
        HandIo(String picked) { this.picked = picked; }
        @Override public String picked() { return picked; }
        @Override public void progress(String text) { }
        @Override public boolean approveOnPhone(String title, String message) throws InterruptedException, IOException { return phone.approve(title, message); }
        @Override public char[] secret(String title, String hint) throws InterruptedException, IOException { return phone.secret(title, hint); }
        @Override public io.github.gjaku1031.pocketop.command.Entrance entrance() { return io.github.gjaku1031.pocketop.command.Entrance.SCREEN; }
    }
}
