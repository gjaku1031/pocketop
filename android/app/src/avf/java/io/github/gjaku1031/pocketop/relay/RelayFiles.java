package io.github.gjaku1031.pocketop.relay;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 게스트의 파일을 읽고 쓴다. 경로는 절대 경로거나 {@code ~/} 로 시작하고, 사용자를 null 로 주면 {@code ubuntu} 의 권한으로 한다.
 * 폴더 만들기나 지우기는 {@link Relay#start} 로 {@code mkdir}·{@code rm} 을 돌린다.
 */
public final class RelayFiles {
    /** 목록을 기다리는 한도 (ms). 항목마다 모습을 읽은 뒤 한 번에 답하므로 폰 파일처럼 느린 폴더면 다른 답보다 오래 걸린다 */
    private static final int LIST_MS = 60_000;

    private final RelayDialer dialer;

    RelayFiles(RelayDialer dialer) { this.dialer = dialer; }

    /**
     * 파일 하나의 모습.
     *
     * @param name       이름. {@code stat} 이면 빈 글, 이름이 UTF-8 이 아니면 null
     * @param type       {@code file dir link fifo socket device} 가운데 하나
     * @param size       바이트
     * @param mode       권한, 8진수 글 ({@code "0644"})
     * @param uid        주인
     * @param modifiedMs 고친 때 (유닉스 ms)
     * @param target     링크면 적힌 글, 아니면 빈 글
     * @param realType   링크면 따라간 곳의 종류 (끊겼으면 빈 글), 아니면 {@code type}
     */
    public record Entry(String name, String type, long size, String mode, int uid, long modifiedMs, String target, String realType) {
        static Entry of(JSONObject o) {
            String type = o.optString("type");
            return new Entry(o.has("name64") ? null : o.optString("name"), type, o.optLong("size"), o.optString("mode"), o.optInt("uid"),
                    o.optLong("mtime_ms"), o.optString("target"), type.equals("link") ? o.optString("real_type") : type);
        }
    }

    /**
     * 폴더의 목록.
     *
     * @param entries 안의 것. 차례는 정해져 있지 않다
     * @param more    너무 많아 (2만 개 넘게) 잘렸다
     */
    public record Listing(List<Entry> entries, boolean more) { }

    /**
     * 파일의 모습을 본다. 링크는 따라가지 않는다.
     *
     * @param path 경로
     * @param user 사용자
     * @return 모습
     * @throws RelayException 없으면 {@code not-found}
     * @throws IOException    끊김
     */
    public Entry stat(String path, String user) throws IOException {
        try (RelayLink link = dialer.dial(Relay.OPEN)) {
            return Entry.of(Relay.ask(link, head("stat", path, user)));
        }
    }

    /**
     * 폴더 안의 것.
     *
     * @param path 폴더
     * @param user 사용자
     * @return 목록
     * @throws RelayException 없거나 폴더가 아님
     * @throws IOException    끊김
     */
    public Listing list(String path, String user) throws IOException {
        try (RelayLink link = dialer.dial(Relay.OPEN)) {
            link.readTimeout(LIST_MS);
            Lines.write(link.output(), head("list", path, user));
            JSONObject o = Lines.reply(new BufferedInputStream(link.input(), 64 << 10));
            JSONArray a = o.optJSONArray("entries");
            List<Entry> all = new ArrayList<>();
            for (int i = 0; a != null && i < a.length(); i++) all.add(Entry.of(a.optJSONObject(i)));
            return new Listing(all, o.optBoolean("more"));
        }
    }

    /**
     * 파일을 처음부터 읽는다.
     *
     * @param path 파일
     * @param user 사용자
     * @return 읽을 것. 가운데에 끊기면 조용히 끝나지 않고 {@link EOFException} 을 던진다
     * @throws RelayException 없거나 읽을 수 없음
     * @throws IOException    끊김
     */
    public Download read(String path, String user) throws IOException { return read(path, user, 0, -1); }

    /**
     * 파일의 한 도막을 읽는다.
     *
     * @param path   파일
     * @param user   사용자
     * @param offset 처음 바이트
     * @param length 읽을 만큼. 음수면 끝까지
     * @return 읽을 것
     * @throws RelayException 없거나 읽을 수 없음
     * @throws IOException    끊김
     */
    public Download read(String path, String user, long offset, long length) throws IOException {
        RelayLink link = dialer.dial(Relay.OPEN);
        JSONObject h = Lines.object("open", "file", "do", "get", "path", path, "user", user,
                "offset", offset == 0 ? null : offset, "length", length < 0 ? null : length);
        return new Download(link, Relay.ask(link, h).optLong("size"));
    }

    /**
     * 파일을 새로 쓰거나 갈아 끼운다. {@link Upload#commit} 까지 가야 바뀌고, 그 전에 닫거나 끊기면 있던 파일이 그대로 남는다.
     *
     * @param path    파일. 링크면 가리키는 파일이 바뀐다
     * @param user    사용자
     * @param mode    권한, 8진수 글. null 이면 있던 파일의 것(없던 파일이면 0644)
     * @param parents 없는 윗폴더를 만들지
     * @return 쓸 곳
     * @throws RelayException 쓸 수 없음
     * @throws IOException    끊김
     */
    public Upload write(String path, String user, String mode, boolean parents) throws IOException {
        RelayLink link = dialer.dial(Relay.OPEN);
        Relay.ask(link, Lines.object("open", "file", "do", "put", "path", path, "user", user, "mode", mode, "parents", parents ? true : null));
        return new Upload(link);
    }

    private static JSONObject head(String what, String path, String user) {
        return Lines.object("open", "file", "do", what, "path", path, "user", user);
    }

    /** 게스트에서 오는 파일. */
    public static final class Download extends InputStream {
        private final RelayLink link;
        private final long size;
        private long left;

        Download(RelayLink link, long size) {
            this.link = link;
            this.size = size;
            left = size;
        }

        /**
         * 올 바이트의 수.
         *
         * @return 바이트
         */
        public long size() { return size; }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (left == 0) return -1;
            int n = link.input().read(b, off, (int) Math.min(len, left));
            if (n < 0) throw Frames.cut();
            left -= n;
            return n;
        }

        @Override public void close() throws IOException { link.close(); }
    }

    /** 게스트로 가는 파일. */
    public static final class Upload extends OutputStream {
        private final RelayLink link;

        Upload(RelayLink link) { this.link = link; }

        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            for (int end = off + len; off < end; off += Frames.MAX) {
                // 다 보내기 전에 온 답은 "안 됨" 뿐이다 (자리가 없음 등). 끝까지 보내 봐야 버려진다
                if (link.input().available() > 0) throw refusal(new IOException("the guest stopped taking the file"));
                try {
                    Frames.writeBody(link.output(), b, off, Math.min(Frames.MAX, end - off));
                } catch (IOException e) {
                    throw refusal(e);
                }
            }
        }

        /** 게스트가 끊기 전에 남긴 까닭. 없으면 {@code cut} 그대로 */
        private IOException refusal(IOException cut) {
            try {
                link.readTimeout(Relay.ANSWER_MS);
                Lines.reply(link.input());
            } catch (RelayException e) {
                return e;
            } catch (IOException ignored) {
                // 답 없이 끊겼다
            }
            return cut;
        }

        /**
         * 다 썼다. 게스트가 디스크에 적고 이름을 바꿀 때까지 기다린다.
         *
         * @throws RelayException 자리가 없는 등 게스트에서 안 됨. 있던 파일은 그대로다
         * @throws IOException    끊김. 바뀌었는지 모른다
         */
        public void commit() throws IOException {
            try {
                link.output().write(Frames.frame(Frames.END));
            } catch (IOException e) {
                throw refusal(e);
            }
            Lines.reply(link.input());   // 한도 없이: 큰 파일을 디스크에 적는 데 얼마나 걸릴지 모른다. 그만두려면 닫는다
        }

        /** 연결을 닫는다. {@link #commit} 하지 않았으면 쓰던 것을 버린다: 쓰다가 던진 예외가 반쪽 파일을 남기지 않게 */
        @Override public void close() throws IOException { link.close(); }
    }
}
