package io.github.gjaku1031.pocketop.failure;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.PortUnreachableException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.file.NoSuchFileException;
import java.security.cert.CertificateException;
import java.util.Locale;
import java.util.function.Function;

import javax.net.ssl.SSLException;

/**
 * 예외 → 사용자에게 보일 실패 한 줄. 화면에는 "무엇이 안 됐는지: 까닭과 할 일" 을 앱의 언어로, 예외 원문은 앱 로그(pocketop log read)에만.
 * 까닭은 감싼 예외까지 안쪽으로 내려가며 처음 알아본 것이다: {@link ShownFailure} 면 그 글, 아니면 예외 종류·errno 이름으로 고른 {@link Reason}.
 * 앱에서 예외 글(getMessage·toString)을 읽는 곳은 여기 하나다 (CI tools/ci/error-text-check.py 가 다른 곳을 막는다).
 * 안드로이드 API 는 Log 만 쓴다 (FailureTextTest).
 */
public final class FailureText {
    /** 예외 종류로 고른 까닭. 글은 "무엇이 안 됐는지" 뒤에 붙어 할 일까지 말한다 */
    public enum Reason {
        SPACE(R.string.fail_space),
        PERMISSION(R.string.fail_permission),
        NOT_FOUND(R.string.fail_not_found),
        NO_HOST(R.string.fail_no_host),
        NO_RESPONSE(R.string.fail_no_response),
        TIMEOUT(R.string.fail_timeout),
        SECURE(R.string.fail_secure),
        DROPPED(R.string.fail_dropped),
        TRUNCATED(R.string.fail_truncated),
        STOPPED(R.string.fail_stopped),
        MEMORY(R.string.fail_memory),
        OTHER(R.string.fail_other);

        private final int text;

        Reason(int text) { this.text = text; }

        /**
         * 이 까닭의 글을 앱의 언어로 꺼낸다 ({@code R.string.fail_*}).
         *
         * @return "무엇이 안 됐는지: " 뒤에 붙일 까닭과 할 일
         */
        public String text() { return Texts.get(text); }
    }

    /** 감싼 예외를 이만큼까지만 내려간다 (스스로를 감싼 사슬 막이) */
    private static final int DEPTH = 10;

    private FailureText() { }

    /**
     * 예외를 로그에 남기고(tag, what, 스택) 사용자에게 보일 한 줄 "what: 까닭" 을 준다.
     *
     * @param tag  로그 태그 (경고 수준으로 남긴다)
     * @param what 무엇이 안 됐는지 (예: "백업을 내보내지 못했어요"). 로그 글로도 쓴다
     * @param e    실패한 예외. 감싼 예외까지 내려가며 까닭을 찾는다
     * @return 화면에 보일 한 줄
     */
    public static String of(String tag, String what, Throwable e) {
        Log.w(tag, what, e);
        return what + ": " + text(e);
    }

    /**
     * 까닭과 할 일 한 마디: 사슬에서 처음 만난 {@link ShownFailure} 의 글, 없으면 {@link #reason} 의 글. 로그는 남기지 않는다 (부르는 쪽이 이미 남겼을 때).
     *
     * @param e 실패한 예외 (null 이면 {@link Reason#OTHER} 의 글)
     * @return 화면에 보일 까닭 (null 아님)
     */
    public static String text(Throwable e) {
        String s = walk(e, t -> t instanceof ShownFailure && t.getMessage() != null && !t.getMessage().isEmpty() ? t.getMessage() : null,
                Reason::text);
        return s != null ? s : Reason.OTHER.text();
    }

    /**
     * 감싼 예외까지 내려가며 처음 알아본 까닭. ShownFailure 의 글은 보지 않는다 (글은 {@link #text}).
     *
     * @param e 실패한 예외 (null 이면 OTHER)
     * @return 알아본 까닭. 모르면 {@link Reason#OTHER}
     */
    public static Reason reason(Throwable e) {
        Reason r = walk(e, t -> null, g -> g);
        return r != null ? r : Reason.OTHER;
    }

    /**
     * 감싼 예외까지 안쪽으로 내려가며 처음 알아본 까닭을 영역의 말로 (영역마다의 실패 문구가 이 사슬·일반 표를 같이 쓴다, 예: 문라이트 StreamFailure).
     * 예외 하나마다 먼저 own(그 영역만 아는 것: HTTP 거절 코드 등)을 묻고, null 이면 일반 까닭({@link Reason})을 general 로 바꾼다.
     * general 이 null 이면 그 영역에선 모르는 것으로 보고 더 안쪽을 본다. 끝까지 모르면 null.
     *
     * @param e       실패한 예외. 사슬은 {@code DEPTH}(10) 겹까지만 본다
     * @param own     예외 하나를 영역의 말로 바꾼다. 모르면 null
     * @param general 일반 까닭을 영역의 말로 바꾼다. 그 영역에서 쓰지 않을 까닭이면 null
     * @param <R>     영역의 말 (글이나 영역의 enum 등)
     * @return 처음 알아본 것. 끝까지 모르면 null
     */
    public static <R> R walk(Throwable e, Function<Throwable, R> own, Function<Reason, R> general) {
        int depth = 0;
        for (Throwable t = e; t != null && depth < DEPTH; t = t.getCause(), depth++) {
            R r = own.apply(t);
            if (r != null) return r;
            Reason g = one(t);
            r = g == null ? null : general.apply(g);
            if (r != null) return r;
        }
        return null;
    }

    /** 예외 하나의 까닭 (감싼 것은 보지 않는다). 모르면 null */
    private static Reason one(Throwable t) {
        String m = t.getMessage() == null ? "" : t.getMessage();
        String low = m.toLowerCase(Locale.ROOT);
        // libcore 는 errno 이름을 글에 넣는다: "write failed: ENOSPC (No space left on device)"
        if (m.contains("ENOSPC") || low.contains("no space left")) return Reason.SPACE;
        if (t instanceof SecurityException || m.contains("EACCES") || m.contains("EPERM") || low.contains("permission denied")) return Reason.PERMISSION;
        if (t instanceof FileNotFoundException || t instanceof NoSuchFileException || m.contains("ENOENT") || low.contains("no such file"))
            return Reason.NOT_FOUND;
        if (t instanceof UnknownHostException) return Reason.NO_HOST;
        if (t instanceof ConnectException || t instanceof NoRouteToHostException || t instanceof PortUnreachableException) return Reason.NO_RESPONSE;
        if (t instanceof SocketTimeoutException || (t instanceof InterruptedIOException && low.contains("timeout"))) return Reason.TIMEOUT;
        if (t instanceof SSLException || t instanceof CertificateException) return Reason.SECURE;
        if (t instanceof SocketException) return Reason.DROPPED;
        if (t instanceof EOFException) return Reason.TRUNCATED;
        if (t instanceof InterruptedIOException || t instanceof InterruptedException) return Reason.STOPPED;
        if (t instanceof OutOfMemoryError) return Reason.MEMORY;
        return null;
    }
}
