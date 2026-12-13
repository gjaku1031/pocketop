package io.github.gjaku1031.pocketop.report;

import io.github.gjaku1031.pocketop.text.NotShown;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/** 보고를 받는 서버 (#22, docs/report-api.md). 안드로이드 API 를 쓰지 않는다: 시험은 로컬 서버의 주소를 준다 */
final class ReportServer {
    static final String ADDRESS = "https://report.maekr.cloud";
    private static final int TIMEOUT_MS = 15_000;
    private static final int ANSWER_BYTES = 4096;
    /** 보고 번호의 꼴 */
    static final Pattern ID = Pattern.compile("[0-9a-z]{26}");

    private final String address;

    ReportServer(String address) { this.address = address; }

    /**
     * 서버의 답.
     * @param id         받은 보고의 번호 (201 일 때. 읽지 못하면 null)
     * @param retryAfter 이만큼 뒤에 다시 (초, 말이 없으면 -1)
     */
    record Answer(int status, String id, long retryAfter) { }

    interface Before { void run() throws IOException; }

    /**
     * @param before 서버에 붙은 뒤, 보고를 보내기 바로 앞에. 여기까지 오지 않았으면 서버는 받지 않았다
     * @throws IOException 서버에 닿지 못했거나 답이 끊겼다. before 를 부른 뒤면 받았는지 알 수 없다
     */
    Answer send(byte[] json, Before before) throws IOException {
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (OutputStream out = new GZIPOutputStream(packed)) { out.write(json); }
        HttpURLConnection c = open("/v1/reports", "POST");
        try {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(packed.size());
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Content-Encoding", "gzip");
            c.connect();
            before.run();
            try (OutputStream out = c.getOutputStream()) { packed.writeTo(out); }
            int status = c.getResponseCode();
            return new Answer(status, status == 201 ? id(c) : null, c.getHeaderFieldLong("Retry-After", -1));
        } finally {
            c.disconnect();
        }
    }

    /** @return 이제 서버에 없으면 참 (지웠거나, 이미 없다) */
    boolean delete(String id) throws IOException {
        HttpURLConnection c = open("/v1/reports/" + id, "DELETE");
        try {
            int status = c.getResponseCode();
            return status == 204 || status == 404;
        } finally {
            c.disconnect();
        }
    }

    private HttpURLConnection open(String path, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(address + path).openConnection();
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        c.setInstanceFollowRedirects(false);
        c.setRequestMethod(method);
        c.setRequestProperty("User-Agent", "pocketop");   // 안드로이드가 넣는 기본값에는 기기의 모델과 빌드가 들어 있다
        return c;
    }

    @NotShown("서버의 답에서 읽는 값")
    private static String id(HttpURLConnection c) {
        try (InputStream in = c.getInputStream()) {
            byte[] b = new byte[ANSWER_BYTES];
            int n = 0;
            for (int got; n < b.length && (got = in.read(b, n, b.length - n)) > 0; ) n += got;
            String id = new JSONObject(new String(b, 0, n, StandardCharsets.UTF_8)).optString("id");
            return ID.matcher(id).matches() ? id : null;
        } catch (IOException | JSONException e) {
            return null;   // 서버는 받았다: 다시 보내면 두 건이 된다
        }
    }
}
