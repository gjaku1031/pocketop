package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.function.Consumer;

/**
 * 게스트의 확장 엔진({@code ext_engine.py}, 규격 5장, ADR-0036)을 부르고 답을 읽는다. 하는 일은 명령 하나가 프로세스 하나다.
 * <p>
 * 출력은 파일로 받는다. 그만두기가 {@link Process#destroy} (SIGTERM)인데, 이것은 신호를 보내면서 우리 쪽 파이프도 닫는다.
 * 엔진은 그 뒤에 되돌리고 답하므로 파이프로 받으면 무엇을 되돌렸는지 잃는다.
 */
final class GuestEngine {
    static final String PROGRAM = "/usr/local/lib/pocketop/ext_engine.py";
    /** 답의 상한. 확장이 선언 밖에 쓴 파일이 모두 이름으로 실린다: 아주 많이 쓴 확장이 앱의 메모리를 채우지 못하게 */
    static final long MAX_ANSWER = 4 * 1024 * 1024;

    /** 게스트 프로그램을 띄우는 길. 표준 출력과 오류는 out 으로 */
    interface Guest { Process start(List<String> args, File out) throws IOException; }

    /** 엔진이 끝난 꼴. 앞의 넷은 엔진의 끝 코드 0~3 이다 */
    enum End {
        DONE,
        /** 하다가 실패했고 깔기 전으로 되돌렸다 */
        FAILED,
        /** 바꾼 것 없이 거절했다 */
        REFUSED,
        /** 다른 엔진이 돌고 있다 */
        BUSY,
        /** 답 없이 꺼졌다 (안드로이드가 죽임). 하던 일은 기록에 남아 있어 recover 가 되돌리거나 끝낸다 */
        LOST
    }

    /** @param json 엔진의 답. 없거나 읽지 못했으면 빈 객체 */
    record Answer(End end, JSONObject json) {
        JSONObject error() { return object("error"); }
        JSONObject result() { return object("result"); }
        private JSONObject object(String key) { return json.optJSONObject(key) == null ? new JSONObject() : json.optJSONObject(key); }
    }

    private static final String TAG = Extensions.TAG;
    /** 로그에 남기는 출력의 길이 (logcat 한 줄은 4KB 에서 잘린다) */
    private static final int LOG_CHARS = 3000;

    private final Guest guest;

    GuestEngine(Guest guest) { this.guest = guest; }

    /**
     * @param out     출력을 받을 파일
     * @param started 띄운 프로세스. 그만두려면 {@link Process#destroy} 하고 답은 그대로 기다린다
     */
    Answer run(File out, Consumer<Process> started, String... args) throws IOException, InterruptedException {
        Process p = guest.start(List.of(args), out);
        started.accept(p);
        int exit = p.waitFor();
        Answer a = read(exit, out);
        Log.i(TAG, "엔진 " + args[0] + " → " + exit + " " + a.end);
        return a;
    }

    private static Answer read(int exit, File out) throws IOException {
        if (out.length() > MAX_ANSWER) {
            Log.w(TAG, "엔진의 답이 너무 큼: " + out.length() + " 바이트");
            return new Answer(exit == 0 ? End.DONE : End.LOST, new JSONObject());
        }
        String text = new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8).strip();
        String last = text.substring(text.lastIndexOf('\n') + 1);
        JSONObject json = null;
        try {
            if (last.startsWith("{")) json = new JSONObject(last);
        } catch (JSONException e) {
            Log.w(TAG, "엔진의 답을 읽지 못함", e);
        }
        if (exit != 0 || json == null || !last.equals(text)) Log.w(TAG, "엔진의 출력 (끝 코드 " + exit + "): " + text.substring(Math.max(0, text.length() - LOG_CHARS)));
        End end = json == null && exit != 0 ? End.LOST : switch (exit) {
            case 0 -> End.DONE;
            case 1 -> End.FAILED;
            case 2 -> End.REFUSED;
            case 3 -> End.BUSY;
            default -> End.LOST;
        };
        return new Answer(end, json == null ? new JSONObject() : json);
    }
}
