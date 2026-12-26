package io.github.gjaku1031.pocketop.command;

import java.util.ArrayList;
import java.util.List;

/** 명령 시험의 가짜들: 우분투 사실, 폰 알림 */
final class Fakes {
    private Fakes() { }

    static final UbuntuFacts FACTS = new UbuntuFacts() {
        @Override public String lastBackup() { return "3일 전"; }
        @Override public boolean monitorOpen() { return true; }
        @Override public String fileName(String picked) { return "고른.pocketopbak"; }
    };

    /** 폰 알림: 미리 정한 답을 준다. 무엇을 물었는지 적는다 */
    static final class FakePhone implements Phone {
        volatile boolean allow;
        volatile char[] secret;
        final List<String> asked = new ArrayList<>();

        /** 허용을 묻는 동안 할 일 (한 번): 사람이 답하기 전에 바깥이 바뀌는 때 */
        volatile Runnable whileApproving;

        @Override public synchronized boolean approve(String title, String message) {
            asked.add("approve " + title + " | " + message);
            Runnable r = whileApproving;
            if (r != null) { whileApproving = null; r.run(); }
            return allow;
        }
        /** 비밀값을 묻는 동안 할 일 (사람이 답하기 전에 다른 부름이 오는 때) */
        volatile Runnable whileAsking;

        @Override public char[] secret(String title, String hint) {
            synchronized (this) { asked.add("secret " + title); }
            Runnable r = whileAsking;
            if (r != null) { whileAsking = null; r.run(); }
            return secret;
        }
    }
}
