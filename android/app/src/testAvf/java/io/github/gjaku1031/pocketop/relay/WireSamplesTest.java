package io.github.gjaku1031.pocketop.relay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 게스트의 시험과 같은 바이트 본보기({@code vm/relay/testdata/wire.json})를 앱 쪽이 똑같이 쓰고 읽는지. */
class WireSamplesTest {
    private static final HexFormat HEX = HexFormat.of();
    private final JSONObject wire = new JSONObject(Files.readString(Path.of("../../vm/relay/testdata/wire.json")));

    WireSamplesTest() throws Exception { }

    @Test void framesAreTheSameBytes() throws Exception {
        JSONArray all = wire.getJSONArray("frames");
        for (int i = 0; i < all.length(); i++) {
            JSONObject s = all.getJSONObject(i);
            byte[] body = HEX.parseHex(s.getString("body"));
            byte[] want = HEX.parseHex(s.getString("hex"));
            assertArrayEquals(want, Frames.frame(s.getInt("kind"), body), s.getString("name"));
            Frames.Reader r = new Frames.Reader(new ByteArrayInputStream(want));
            assertEquals(s.getInt("kind"), r.next());
            assertArrayEquals(body, java.util.Arrays.copyOf(r.body, r.length));
            assertEquals(-1, r.next());
        }
        assertArrayEquals(HEX.parseHex("03080000007800280080073804"), Frames.size(120, 40, 1920, 1080));
    }

    @Test void brokenFramesAreRefused() throws Exception {
        assertThrows(IOException.class, () -> new Frames.Reader(new ByteArrayInputStream(new byte[] {0, -1, -1, -1, 127})).next());
        assertThrows(IOException.class, () -> new Frames.Reader(new ByteArrayInputStream(new byte[] {0, 5, 0, 0, 0, 1})).next());
    }

    @Test void inputRecordsAreTheSameBytes() throws Exception {
        JSONArray all = wire.getJSONArray("input");
        for (int i = 0; i < all.length(); i++) {
            JSONObject s = all.getJSONObject(i);
            byte[] b = new byte[InputRecord.SIZE];
            InputRecord.put(b, 0, s.getInt("op"), s.getInt("slot"), s.getInt("code"), s.getInt("x"), s.getInt("y"));
            assertArrayEquals(HEX.parseHex(s.getString("hex")), b, s.getString("name"));
        }
    }

    /** 앱이 실제로 보낸 머리가 본보기와 같은 JSON 인지 */
    @Test void headsAreTheSame() throws Exception {
        interface Act { void run(Relay relay) throws Exception; }
        Map<String, Act> acts = new HashMap<>(Map.of(
                "run", r -> r.start(new RelayCommand("ls", "-l").user("root").cwd("/").env("A", "가")),
                "run merged", r -> r.start(new RelayCommand("ls").mergeErrors()),
                "pty", r -> r.start(new RelayCommand("bash", "-l").terminal(120, 40, 1920, 1080)),
                "socket", r -> r.socket("/run/user/1000/pipewire-0", null),
                "tcp", r -> r.tcp(3000),
                "tcp from", r -> r.tcpFramed(22, null, "127.4.5.6"),
                "get", r -> r.files().read("~/a.txt", null, 10, 5),
                "put framed", r -> r.files().write("~/b", null, null, false),
                "stat", r -> r.files().stat("/", null),
                "list", r -> r.files().list("/home", null)));
        acts.put("net", r -> r.outgoing("app", true, false));
        int seen = 0;
        JSONArray all = wire.getJSONArray("heads");
        for (int i = 0; i < all.length(); i++) {
            Act act = acts.get(all.getJSONObject(i).getString("name"));
            if (act == null) continue;
            seen++;
            try (FakeGuest guest = new FakeGuest()) {
                Thread t = new Thread(() -> {
                    try { act.run(new Relay(guest)); } catch (Exception ignored) { /* 답 없이 끊어 준다 */ }
                });
                t.start();
                RelayLink g = guest.next();
                JSONObject got = FakeGuest.line(g);
                g.close();
                t.join(5000);
                JSONObject want = all.getJSONObject(i).getJSONObject("line");
                assertEquals(sorted(want), sorted(got));
                assertEquals(Relay.OPEN, guest.lastPort);
            }
        }
        assertEquals(acts.size(), seen, "본보기에서 이름이 사라졌다");
    }

    /** 칸의 차례에 상관없이 견줄 수 있는 꼴 */
    private static Object sorted(Object v) throws JSONException {
        if (v instanceof JSONObject o) {
            TreeMap<String, Object> m = new TreeMap<>();
            for (Iterator<String> i = o.keys(); i.hasNext(); ) {
                String k = i.next();
                m.put(k, sorted(o.get(k)));
            }
            return m;
        }
        if (v instanceof JSONArray a) {
            List<Object> l = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) l.add(sorted(a.get(i)));
            return l;
        }
        return String.valueOf(v);
    }

    @Test void failuresCarryTheCode() throws Exception {
        JSONArray all = wire.getJSONArray("replies");
        for (int i = 0; i < all.length(); i++) {
            JSONObject line = all.getJSONObject(i).getJSONObject("line");
            if (!all.getJSONObject(i).getString("name").equals("failure")) continue;
            RelayException e = assertThrows(RelayException.class, () -> Lines.checked(line));
            assertEquals("not-found", e.code);
        }
    }
}
