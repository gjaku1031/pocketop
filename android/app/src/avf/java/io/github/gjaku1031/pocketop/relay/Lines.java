package io.github.gjaku1031.pocketop.relay;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** JSON 한 줄을 쓰고 읽는다. */
final class Lines {
    /** 답 한 줄의 상한. 파일 목록 2만 개가 들어간다 */
    private static final int MAX = 16 << 20;

    private Lines() { }

    /**
     * @param pairs 이름, 값, 이름, 값 … 값이 null 이면 그 칸을 뺀다
     */
    static JSONObject object(Object... pairs) {
        JSONObject o = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) {
                if (pairs[i + 1] != null) o.put((String) pairs[i], pairs[i + 1]);
            }
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);   // NaN 같은 수를 넣었을 때뿐
        }
        return o;
    }

    static void write(OutputStream out, JSONObject line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** 한 바이트씩 읽는다: 줄 뒤의 날바이트를 미리 가져오지 않으려고. 긴 답은 부르는 쪽이 버퍼를 씌운다 */
    static JSONObject read(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        for (int b; (b = in.read()) != '\n'; ) {
            if (b < 0) throw new EOFException("relay closed the connection");
            if (line.size() == MAX) throw new IOException("reply is too long");
            line.write(b);
        }
        try {
            return new JSONObject(new String(line.toByteArray(), StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IOException("reply is not JSON", e);
        }
    }

    /** 답 한 줄. {@code ok} 가 아니면 던진다 */
    static JSONObject reply(InputStream in) throws IOException {
        return checked(read(in));
    }

    static JSONObject checked(JSONObject reply) throws RelayException {
        if (reply.optBoolean("ok")) return reply;
        throw new RelayException(reply.optString("error", "failed"), reply.optString("message"));
    }
}
