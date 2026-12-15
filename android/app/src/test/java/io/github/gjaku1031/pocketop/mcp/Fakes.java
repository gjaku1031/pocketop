package io.github.gjaku1031.pocketop.mcp;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** MCP 시험의 가짜들: 폰 알림, 보낸 줄을 받는 통 */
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

        @Override public synchronized boolean approve(String title, String message) { asked.add("approve " + title + " | " + message); return allow; }
        /** 비밀값을 묻는 동안 할 일 (사람이 답하기 전에 다른 부름이 오는 때) */
        volatile Runnable whileAsking;

        @Override public char[] secret(String title, String hint) {
            synchronized (this) { asked.add("secret " + title); }
            Runnable r = whileAsking;
            if (r != null) { whileAsking = null; r.run(); }
            return secret;
        }
    }

    /** 서버가 보낸 JSON 줄들 */
    static final class Wire implements McpServer.Sink {
        final BlockingQueue<JSONObject> sent = new LinkedBlockingQueue<>();

        @Override public void send(String json) {
            try { sent.add(new JSONObject(json)); } catch (JSONException e) { throw new AssertionError(json, e); }
        }

        /** 그 id 의 답 (그 사이의 알림은 notes 에 모은다) */
        JSONObject answer(Object id, List<JSONObject> notes) throws InterruptedException {
            for (;;) {
                JSONObject m = sent.poll(10, TimeUnit.SECONDS);
                if (m == null) throw new AssertionError("답이 오지 않음: " + id);
                if (String.valueOf(id).equals(String.valueOf(m.opt("id")))) return m;
                if (notes != null) notes.add(m);
            }
        }
    }
}
