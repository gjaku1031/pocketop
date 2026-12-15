package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;

/**
 * 확장의 부탁 (게스트 명령 {@code pocketop-ext}, 규격 4.3, ADR-0048): 예·아니오, 비밀값, 공유 시트, 알림, 제 설정값.
 * <ul>
 * <li>누가 부르는지는 부르는 쪽의 말이 아니라 프로세스의 조상에서 온다 ({@link io.github.gjaku1031.pocketop.guest.GuestCaller}).
 *     깔린 확장이 아니면 받지 않는다.</li>
 * <li>요청의 제목은 앱이 쓴다. 지난 알림과 로그에는 제목만 남으므로 확장이 쓴 글과 비밀값은 거기 남지 않는다.
 *     {@code notify} 의 글만은 오른쪽 칸의 알림 목록({@link SideAlerts})에, 에이전트의 알림이면 폰의 알림에도 보인다 (메모리와 화면에만).</li>
 * <li>확장이 쓴 글은 본문에서 앱의 글 뒤에 온다: 앱의 글인 척하거나 앱의 글을 화면 밖으로 밀어내지 못한다.</li>
 * <li>생체 확인이 드는 허용({@link PocketopRequest.Kind#APPROVE})은 만들지 않는다: 이 길로 확인 창을 띄울 수 없다.</li>
 * </ul>
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class Asks {
    /** 폰의 것 (운영은 {@link AndroidAskPort}) */
    public interface Port {
        /** 깔린 확장의 이름 (다듬기 전의 것). 깔려 있지 않으면 null */
        String name(String id);
        /** 확장의 요청을 받는다 (설정) */
        boolean on();
        boolean blocked(String id);
        void block(String id);
        /** 사람이 알림을 통째로 끈 확장들 */
        Set<String> muted();
        /** 알림을 끈 대상들 */
        MutedTargets mutedTargets();
        void muteTarget(String ext, String target, boolean off);
        /** 잠깐 알림 (폰 머리줄, 모니터 구석) */
        void toast(String text);
        /** 오른쪽 칸의 알림 목록 ({@link SideAlerts#add}) */
        void alert(ExtensionAlerts.Alert a);
        /** 그 묶음의 줄을 거둔다 ({@link SideAlerts#clear}) */
        void clear(String ext, String tag);
        /** 폰의 공유 시트. 열지 못했으면 false */
        boolean share(String title, String text);
        /** {@link ExtensionSettings#get} */
        String setting(String ext, String id);
        /** {@link ExtensionSettings#set} */
        boolean set(String ext, String id, String value) throws IOException;
    }

    /** 끝 코드 (규격 4.3 의 표). 5(앱에 닿지 못함)는 게스트의 명령이 낸다 */
    static final int DONE = 0, NO = 1, EXPIRED = 2, REFUSED = 3, UNKNOWN = 4, FAILED = 5, BAD = 6;

    /** out 은 부른 쪽의 표준 출력에 낼 글 (비밀값, 설정값). 없으면 null. 받은 쪽이 쓰고 지운다 */
    record Reply(int code, char[] out) {
        Reply(int code) { this(code, null); }
        @Override public String toString() { return "Reply[" + code + "]"; }
    }

    /** 글의 상한 (글자): 폰 모달의 본문 자리에 들어와 읽을 만한 길이. 공유하는 글은 규격의 값이다 */
    static final int TITLE = 80, TEXT = 500, SHARED = 4096;
    /** {@code notify --open} 의 인자 수와 하나의 길이 (#195) */
    static final int OPEN_ARGS = 16, OPEN_ARG = 200;
    /** {@code notify --agent} 가 받는 것 (#195) */
    static final java.util.Set<String> AGENTS = java.util.Set.of("claude", "codex", "other");
    /** 확장 하나가 끌 수 있는 대상의 수. 사람이 MCP 로 끄는 것은 세지 않는다 */
    static final int MUTED = 200;
    private static final int WAIT = 60, WAIT_MIN = 5, WAIT_MAX = 600;

    private static final class BadRequest extends Exception {
        BadRequest(String why) { super(why); }
    }

    private final Port port;
    private final Notices notices;
    private final AskLimit limit;
    private final AlertTargets heard;

    public Asks(Port port, Notices notices, LongSupplier clock) {
        this.port = port;
        this.notices = notices;
        this.limit = new AskLimit(clock);
        this.heard = new AlertTargets(port);
    }

    /** 사람과 MCP 가 보고 끄고 켜는 쪽. 확장은 이 길로 오지 못한다 */
    public AlertTargets targets() { return heard; }

    /**
     * 부탁 하나. 사람의 답을 기다린다. 부른 쪽이 먼저 끝나면 이 스레드를 멈춘다: 모달도 내려간다.
     *
     * @param callers 부른 프로그램을 띄운 확장들, 가까운 것부터
     */
    Reply answer(List<String> callers, String request) throws InterruptedException {
        String id = callers.isEmpty() ? null : callers.get(0), given = id == null ? null : port.name(id);
        if (given == null) return new Reply(REFUSED);
        Reply value = value(id, request);
        if (value != null) return value;
        if (!port.on()) return new Reply(REFUSED);
        for (String c : callers) if (port.blocked(c)) return new Reply(REFUSED);
        String name = shown(id, given);
        try {
            JSONObject o = new JSONObject(request);
            switch (o.optString("do")) {
                case "notify": {
                    String title = line(o, "title", false), text = text(o, "text", TEXT, true);
                    String tag = o.has("tag") ? o.getString("tag") : null;   // 보이지 않는 글이라 다듬지 않는다
                    if (tag != null && (tag.isEmpty() || tag.codePointCount(0, tag.length()) > TITLE)) throw new BadRequest("tag");
                    String target = o.has("target") ? target(o) : null;
                    if (tag == null) tag = target;
                    String agent = o.has("agent") ? o.getString("agent") : null;
                    if (agent != null && !AGENTS.contains(agent)) throw new BadRequest("agent");
                    List<String> open = open(o);
                    if (target != null) heard.heard(id, target);
                    for (String c : callers) if (port.muted().contains(c)) return new Reply(REFUSED);
                    if (target != null && port.mutedTargets().of(id).contains(target)) return new Reply(REFUSED);   // 세기 전에: 꺼 둔 대상이 남은 대상의 몫을 쓰지 않는다
                    if (!limit.tell(callers, tag)) return new Reply(REFUSED);
                    notices.tell(Texts.get(R.string.ask_told, name));
                    port.toast(name + ": " + (title.isEmpty() ? "" : title + " — ") + text.replace('\n', ' '));
                    port.alert(new ExtensionAlerts.Alert(id, name, tag, title, text, !o.optBoolean("quiet") && limit.aloud(callers), agent, open));
                    return new Reply(DONE);
                }
                case "confirm": {
                    String title = line(o, "title", true), text = text(o, "body", TEXT, false);
                    return ask(callers, o, PocketopRequest.act(null, Texts.get(R.string.ask_confirm, name),
                            body(callers, null, text.isEmpty() ? title : title + "\n\n" + text), Texts.get(R.string.ask_yes)), Texts.get(R.string.ask_no));
                }
                case "secret": {
                    String title = line(o, "title", true);
                    return ask(callers, o, PocketopRequest.secret(Texts.get(R.string.ask_secret, name),
                            body(callers, Texts.get(R.string.ask_secret_goes, name), title), Texts.get(R.string.ask_secret_hint)), null);
                }
                case "share": {
                    String title = line(o, "title", false), text = text(o, "text", SHARED, true);
                    Reply r = ask(callers, o, PocketopRequest.act(null, Texts.get(R.string.ask_share, name),
                            body(callers, Texts.get(R.string.ask_share_goes), title.isEmpty() ? text : title + "\n\n" + text), Texts.get(R.string.ask_share_yes)), null);
                    if (r.code != DONE) return r;
                    return new Reply(port.share(o.optString("title"), o.getString("text")) ? DONE : FAILED);
                }
                default: return new Reply(UNKNOWN);
            }
        } catch (JSONException | BadRequest e) {
            return new Reply(BAD);   // 까닭에 확장의 글이 들 수 있어 로그에 적지 않는다
        }
    }

    /** 제 설정값 읽기와 쓰기, 제 대상의 알림 끄기와 켜기. 아니면 null. 사람에게 가는 것이 없으므로 요청을 막아 두었어도 된다: 알림이 싫어 막은 확장이 고장 나지 않는다 */
    private Reply value(String ext, String request) {
        try {
            JSONObject o = new JSONObject(request);
            String what = o.optString("do");
            switch (what) {
                case "get":
                    String value = port.setting(ext, o.getString("setting"));
                    return value == null ? new Reply(BAD) : new Reply(DONE, value.toCharArray());
                case "set": return new Reply(port.set(ext, o.getString("setting"), o.getString("value")) ? DONE : BAD);
                case "clear":   // 제 묶음만: 열쇠가 확장의 id 아래에 있다
                    if (!(o.opt("tag") instanceof String tag) || tag.isEmpty() || tag.codePointCount(0, tag.length()) > TITLE) throw new BadRequest("tag");
                    port.clear(ext, tag);
                    return new Reply(DONE);
                case "muted": return new Reply(DONE, String.join("\n", port.mutedTargets().of(ext)).toCharArray());
                case "mute": case "unmute":
                    String target = target(o);
                    boolean off = what.equals("mute");
                    Set<String> muted = port.mutedTargets().of(ext);
                    if (off == muted.contains(target)) return new Reply(DONE);
                    if (off && muted.size() >= MUTED) return new Reply(FAILED);
                    port.muteTarget(ext, target, off);
                    return new Reply(DONE);
                default: return null;
            }
        } catch (JSONException | BadRequest e) {
            return new Reply(BAD);
        } catch (IOException e) {
            Log.w("PocketopExtension", Installed.word(ext) + " 의 설정값을 적지 못함", e);
            return new Reply(FAILED);
        }
    }

    private Reply ask(List<String> callers, JSONObject o, PocketopRequest r, String no) throws InterruptedException, BadRequest {
        int wait = o.optInt("timeout", WAIT);
        if (wait < WAIT_MIN || wait > WAIT_MAX) throw new BadRequest("timeout");
        if (!limit.ask(callers)) return new Reply(REFUSED);
        Boolean refused = null;
        try {
            Notices.Answer a = notices.ask(r.from(no, Texts.get(R.string.ask_block)), wait * 1000L);
            Outcome out = a.outcome();
            refused = out != Outcome.ALLOWED && out != Outcome.ENTERED;
            // 부른 확장 모두: 남의 명령을 거쳐 물은 쪽도 사람이 막은 것이다. 깔린 것만: 조상의 환경에는 아무 글이나 넣을 수 있고, 저장된 목록에 꼴이 틀린 것이 들면 설정 가져오기가 목록을 통째로 버린다
            if (out == Outcome.BLOCKED) for (String c : callers) if (port.name(c) != null) port.block(c);
            return switch (out) {
                case ALLOWED -> new Reply(DONE);
                case ENTERED -> new Reply(DONE, a.secret());
                case EXPIRED -> new Reply(EXPIRED);
                case BLOCKED -> new Reply(REFUSED);
                default -> new Reply(NO);
            };
        } finally {
            limit.answered(callers, refused);
        }
    }

    // ================= 글 =================
    /** 깔린 뒤에 제 manifest 를 고쳐 앱의 이름을 댈 수 있다: 설치 때와 같은 규칙으로 다시 본다 */
    private static String shown(String id, String given) { return UntrustedText.startsWithAppName(given) ? id : UntrustedText.name(given, id); }

    /** 앱의 글 (어느 확장인지, 무엇이 되는지) 다음에 확장의 글 */
    private String body(List<String> callers, String goes, String theirs) {
        List<String> lines = new ArrayList<>();
        if (goes != null) lines.add(goes);
        lines.add(Texts.get(R.string.ask_id, callers.get(0)));
        for (String c : callers.subList(1, callers.size())) {
            String given = port.name(c);
            lines.add(Texts.get(R.string.ask_via, given == null ? Installed.word(c) : shown(c, given)));
        }
        lines.add(Texts.get(R.string.ask_theirs));
        return String.join("\n", lines) + "\n\n" + theirs;
    }

    /** 알림의 대상. 적어 둔 것과 견주므로 다듬지 않고, 다듬어야 할 것은 받지 않는다 */
    private static String target(JSONObject o) throws BadRequest {
        if (!(o.opt("target") instanceof String s) || !MutedTargets.valid(s)) throw new BadRequest("target");
        return s;
    }

    /** 줄을 누르면 돌릴 확장의 제 명령 (규격 4.3 의 {@code --open}). 첫 낱말이 명령의 이름 꼴인지만 본다: 그 확장이 내놓은 명령인지는 엔진이 기록에서 본다 */
    private static List<String> open(JSONObject o) throws BadRequest, JSONException {
        if (!o.has("open")) return List.of();
        if (!(o.get("open") instanceof org.json.JSONArray a) || a.length() == 0 || a.length() > OPEN_ARGS) throw new BadRequest("open");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            if (!(a.get(i) instanceof String s) || s.length() > OPEN_ARG || s.indexOf('\0') >= 0) throw new BadRequest("open");
            out.add(s);
        }
        if (!out.get(0).matches("[a-z0-9][a-z0-9._-]{0,63}")) throw new BadRequest("open");
        return out;
    }

    private static String line(JSONObject o, String key, boolean must) throws BadRequest {
        String s = text(o, key, TITLE, must);
        if (s.indexOf('\n') >= 0) throw new BadRequest(key);
        return s;
    }

    /** 확장이 쓴 글을 보일 꼴로: 줄마다 안 보이는 글자를 빼고 글 방향을 가둔다 */
    private static String text(JSONObject o, String key, int max, boolean must) throws BadRequest {
        Object v = o.opt(key);
        if (v == null && !must) return "";
        if (!(v instanceof String s) || s.codePointCount(0, s.length()) > max) throw new BadRequest(key);
        List<String> lines = new ArrayList<>();
        for (String l : s.split("\n", -1)) lines.add(UntrustedText.name(l, ""));
        String clean = String.join("\n", lines).strip();
        if (must && clean.isEmpty()) throw new BadRequest(key);
        return clean;
    }
}
