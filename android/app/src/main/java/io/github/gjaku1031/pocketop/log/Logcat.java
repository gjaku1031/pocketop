package io.github.gjaku1031.pocketop.log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * 이 폰의 logcat 을 돌려 고른 줄을 읽는다. 돌리지 못한 것({@link NotRun})과 읽었는데 비어 있는 것을 가른다: 루트 도구가 logcat 자리에
 * 다른 파일을 끼워 둔 폰에서는 앱이 그 파일을 실행하지 못하는데, 가르지 않으면 "기록 없음" 이나 옛 기록이 지금 것처럼 보인다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
@NotShown("예외의 글: 로그로만")
public final class Logcat {
    /** logcat 을 실행하지 못했다. 원래 까닭은 로그에만 쓴다 */
    public static final class NotRun extends IOException {
        NotRun(String what, Throwable cause) { super(what, cause); }
    }

    private Logcat() { }

    /**
     * 끝까지 돌려 고른 줄을 준다. 막히며 돈다 (뒷 스레드에서).
     *
     * @param argv 프로그램과 인자 (끝나는 것: {@code -d} 나 {@code -t})
     * @param pick 담을 줄
     * @return 담은 줄들, 오래된 것부터
     * @throws NotRun      실행하지 못했거나, 담을 줄 없이 실패로 끝났다
     * @throws IOException 읽는 중에 끊겼다
     */
    public static List<String> read(List<String> argv, Predicate<String> pick) throws IOException {
        Process p;
        try {
            p = new ProcessBuilder(argv).redirectErrorStream(true).start();
        } catch (IOException e) {
            throw new NotRun("logcat 을 실행하지 못함", e);
        }
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) if (pick.test(l)) out.add(l);
            int exit = p.waitFor();
            // 담은 줄이 있으면 쓴다: 버퍼 하나를 못 읽어도 나머지는 나온다
            if (exit != 0 && out.isEmpty()) throw new NotRun("logcat 이 실패로 끝남 (" + exit + ")", null);
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("logcat 을 기다리다 멈춤");
        } finally {
            p.destroy();
        }
    }
}
