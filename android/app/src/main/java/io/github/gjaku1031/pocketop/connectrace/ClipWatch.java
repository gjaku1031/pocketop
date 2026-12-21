package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 폰 클립보드 지켜보기의 상주 쪽 (ADR-0079): 앱이 클립보드 문({@link ClipDoor#WATCH})으로 부탁한 연결 하나가 이어지는 동안만 바뀜을 듣고
 * 새 글을 그 연결로 보낸다. 안드로이드는 앞에 있는 앱에게만 클립보드를 읽히므로, 폰에서 다른 앱을 쓰며 모니터에서 일하는 동안의 복사는
 * 셸만 볼 수 있다. 앱이 끊으면(앱이 앞으로 옴, 앱이 죽음) 듣기도 끝난다.
 * <p>
 * <b>비밀로 표시된 글은 읽지도 보내지도 않는다</b>: 그런 글은 전처럼 앱이 앞에 온 뒤 앱이 스스로 읽는다. 글 내용은 로그에 쓰지 않는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험이 스트림으로 돌린다). 폰에 닿는 일은 {@link Source} 뒤다.
 */
@NotShown("셸 프로세스의 로그와 문의 말")
public final class ClipWatch {
    /** 문의 말: 지켜보기 시작, 새 글({@code text <바이트 수>} 와 글), 보내지 않은 까닭({@code skip <까닭>}), 못 읽음({@code denied <까닭>}).
     * 못 읽음은 문의 다른 답({@code err})과 다른 말이다: 이 말을 모르는 앞 판의 상주도 {@code err} 로 답해, 같으면 안드로이드가 막은 것으로 보인다 */
    static final String READY = "ok", TEXT = "text ", SKIP = "skip ", DENIED = "denied ";
    /** {@link #SKIP} 의 까닭 */
    static final String SECRET = "secret", BIG = "big", NONE = "none";

    /** 지금 클립보드에 든 것 */
    enum Kind {
        /** 보낼 글이 있다 */
        TEXT,
        /** 복사한 앱이 비밀로 표시했다: 글을 읽지 않았다 */
        SECRET,
        /** 글이 아니다 (그림·파일·빈 글) */
        OTHER,
        /** 클립보드가 비었다고 한다. 안드로이드는 읽을 수 없는 쪽에도 예외 없이 이렇게 답한다: 앱이 제가 아는 것과 견줘 가른다 */
        NONE,
        /** 부르다 실패했다 */
        DENIED
    }

    /**
     * 읽은 것.
     *
     * @param kind 무엇이 들었나
     * @param text {@link Kind#TEXT} 면 글, {@link Kind#DENIED} 면 까닭 한 줄, 나머지는 null
     */
    record Got(Kind kind, String text) {
        @Override @NotShown("로그") public String toString() { return "Got[" + kind + "]"; }
    }

    /** 폰 클립보드 (셸 이름으로). 진짜는 {@link ShellClipboard} */
    interface Source {
        /**
         * 바뀜을 듣기 시작한다.
         *
         * @param changed 바뀔 때마다 부를 것 (아무 스레드)
         * @return 듣기 시작했으면 null, 아니면 까닭 한 줄
         */
        String listen(Runnable changed);

        /** 듣기를 그친다 (듣지 않고 있으면 아무 일도 없다) */
        void unlisten();

        /**
         * 지금 든 것을 읽는다. 비밀 표시는 글보다 먼저 본다.
         *
         * @return 든 것 (null 이 아니다)
         */
        Got read();
    }

    private ClipWatch() { }

    /**
     * 연결 하나를 끝까지: 듣기 시작하고, 지금 글을 한 번, 그 뒤 바뀔 때마다 보낸다. 상대가 끊을 때까지 막힌다.
     * 처음에 한 번 보내는 까닭: 앱이 뒤로 간 뒤 이 연결이 붙기까지의 짧은 틈에 복사한 글을 놓치지 않게. 같은 글은 앱이 거른다
     *
     * @param in     확인을 마친 연결에서 읽는 쪽 (끊김을 아는 데만 쓴다)
     * @param out    그 연결에 쓰는 쪽
     * @param source 폰 클립보드
     * @return 끝난 까닭 한 줄 (로그용)
     */
    static String run(InputStream in, OutputStream out, Source source) {
        Object line = new Object();
        Runnable tell = () -> {
            synchronized (line) {
                try { write(out, source.read()); }
                catch (IOException e) { /* 앱이 끊었다: 아래 읽기도 끝난다 */ }
            }
        };
        try {
            synchronized (line) {   // 듣자마자 온 바뀜이 첫 답보다 먼저 나가지 않게
                String why = source.listen(tell);
                DoorAuth.writeLine(out, why == null ? READY : DENIED + why.replace('\n', ' '));
                if (why != null) return "듣지 못함 (" + why + ")";
            }
            tell.run();
            while (in.read() >= 0) { /* 앱은 더 할 말이 없다: 끊김만 기다린다 */ }
            return "앱이 끊음";
        } catch (IOException e) {
            return "끊김 (" + e.getClass().getSimpleName() + ")";
        } finally {
            source.unlisten();
        }
    }

    private static void write(OutputStream out, Got g) throws IOException {
        switch (g.kind()) {
            case TEXT: {
                byte[] b = g.text().getBytes(StandardCharsets.UTF_8);
                if (b.length > ClipDoor.MAX_BYTES) { DoorAuth.writeLine(out, SKIP + BIG); return; }
                DoorAuth.writeLine(out, TEXT + b.length);
                out.write(b);
                out.flush();
                return;
            }
            case SECRET: DoorAuth.writeLine(out, SKIP + SECRET); return;
            case NONE: DoorAuth.writeLine(out, SKIP + NONE); return;
            case DENIED: DoorAuth.writeLine(out, DENIED + g.text().replace('\n', ' ')); return;
            default:   // 글이 아니다: 나를 것이 없다
        }
    }
}
