package io.github.gjaku1031.pocketop.vm;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/**
 * 우분투를 까는 일의 한때. 우분투가 사건으로 알린다 (vm/system/README.md "앱에 알리는 것"). 앱보다 우분투 쪽이 먼저 바뀔 수 있어 모르는 이름도 받는다.
 *
 * @param what    하는 일의 이름
 * @param step    몇 번째 걸음인지. 모르면 0
 * @param of      걸음의 수. 모르면 0
 * @param percent 이 걸음에서 한 만큼. 모르면 -1
 * @param bytes   받은 양 (바이트)
 * @param total   받을 양 (바이트). 받는 걸음이 아니면 0
 * @param retryS  안 되어 이만큼 뒤에 스스로 다시 한다 (초). 아니면 0
 * @param error   안 된 까닭의 이름. 없으면 빈 글
 */
public record InstallStep(String what, int step, int of, int percent, long bytes, long total, int retryS, String error) {
    /** 가상 머신이 켜지기를 기다린다 */
    static final InstallStep STARTING = new InstallStep("start", 0, 0, -1, 0, 0, 0, "");
    /** 갑자기 꺼졌던 디스크를 살핀다 */
    static final InstallStep CHECKING = new InstallStep("check", 0, 0, -1, 0, 0, 0, "");

    static InstallStep of(JSONObject e) {
        return new InstallStep(e.optString("what"), e.optInt("step"), e.optInt("of"), e.optInt("percent", -1), e.optLong("bytes"), e.optLong("total"),
                "retrying".equals(e.optString("state")) ? Math.max(1, e.optInt("retry_s", 1)) : 0, e.optString("error"));
    }

    /** @return 아무 걸음도 하지 않은 것 */
    public static InstallStep none() { return new InstallStep("", 0, 0, -1, 0, 0, 0, ""); }

    /**
     * 멈춘 까닭만 바꾼 것.
     *
     * @param why 까닭의 이름. 없으면 빈 글
     * @return 걸음은 그대로이고 그 걸음에서 한 양은 없는 것
     */
    public InstallStep stopped(String why) { return new InstallStep(what, step, of, -1, 0, 0, 0, why); }

    /** {@link #of(JSONObject)} 로 되읽는 꼴. 걸음과 까닭만 */
    JSONObject json() throws JSONException { return new JSONObject().put("what", what).put("step", step).put("of", of).put("error", error); }

    /** @return 네트워크로 받는 걸음이면 true */
    public boolean downloads() {
        return switch (what) {
            case "ubuntu", "system", "desktop" -> true;
            default -> total > 0;
        };
    }

    /** @return 이 걸음에서 한 양. {@link #all} 과 같은 단위 */
    public long done() { return total > 0 ? Math.min(bytes, total) : Math.max(0, percent); }

    /** @return 이 걸음의 전체. 얼마나 했는지 모르면 0 */
    public long all() { return total > 0 ? total : percent >= 0 ? 100 : 0; }

    /** @return 보일 글: 걸음, 하는 일, 받은 양, 다시 해 보는 중이면 그 까닭. 부른 스레드의 언어 */
    public String text() {
        StringBuilder b = new StringBuilder();
        if (of > 0) b.append(step).append('/').append(of).append(" · ");
        b.append(name());
        if (total > 0) b.append(" · ").append(mb(done())).append(" / ").append(mb(total));
        if (!error.isEmpty()) b.append(" · ").append(problem(error));
        if (retryS > 0) b.append(" · ").append(Texts.get(R.string.setup_retry, retryS));
        return b.toString();
    }

    /** @return 하는 일의 글. 모르는 이름이면 null */
    public ShownText doing() {
        int id = switch (what) {
            case "start" -> R.string.vm_starting;
            case "check" -> R.string.setup_check;
            case "clock" -> R.string.setup_clock;
            case "ubuntu" -> R.string.setup_ubuntu;
            case "unpack" -> R.string.setup_unpack;
            case "system" -> R.string.setup_system;
            case "system-setup" -> R.string.setup_system_setup;
            case "desktop" -> R.string.setup_desktop;
            case "desktop-setup" -> R.string.setup_desktop_setup;
            case "system-check", "desktop-check" -> R.string.setup_files_check;
            default -> what.isEmpty() ? R.string.job_name_base : 0;
        };
        return id == 0 ? null : ShownText.of(id);
    }

    private String name() {
        ShownText t = doing();
        return t == null ? what : t.get();
    }

    /** @return 무엇이 문제인지 짧게 */
    private static String problem(String error) {
        return switch (error) {
            case "clock" -> Texts.get(R.string.setup_wait_clock);
            case "network" -> Texts.get(R.string.setup_wait_network);
            case "held" -> Texts.get(R.string.setup_wait_held);
            case "blocked" -> Texts.get(R.string.setup_wait_blocked);
            case "signature" -> Texts.get(R.string.setup_wait_signature);
            case "busy" -> Texts.get(R.string.setup_wait_busy);
            default -> error;
        };
    }

    /**
     * 그만둔 까닭과 할 일.
     *
     * @param error 사건의 {@code error}
     * @return 보일 글. 부른 스레드의 언어
     */
    static String failure(String error) {
        return switch (error) {
            case "clock" -> Texts.get(R.string.setup_failed_clock);
            case "network", "held" -> Texts.get(R.string.setup_failed_network);   // 폰이 오프라인이면 앱이 길을 정하지 못해 held 로 남는다
            case "blocked" -> Texts.get(R.string.setup_failed_blocked);
            case "signature" -> Texts.get(R.string.setup_failed_signature);
            case "space" -> Texts.get(R.string.setup_failed_space);
            case "disk-write" -> Texts.get(R.string.setup_failed_write);
            case "packages" -> Texts.get(R.string.setup_failed_packages);
            case "busy" -> Texts.get(R.string.setup_failed_busy);
            case "disk-missing", "disk-unreadable", "disk-unknown", "no-init" -> Texts.get(R.string.setup_failed_disk, error);
            default -> Texts.get(R.string.setup_failed_other, error);
        };
    }

    private static String mb(long bytes) { return String.format(Locale.ROOT, "%d MB", bytes >> 20); }
}
