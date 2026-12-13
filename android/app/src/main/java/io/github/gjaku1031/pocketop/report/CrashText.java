package io.github.gjaku1031.pocketop.report;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * Java 크래시의 스택을 글로 (#23). {@code printStackTrace} 를 쓰지 않는다: 예외의 글에 든 줄바꿈 뒤는 {@link Redactor} 가 예외의 글인 줄 모른다.
 * 죽어 가는 프로세스에서 돈다: 다른 것을 부르지 않는다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class CrashText {
    /** 예외 하나의 스택에서 적는 위쪽 프레임. 끝없이 되부른 스택은 천 줄이 넘는다 */
    static final int FRAMES = 100;
    private static final int CAUSES = 10;

    private CrashText() { }

    static String of(Throwable crash) {
        StringBuilder sb = new StringBuilder();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable t = crash; t != null && seen.size() < CAUSES && seen.add(t); t = t.getCause()) {
            if (t != crash) sb.append("Caused by: ");
            sb.append(head(t.getClass().getName(), t.getMessage())).append('\n');
            StackTraceElement[] frames = t.getStackTrace();
            for (int n = 0; n < frames.length && n < FRAMES; n++) sb.append("\tat ").append(frames[n]).append('\n');
            if (frames.length > FRAMES) sb.append("\t... ").append(frames.length - FRAMES).append(" more\n");
        }
        return sb.toString();
    }

    /** 가리기가 예외인 줄 아는 이름일 때만 글을 붙인다 ({@link Redactor} 가 종류와 errno 만 남긴다) */
    private static String head(String name, String message) {
        return message == null || !Redactor.knowsException(name) ? name : name + ": " + message.replaceAll("\\s+", " ");
    }
}
