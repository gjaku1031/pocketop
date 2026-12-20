package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;

/**
 * 예약한 일: 부른 쪽을 끝내는 일(업데이트 설치·우분투 교체·백업 가져오기·설정 가져오기)은 "예약하고 바로 답" 한다. 끝난 뒤에는 답할 곳이 없다.
 * 명령은 예약했다는 답을 먼저 돌려주고, 일은 조금 뒤 다른 스레드에서 돈다: 그 사이 답이 부른 쪽(게스트의 pocketop)에 닿는다.
 * 어디까지 됐는지는 파일 하나({@code files/mcp/last-job.json})와 {@link CommandStatus#lastJob} 에 남긴다. Pocketop 이 다시 떠도 파일에서 읽어
 * 폰 머리줄과 {@code pocketop_status} 가 보여 준다. 한 번에 하나만 돈다.
 */
public final class Jobs {
    /** 답이 부른 쪽에 닿을 시간 */
    public static final long DELAY_MS = 2000;

    /** 예약한 일의 몸통 */
    public interface Work {
        /**
         * 일을 한다. 예약한 뒤 {@link #DELAY_MS} 지나 다른 스레드에서 불린다.
         *
         * @param job 진행·끝을 남기는 손잡이
         * @return 결과 한 줄 (사람이 읽는 글)
         * @throws Exception 실패. 그 까닭이 마지막 결과로 남고 사람에게 알린다
         */
        String run(Job job) throws Exception;
    }

    /** 도는 일이 제 상태를 남기는 손잡이 */
    public final class Job {
        final String title;
        Job(String title) { this.title = title; }

        /**
         * 진행 한 줄을 파일과 폰 머리줄에 남긴다.
         *
         * @param text 사람이 읽는 한 줄
         */
        public void note(String text) { write(title, "doing", text, null, null); }
        /**
         * 끝을 미리 적는다: 이 뒤에 Pocketop 프로세스를 내리는 일(설정·백업 가져오기)은 돌아와 적을 수 없다.
         *
         * @param text 결과 한 줄
         */
        public void done(String text) { write(title, "done", text, null, null); }
        /**
         * 끝을 미리 적고, 다시 뜬 Pocketop 이 폰 머리줄에 한 번 알릴 글을 남긴다 ({@link #load} 가 돌려준다. 예: 백업 가져오기 성공).
         *
         * @param text     결과 한 줄
         * @param announce 다시 뜬 Pocketop 이 머리줄에 한 번 보일 글
         */
        public void done(String text, String announce) { write(title, "done", text, null, announce); }
        /**
         * 다시 뜬 Pocketop 의 판이 versionCode 면 성공으로 읽게 적는다 (업데이트 설치: 성공하면 프로세스가 내려가 결과를 적을 수 없다).
         *
         * @param versionCode 설치가 되면 뜰 판의 versionCode
         * @param text        그동안의 진행 한 줄
         */
        public void expectVersion(int versionCode, String text) { write(title, "doing", text, versionCode, null); }
    }

    private final File file;
    private final Consumer<Runnable> later;
    private final Consumer<String> failed;
    private boolean running;
    /** 도는 일의 제목 (없으면 null) */
    private String runningTitle;

    /**
     * 예약한 일을 만든다. 파일은 {@code last-job.json}.
     *
     * @param dir files/mcp
     * @param later 일을 다른 스레드에서 {@link #DELAY_MS} 뒤에 돌리는 길
     * @param failed 안 된 일을 사람에게 알린다 (무엇이 왜, 한 줄): 부른 쪽은 '예약했어요' 라는 답만 이미 받았다
     */
    public Jobs(File dir, Consumer<Runnable> later, Consumer<String> failed) {
        this.file = new File(dir, "last-job.json");
        this.later = later;
        this.failed = failed;
    }

    /**
     * Pocketop 이 뜰 때: 파일의 마지막 일을 {@link CommandStatus} 에 올린다. '하는 중' 으로 남은 일은 그 사이 프로세스가 내려간 것이다 —
     * 판을 기다리던 일(업데이트 설치)이면 지금 판과 견주고, 아니면 끝을 모른다고 적는다.
     *
     * @param versionCode 지금 앱의 versionCode
     * @return 끝난 일이 다시 뜬 Pocketop 에 남긴 알릴 글 ({@link Job#done(String, String)}). 한 번만 돌려주고 지운다. 없으면 null
     */
    public String load(int versionCode) {
        try {
            if (!file.isFile()) return null;
            JSONObject o = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            String title = o.optString("title"), state = o.optString("state"), text = o.optString("text");
            if (state.equals("doing") || state.equals("scheduled")) {
                if (o.has("expectVersion")) {
                    boolean ok = o.optInt("expectVersion") == versionCode;
                    write(title, ok ? "done" : "failed", Texts.get(ok ? R.string.job_installed : R.string.job_not_installed, versionCode), null, null);
                    return null;
                }
                write(title, "failed", Texts.get(R.string.job_interrupted, text), null, null);
                return null;
            }
            String announce = o.optString("announce", null);
            if (announce == null) {
                CommandStatus.setLastJob(line(title, state, text));
                return null;
            }
            write(title, state, text, null, null);   // 한 번 알렸다: 다음에 뜬 Pocketop 은 또 알리지 않는다
            return announce;
        } catch (IOException | JSONException e) {
            android.util.Log.w(Commands.TAG, "예약한 일의 기록을 읽지 못함", e);
            return null;
        }
    }

    /**
     * 일을 예약한다. 한 번에 하나만.
     *
     * @param title 일의 제목 (머리줄·종료 타일)
     * @param work  할 일
     * @return 예약했다는 답. 이미 도는 일이 있으면 그 사실 (예약하지 않는다)
     */
    public synchronized Reply schedule(String title, Work work) {
        if (running) return Reply.fail(Texts.get(R.string.job_busy, title, CommandStatus.lastJob()));
        running = true;
        runningTitle = title;
        Job job = new Job(title);
        write(title, "scheduled", Texts.get(R.string.job_soon), null, null);
        later.accept(() -> {
            try {
                job.note(Texts.get(R.string.job_doing));
                String result = work.run(job);
                if (result != null) job.done(result);
            } catch (Exception e) {
                String text = FailureText.of(Commands.TAG, Texts.get(R.string.cmd_failed, title), e);
                write(title, "failed", text, null, null);
                failed.accept(text);
            } finally {
                synchronized (Jobs.this) { running = false; runningTitle = null; }
            }
        });
        return Reply.ok(Texts.get(R.string.job_accepted, title));
    }

    /**
     * 예약했거나 도는 일의 제목. 종료 타일이 그동안 끄지 않는다 (끄면 일이 반쯤 된 채 남는다).
     *
     * @return 제목 (백업 가져오기·우분투 교체·업데이트 설치 …), 없으면 null
     */
    public synchronized String running() { return runningTitle; }

    private static String line(String title, String state, String text) {
        String s = Texts.get(state.equals("done") ? R.string.job_done : state.equals("failed") ? R.string.job_failed
                : state.equals("scheduled") ? R.string.job_scheduled : R.string.job_doing);
        return title + " — " + s + (text == null || text.isEmpty() ? "" : ": " + text);
    }

    private synchronized void write(String title, String state, String text, Integer expectVersion, String announce) {
        CommandStatus.setLastJob(line(title, state, text));
        try {
            JSONObject o = new JSONObject().put("title", title).put("state", state).put("text", text).put("at", System.currentTimeMillis());
            if (expectVersion != null) o.put("expectVersion", expectVersion);
            if (announce != null) o.put("announce", announce);
            File dir = file.getParentFile();
            if (dir != null) dir.mkdirs();
            File tmp = new File(dir, file.getName() + ".tmp");
            Files.write(tmp.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | JSONException e) {
            android.util.Log.w(Commands.TAG, "예약한 일의 기록을 쓰지 못함", e);
        }
    }
}
