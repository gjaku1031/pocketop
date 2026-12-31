package io.github.gjaku1031.pocketop.clip;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayDeque;
import java.util.EnumMap;

/**
 * 폰 클립보드를 가운데 두고 Ubuntu 데스크탑·문라이트 PC 에 글을 나르는 판단. 각 쪽은 폰 클립보드와만 주고받는다.
 * <ul>
 * <li>폰 클립보드가 바뀌면({@link #phoneChanged}) 그 글을 아직 갖지 않은 쪽에 보낸다.</li>
 * <li>데스크탑에서 복사하면({@link #fromDesktop}) 폰 클립보드에 넣는다. 그 뒤 폰이 알리는 바뀜은 데스크탑에 되돌려 보내지 않는다
 *     (데스크탑은 이미 그 글을 갖고 있다 = 고리 막기). 문라이트 PC 에는 간다.</li>
 * <li>문라이트 PC 에서 가져오면({@link #fromPc}) 폰 클립보드와 데스크탑에 넣는다. PC 에는 되돌려 보내지 않는다.
 *     PC 클립보드가 지난번 가져온 뒤로 그대로면 넣지 않는다 (방금 폰에서 복사한 글을 PC 의 예전 글이 덮지 않게).</li>
 * <li>{@link #MAX_BYTES} 를 넘는 글은 어느 쪽에도 보내지 않는다.</li>
 * <li>그 쪽이 글을 갖는다고 기록하는 것은 다 보냈다는 알림(delivered)이 온 뒤다: 실패한 전송을 기록하면 같은 글을
 *     다시 복사해도 다시 보내지 않는다. 보내는 중에 같은 글이 또 오면 한 번 더 보낸다 (같은 글이라 해가 없다).</li>
 * <li>폰에 넣기는 늦게 끝난다 (셸 uid 의 상주를 거친다). 넣는 중에는({@link #phonePut} 전) 마지막으로 넣으라고 한 글이 아닌
 *     바뀜은 모두 건너뛴다: 앞 글을 넣었다는 늦은 알림, 넣기 전에 포커스를 얻어 읽은 옛 글({@code focused → sync}). 옛 글이 데스크탑·PC 로
 *     되돌아가 새 글을 덮지 않게. 그 짧은 동안 사용자가 폰에서 복사한 것도 건너뛰지만, Pocketop 이 포커스를 얻을 때 다시 읽는다.
 *     넣은 글 자체의 알림은 지금처럼 "마지막으로 본 폰 글과 같다" 로 막는다 (메아리 막기).</li>
 * <li>폰에 넣지 못했으면(셸 길·앱 길 모두) 폰 글을 모른다로 되돌린다 (하지 못한 것을 한 것으로 기록하지 않는다).</li>
 * </ul>
 * 비밀로 표시된 글은 그 표시와 함께 나르고, 데스크탑에는 복사할 때마다 한 번만 보낸다: 데스크탑이 다시 뜬 뒤에 폰에 남은 것을 읽어
 * 되살리지 않는다 ({@code gui.GuiLink} 도 보낸 비밀은 쥐지 않는다).
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험이 가짜 {@link Out} 로 돌린다). 메인 스레드에서만 부른다.
 * 로그에는 글 내용을 쓰지 않는다: 길이만, 비밀은 길이도 쓰지 않는다.
 */
@NotShown("디버그 인텐트의 답과 로그")
public final class ClipRelay {
    /** 이보다 큰 글(UTF-8 바이트)은 보내지 않는다. 데스크탑 컴포지터의 상한(wl_clipboard.c CLIP_MAX_BYTES)과 같다 */
    public static final int MAX_BYTES = 1024 * 1024;

    /** 폰 클립보드와 주고받는 쪽 */
    public enum Side {
        DESKTOP("데스크탑"), PC("문라이트 PC");
        final String label;
        Side(String label) { this.label = label; }
    }

    /**
     * 폰 클립보드에서 읽은 글
     *
     * @param text   글
     * @param secret 복사한 앱이 비밀로 표시했다
     * @param at     복사한 때 (안드로이드가 적은 것, 모르면 0). 같은 비밀을 다시 복사한 것을 알아본다
     */
    public record Copied(String text, boolean secret, long at) { }

    /** 실제로 나르는 길. 진짜는 {@link ClipboardHub} */
    public interface Out {
        /**
         * 그 쪽에 보낸다. 다 보냈으면 delivered 를 부른다 (곧바로, 또는 나중에 메인 스레드에서). 보내지 못했으면(스트림 중이 아님,
         * 연결 없음, PC 가 받지 않음 등) 부르지 않는다: 그 쪽이 무엇을 갖는지 기록하지 않는다
         *
         * @param to        보낼 쪽
         * @param text      보낼 글 ({@link #MAX_BYTES} 이하)
         * @param secret    복사한 앱이 비밀로 표시했다
         * @param delivered 다 보냈을 때 부를 것 (메인 스레드)
         */
        void send(Side to, String text, boolean secret, Runnable delivered);
        /**
         * 폰 클립보드에 넣는다. 늦게 끝나도 된다: 끝나면 메인 스레드에서 {@link #phonePut} 을 부른다 (넣었으면 그 글의 바뀜 알림이 온 뒤에,
         * 못 넣었으면 바로).
         * @param text 넣을 글
         * @param secret 복사한 앱이 비밀로 표시했다: 폰에서도 같은 표시로 넣는다
         */
        void toPhone(String text, boolean secret);
        /**
         * 로그 한 줄 (글 내용 없음)
         *
         * @param line 남길 줄
         */
        void log(String line);
    }

    private final Out out;
    /** 각 쪽이 지금 갖고 있다고 아는 글. 모르면 없음 */
    private final EnumMap<Side, String> known = new EnumMap<>(Side.class);
    /** 그 쪽이 새로 붙은 횟수 ({@link #sideUp}). 앞 연결로 보낸 것의 늦은 delivered 를 버린다 */
    private final EnumMap<Side, Integer> epoch = new EnumMap<>(Side.class);
    /** 마지막으로 본(또는 넣은) 폰 클립보드 글. 모르면 null */
    private String phone;
    /** 그 글을 복사한 때. Pocketop 이 넣은 것이라 아직 모르면 0 */
    private long phoneAt;
    /** 비밀로 표시된 마지막 글. 이 글은 어디서 다시 와도 비밀이다 (문라이트 PC 는 표시를 돌려주지 않는다) */
    private String secret;
    /** 폰에 넣으라고 했는데 아직 끝나지 않은 글 ({@link #phonePut} 전), 넣으라고 한 차례대로. 마지막이 지금 넣으려는 글 */
    private final ArrayDeque<String> putting = new ArrayDeque<>();
    /** 마지막으로 가져온 PC 클립보드 글 (줄바꿈을 LF 로 바꾼 것). 모르면 null */
    private String lastFromPc;
    /** 지금 폰 글이 생긴 뒤로 지금 PC 의 글을 한 번 보았다: 그 뒤에 다른 글이 오면 PC 에서 새로 복사한 것이다 ({@link #fromPc}) */
    private boolean pcSeen;

    /**
     * 판단하는 쪽을 만든다. 처음에는 어느 쪽이 무엇을 갖는지 모른다.
     *
     * @param out 실제로 나르는 길
     */
    public ClipRelay(Out out) { this.out = out; }

    /**
     * 마지막으로 본 폰 클립보드 글 (모르면 null)
     *
     * @return 폰 글, 모르면 null
     */
    public String phone() { return phone; }

    /**
     * 폰 클립보드의 글이 이것이다 (바뀜 알림, 또는 포커스를 다시 얻어 읽음). 글이 아니거나 비었으면 null·"".
     * 마지막으로 본 폰 글과 다른 새 글이었으면 true (포커스 계기가 이번엔 PC 에서 가져오지 않는 데 쓴다)
     *
     * @param text 읽은 폰 클립보드 글 (글이 아니거나 비었으면 null·"")
     * @return 새 글이었으면 참 (넣는 중이라 건너뛰었거나 너무 크면 거짓)
     */
    public boolean phoneChanged(String text) { return phoneChanged(new Copied(text, false, 0)); }

    /**
     * {@link #phoneChanged(String)} 와 같고, 비밀로 표시됐는지와 복사한 때를 함께 안다. 앞과 같은 비밀이라도 다시 복사한 것이면 새 글이다:
     * 데스크탑은 다시 뜨면 앞의 비밀을 잃는다
     *
     * @param now 읽은 폰 클립보드, 못 읽었으면 null
     * @return 새 글이었으면 참
     */
    public boolean phoneChanged(Copied now) {
        String text = now == null ? null : now.text;
        if (text == null || text.isEmpty()) return false;
        if (!putting.isEmpty() && !text.equals(putting.peekLast())) {
            out.log("폰 클립보드 바뀜 " + size(text, now.secret) + ": Pocketop 이 넣는 중이라 옛 글로 보고 건너뜀");
            return false;
        }
        boolean again = text.equals(phone) && (now.secret || text.equals(secret)) && phoneAt != 0 && now.at != 0 && now.at != phoneAt;
        mark(text, now.secret);
        if (tooBig(text, "폰 클립보드")) return false;
        boolean fresh = again || !text.equals(phone);
        if (fresh) pcSeen = false;
        if (again) known.clear();
        phone = text;
        phoneAt = now.at;
        for (Side s : Side.values()) if (fresh || !now.secret || s != Side.DESKTOP) offer(s, text);
        return fresh;
    }

    /**
     * 데스크탑에서 복사했다: 폰 클립보드에 넣는다
     *
     * @param text 데스크탑에서 복사한 글 (null·빈 글은 무시)
     */
    public void fromDesktop(String text) { fromDesktop(text, false); }

    /**
     * 데스크탑에서 복사했다: 폰 클립보드에 넣는다. 폰 글과 같으면 넣지 않는다.
     *
     * @param text   데스크탑에서 복사한 글 (null·빈 글은 무시)
     * @param secret 복사한 앱이 비밀로 표시했다 ({@code x-kde-passwordManagerHint})
     */
    public void fromDesktop(String text, boolean secret) {
        if (text == null || text.isEmpty()) return;
        mark(text, secret);
        if (tooBig(text, "데스크탑 복사")) return;
        known.put(Side.DESKTOP, text);
        if (text.equals(phone)) { out.log("데스크탑 복사 " + size(text) + ": 폰 클립보드와 같아 넣지 않음"); return; }
        phone = text;
        phoneAt = 0;
        pcSeen = false;
        out.log("데스크탑 → 폰 클립보드 " + size(text));
        toPhone(text, secret);
    }

    /**
     * 문라이트 PC 클립보드에서 가져왔다: 폰 클립보드에 넣고 데스크탑에도 바로 보낸다. 폰의 바뀜 알림은 Pocketop 이 포커스를 갖지
     * 않으면 읽지 못해(안드로이드 10+) 그것에 기대지 않는다. PC 는 이미 그 글을 가져 되돌려 보내지 않는다.
     * Windows 클립보드는 줄바꿈이 CRLF 라 (Apollo 가 그대로 준다) LF 로 바꾼다: 폰에서 보낸 여러 줄 글이 돌아와도 같은 글이다.
     * 지난번 가져온 글과 같으면 PC 에서 새로 복사한 것이 없다: 넣지 않는다 (그사이 폰에서 복사한 글을 덮지 않게).
     * PC 가 지금 폰 글을 받지 못했으면(권한 없음, 전송 실패, 아직 가는 중) 처음 본 PC 글이 그보다 옛것인지 알 수 없다: 넣지 않고 적어만
     * 둔다. 그다음에 온 다른 글은 PC 에서 새로 복사한 것이라 넣는다
     *
     * @param raw PC 에서 받은 글 그대로 (CRLF 일 수 있다, null·빈 글은 무시)
     */
    public void fromPc(String raw) {
        if (raw == null || raw.isEmpty()) return;
        String text = raw.replace("\r\n", "\n");
        if (tooBig(text, "PC 클립보드")) return;
        boolean same = text.equals(lastFromPc);
        boolean unsure = phone != null && !phone.equals(known.get(Side.PC)) && !pcSeen;
        lastFromPc = text;
        pcSeen = true;
        known.put(Side.PC, text);
        if (same && !text.equals(phone)) { out.log("PC 클립보드 " + size(text) + ": 지난번 가져온 뒤로 그대로라 넣지 않음"); return; }
        if (text.equals(phone)) { out.log("PC 클립보드 " + size(text) + ": 폰 클립보드와 같아 넣지 않음"); return; }
        if (unsure) { out.log("PC 클립보드 " + size(text) + ": PC 가 폰 글을 받지 못해 어느 쪽이 새 글인지 몰라 넣지 않음"); return; }
        phone = text;
        phoneAt = 0;
        out.log("PC → 폰 클립보드 " + size(text));
        toPhone(text, text.equals(secret));
        offer(Side.DESKTOP, text);
    }

    /**
     * 폰에 넣기가 끝났다. 넣으라고 한 적 없는 글이면 아무 일도 없다. ok 가 false(넣지 못함)이고 그 글을 폰 글로 적어 두었으면
     * 모른다로 되돌린다: 다음 바뀜·포커스에서 실제 폰 글을 다시 읽는다
     *
     * @param text 넣으라고 했던 글
     * @param ok   넣었으면 참
     */
    public void phonePut(String text, boolean ok) {
        if (!putting.removeFirstOccurrence(text) || ok) return;
        if (text.equals(phone)) {
            phone = null;
            out.log("폰 클립보드에 넣지 못함 " + size(text) + ": 폰 글을 모른다로 되돌림");
        }
    }

    private void toPhone(String text, boolean secret) {
        putting.addLast(text);
        out.toPhone(text, secret);
    }

    /**
     * 그 쪽이 새로 붙었다 (스트림 시작): 무엇을 갖는지 모르게 됐으니 폰 글을 한 번 보낸다.
     * current 는 방금 읽은 폰 글 (못 읽었으면 null: 마지막으로 본 글을 보낸다, 그것도 모르면 아무 일도 없다)
     *
     * @param s       새로 붙은 쪽
     * @param current 방금 읽은 폰 클립보드, 못 읽었으면 null
     */
    public void sideUp(Side s, Copied current) {
        known.remove(s);
        if (s == Side.PC) pcSeen = false;
        epoch.merge(s, 1, Integer::sum);
        if (current != null && !current.text.isEmpty()) phoneChanged(current);
        else if (phone != null) offer(s, phone);
    }

    private void offer(Side s, String text) {
        if (text.equals(known.get(s))) { out.log(s.label + ": 같은 글 " + size(text) + " (보내지 않음)"); return; }
        int e = epoch.getOrDefault(s, 0);
        out.send(s, text, text.equals(secret), () -> delivered(s, text, e));
    }

    /** 그 쪽에 다 보냈다. 그사이 그 쪽이 새로 붙었으면 버린다: 새 연결의 쪽은 이 글을 갖는지 모른다 */
    private void delivered(Side s, String text, int e) {
        if (e != epoch.getOrDefault(s, 0)) { out.log(s.label + ": 앞 연결로 보낸 글은 기록하지 않음 " + size(text)); return; }
        known.put(s, text);
        out.log("폰 클립보드 → " + s.label + " " + size(text));
    }

    /** 이 글이 비밀로 표시됐는지 적어 둔다 */
    private void mark(String text, boolean isSecret) {
        if (isSecret) secret = text;
        else if (text.equals(secret)) secret = null;
    }

    /** 로그에 적을 크기 */
    static String size(String text, boolean secret) { return secret ? "(비밀)" : text.length() + "자"; }

    private String size(String text) { return size(text, text.equals(secret)); }

    private boolean tooBig(String text, String what) {
        long n = utf8Length(text);
        if (n <= MAX_BYTES) return false;
        out.log(what + " " + (text.equals(secret) ? size(text) : n + "바이트") + ": " + MAX_BYTES + " 를 넘어 보내지 않음");
        return true;
    }

    /** UTF-8 바이트 수 (배열을 만들지 않고 센다) */
    static long utf8Length(CharSequence s) {
        long n = 0;
        for (int i = 0, len = s.length(); i < len; i++) {
            char c = s.charAt(i);
            if (c < 0x80) n += 1;
            else if (c < 0x800) n += 2;
            else if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(s.charAt(i + 1))) { n += 4; i++; }
            else n += 3;
        }
        return n;
    }
}
