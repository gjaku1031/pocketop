package io.github.gjaku1031.pocketop.moonlight;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Base64;

/**
 * 스트림 PC: 문라이트로 화면을 받아 오는 PC 한 대 (GLOSSARY). 페어링이 끝나야 생긴다.
 * 바뀌지 않는 값이고, 저장은 {@link MoonlightStream.Store} 가 JSON 한 줄로 한다.
 */
public final class StreamPc {
    /** GameStream HTTP 포트 (serverinfo·pair). Apollo·Sunshine 의 기본값 */
    public static final int DEFAULT_HTTP_PORT = 47989;

    /** 사용자가 준 주소 (IP 나 이름, 포트 없이) */
    public final String address;
    public final int httpPort;
    /** launch·resume·applist 가 가는 HTTPS 포트 (serverinfo 가 알려 준다) */
    public final int httpsPort;
    /** PC 이름 (serverinfo 의 hostname) */
    public final String name;
    /** PC 가 스스로 밝힌 고유 ID. 주소가 바뀌어도 같은 PC 인지 이것으로 안다 */
    public final String uuid;
    /** 페어링 때 받은 PC 인증서(DER). 이후 HTTPS 는 이 인증서만 믿는다 */
    private final byte[] serverCert;
    /**
     * 서버가 Apollo 인지 ("Apollo 전용 기능은 감지해서"). serverinfo 에 Apollo 만 주는 권한 칸(Permission)이 있으면 Apollo.
     * Apollo 만 되는 것: 가상 디스플레이(요청한 해상도로 PC 화면을 새로 만듦)·클립보드·기기별 권한. 다른 서버(Sunshine 등)는 PC 의 실제 화면을 보낸다.
     * 이 칸이 없던 저장값은 Apollo 로 읽는다 (그때까지 Pocketop 은 Apollo 만 썼다)
     */
    public final boolean apollo;
    /**
     * 같은 PC 에 닿는 다른 주소들 ("주소" 나 "주소:포트"). 집에서는 사설 주소, 밖에서는 tailnet 주소처럼 길이 둘일 때 쓴다:
     * 붙을 때 가까운 주소부터 두드려 보고 답하는 첫 주소로 간다 ({@link #routes}). 페어링은 하나다 — 어느 주소로 가든
     * HTTPS 는 페어링 때 받은 인증서만 믿는다. 바뀌지 않는 목록
     */
    public final java.util.List<String> alt;

    /**
     * 페어링한 PC 를 만든다 (Apollo 로 보고, 다른 주소 없이).
     *
     * @param address    사용자가 준 주소 (IP 나 이름, 포트 없이)
     * @param httpPort   HTTP 포트 (보통 {@value #DEFAULT_HTTP_PORT})
     * @param httpsPort  HTTPS 포트 (serverinfo 가 알려 준다)
     * @param name       PC 이름
     * @param uuid       PC 의 고유 ID
     * @param serverCert 페어링 때 받은 인증서 DER (사본을 쥔다)
     */
    public StreamPc(String address, int httpPort, int httpsPort, String name, String uuid, byte[] serverCert) {
        this(address, httpPort, httpsPort, name, uuid, serverCert, true);
    }

    /**
     * 페어링한 PC 를 만든다 (다른 주소 없이).
     *
     * @param address    사용자가 준 주소 (IP 나 이름, 포트 없이)
     * @param httpPort   HTTP 포트
     * @param httpsPort  HTTPS 포트
     * @param name       PC 이름
     * @param uuid       PC 의 고유 ID
     * @param serverCert 페어링 때 받은 인증서 DER (사본을 쥔다)
     * @param apollo     서버가 Apollo 인가
     */
    public StreamPc(String address, int httpPort, int httpsPort, String name, String uuid, byte[] serverCert, boolean apollo) {
        this(address, httpPort, httpsPort, name, uuid, serverCert, apollo, java.util.Collections.emptyList());
    }

    private StreamPc(String address, int httpPort, int httpsPort, String name, String uuid, byte[] serverCert, boolean apollo,
                     java.util.List<String> alt) {
        this.alt = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(alt));
        this.apollo = apollo;
        this.address = address;
        this.httpPort = httpPort;
        this.httpsPort = httpsPort;
        this.name = name;
        this.uuid = uuid;
        this.serverCert = serverCert.clone();
    }

    /**
     * 페어링 때 받은 PC 인증서.
     *
     * @return DER 의 사본 (고쳐도 이 PC 는 그대로다)
     */
    public byte[] serverCert() { return serverCert.clone(); }

    /**
     * "주소" 또는 "주소:포트" 가 이 PC 를 가리키는지 (디버그 인텐트 connect 의 인자). 다른 주소({@link #alt})여도 맞다
     *
     * @param spec "주소" 또는 "주소:포트"
     * @return 처음 주소나 다른 주소 하나와 같으면 참
     */
    public boolean matches(String spec) {
        Endpoint e = Endpoint.parse(spec);
        if (e == null) return false;
        for (Endpoint r : routes()) if (r.same(e)) return true;
        return false;
    }

    /**
     * 이 PC 에 닿는 주소들을 가까운 것부터: 사설·링크 로컬 주소({@link Endpoint#near}) 먼저, 그다음 나머지 (tailnet 주소·이름).
     * 같은 무리 안에서는 저장된 차례 (처음 것이 {@link #address}). 겹치는 주소는 한 번만
     *
     * @return 두드려 볼 주소들 (비지 않는다)
     */
    public java.util.List<Endpoint> routes() {
        java.util.List<Endpoint> all = new java.util.ArrayList<>();
        all.add(new Endpoint(address, httpPort));
        for (String spec : alt) {
            Endpoint e = Endpoint.parse(spec);
            if (e == null) continue;
            boolean seen = false;
            for (Endpoint have : all) seen |= have.same(e);
            if (!seen) all.add(e);
        }
        java.util.List<Endpoint> out = new java.util.ArrayList<>();
        for (Endpoint e : all) if (e.near()) out.add(e);
        for (Endpoint e : all) if (!e.near()) out.add(e);
        return out;
    }

    /**
     * 다른 주소를 더한 같은 PC. 읽을 수 없는 주소·이미 있는 주소면 null
     *
     * @param spec 더할 "주소" 또는 "주소:포트"
     * @return 새 PC, 또는 null
     */
    public StreamPc withAlt(String spec) {
        Endpoint e = Endpoint.parse(spec);
        if (e == null) return null;
        for (Endpoint have : routes()) if (have.same(e)) return null;
        java.util.List<String> next = new java.util.ArrayList<>(alt);
        next.add(e.spec());
        return new StreamPc(address, httpPort, httpsPort, name, uuid, serverCert, apollo, next);
    }

    /**
     * 다른 주소 하나를 뺀 같은 PC. 그런 주소가 없으면 null (처음 주소는 뺄 수 없다: 바꾸려면 {@link #at})
     *
     * @param spec 뺄 "주소" 또는 "주소:포트"
     * @return 새 PC, 또는 null
     */
    public StreamPc withoutAlt(String spec) {
        Endpoint e = Endpoint.parse(spec);
        if (e == null) return null;
        java.util.List<String> next = new java.util.ArrayList<>();
        for (String a : alt) {
            Endpoint have = Endpoint.parse(a);
            if (have == null || !have.same(e)) next.add(a);
        }
        return next.size() == alt.size() ? null : new StreamPc(address, httpPort, httpsPort, name, uuid, serverCert, apollo, next);
    }

    /**
     * 저장할 JSON 글. 인증서는 Base64 로 담는다 (공개 정보라 암호화하지 않는다).
     *
     * @return JSON 객체 글 ({@link #fromJson} 이 읽는다)
     */
    public String toJson() {
        try {
            return new JSONObject()
                    .put("address", address).put("httpPort", httpPort).put("httpsPort", httpsPort)
                    .put("name", name).put("uuid", uuid)
                    .put("cert", Base64.getEncoder().encodeToString(serverCert))
                    .put("apollo", apollo)
                    .put("alt", new org.json.JSONArray(alt))
                    .toString();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /**
     * 못 읽으면 null (손상된 저장값은 "PC 없음" 으로 다룬다: 다시 페어링하면 된다)
     *
     * @param json {@link #toJson} 의 글, 또는 null
     * @return PC, 또는 null
     */
    public static StreamPc fromJson(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(json);
            // alt 칸이 없던 앞 판의 저장값은 다른 주소 없음
            java.util.List<String> alt = new java.util.ArrayList<>();
            org.json.JSONArray a = o.optJSONArray("alt");
            for (int i = 0; a != null && i < a.length(); i++) alt.add(a.getString(i));
            return new StreamPc(o.getString("address"), o.getInt("httpPort"), o.getInt("httpsPort"),
                    o.getString("name"), o.getString("uuid"), Base64.getDecoder().decode(o.getString("cert")), o.optBoolean("apollo", true), alt);
        } catch (JSONException | IllegalArgumentException e) { return null; }
    }

    /**
     * 처음 주소만 바꾼 같은 PC (같은 UUID 를 다른 주소에서 다시 페어링했을 때, 이번 연결이 갈 주소를 골랐을 때). 다른 주소들은 그대로
     *
     * @param newAddress  새 처음 주소
     * @param newHttpPort 새 HTTP 포트
     * @return 새 PC
     */
    public StreamPc at(String newAddress, int newHttpPort) {
        return new StreamPc(newAddress, newHttpPort, httpsPort, name, uuid, serverCert, apollo, alt);
    }

    /**
     * 여러 대 저장 글자 (JSON 배열의 각 칸이 {@link #toJson})
     *
     * @param pcs PC 들
     * @return JSON 배열 글
     */
    public static String encodeList(java.util.List<StreamPc> pcs) {
        org.json.JSONArray a = new org.json.JSONArray();
        for (StreamPc p : pcs) a.put(p.toJson());
        return a.toString();
    }

    /**
     * 못 읽는 칸·UUID 가 겹치는 칸은 건너뛴다
     *
     * @param s {@link #encodeList} 의 글
     * @return 읽은 PC 들 (고칠 수 있는 새 목록)
     */
    public static java.util.List<StreamPc> decodeList(String s) {
        java.util.List<StreamPc> out = new java.util.ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        try {
            org.json.JSONArray a = new org.json.JSONArray(s);
            for (int i = 0; i < a.length(); i++) {
                StreamPc p = fromJson(a.optString(i));
                if (p != null && find(out, p.uuid) == null) out.add(p);
            }
        } catch (JSONException e) { return new java.util.ArrayList<>(); }
        return out;
    }

    /**
     * 목록에서 그 UUID 의 PC 를 찾는다.
     *
     * @param pcs  찾을 목록
     * @param uuid PC 의 고유 ID
     * @return 그 PC, 없으면 null
     */
    public static StreamPc find(java.util.List<StreamPc> pcs, String uuid) {
        for (StreamPc p : pcs) if (p.uuid.equals(uuid)) return p;
        return null;
    }

    /**
     * 목록에서 사람이 준 글로 PC 를 찾는다 (명령의 PC 인자).
     *
     * @param pcs  찾을 목록
     * @param spec 이름·UUID(대소문자는 가리지 않는다)·"주소"·"주소:포트" 가운데 하나
     * @return 맞는 첫 PC, 없으면 null
     */
    public static StreamPc named(java.util.List<StreamPc> pcs, String spec) {
        for (StreamPc p : pcs) if (p.name.equalsIgnoreCase(spec) || p.uuid.equalsIgnoreCase(spec) || p.matches(spec)) return p;
        return null;
    }

    /**
     * 같은 UUID 면 그 자리를 바꾸고, 없으면 끝에 붙인 새 목록
     *
     * @param pcs 앞 목록 (고치지 않는다)
     * @param pc  넣을 PC
     * @return 새 목록
     */
    public static java.util.List<StreamPc> put(java.util.List<StreamPc> pcs, StreamPc pc) {
        java.util.List<StreamPc> out = new java.util.ArrayList<>();
        boolean placed = false;
        for (StreamPc p : pcs) {
            if (p.uuid.equals(pc.uuid)) { out.add(pc); placed = true; } else out.add(p);
        }
        if (!placed) out.add(pc);
        return out;
    }

    @Override public String toString() { return name + " (" + address + ")"; }

    /** 주소와 HTTP 포트 한 쌍 */
    public static final class Endpoint {
        public final String address;
        public final int port;

        Endpoint(String address, int port) { this.address = address; this.port = port; }

        /**
         * 같은 주소·포트인가 (이름의 대소문자는 가리지 않는다)
         *
         * @param o 견줄 주소
         * @return 같으면 참
         */
        public boolean same(Endpoint o) { return address.equalsIgnoreCase(o.address) && port == o.port; }

        /**
         * 다시 읽을 수 있는 글: "주소" 또는 "주소:포트" (IPv6 에 포트가 붙으면 대괄호)
         *
         * @return 주소 글 (기본 포트면 포트를 뺀다)
         */
        public String spec() {
            if (port == DEFAULT_HTTP_PORT) return address;
            return (address.indexOf(':') >= 0 ? "[" + address + "]" : address) + ":" + port;
        }

        /**
         * 가까운 주소인가: 사설 IPv4 (10/8 · 172.16/12 · 192.168/16), 링크 로컬 (169.254/16 · fe80::/10), IPv6 사설 (fc00::/7).
         * tailnet 주소(100.64/10, fd7a:115c:a1e0::/48)와 이름은 아니다: 터널을 지나거나 어디로 풀릴지 모른다.
         * 같은 집의 PC 에 사설 주소로 바로 붙으면 tailnet 을 거칠 때보다 받는 것이 덜 밀린다 (F-34)
         *
         * @return 사설·링크 로컬 IP 면 참
         */
        public boolean near() {
            java.util.regex.Matcher v4 = IPV4.matcher(address);
            if (v4.matches()) {
                int a = Integer.parseInt(v4.group(1)), b = Integer.parseInt(v4.group(2));
                return a == 10 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168) || (a == 169 && b == 254);
            }
            String h = address.toLowerCase(java.util.Locale.ROOT);
            if (h.indexOf(':') < 0 || h.startsWith("fd7a:115c:a1e0:")) return false;
            return h.startsWith("fe8") || h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb") || h.startsWith("fc") || h.startsWith("fd");
        }

        /**
         * "192.0.2.10", "pc.local:47989", "[2001:db8::1]:47989", "2001:db8::1" 을 읽는다. 못 읽으면 null.
         * 콜론이 둘 이상이고 대괄호가 없으면 포트 없는 IPv6 주소로 본다.
         *
         * @param spec 주소 글
         * @return 주소, 또는 null
         */
        public static Endpoint parse(String spec) {
            if (spec == null) return null;
            String s = spec.trim();
            if (s.isEmpty()) return null;
            String host = s;
            int port = DEFAULT_HTTP_PORT;
            if (s.startsWith("[")) {
                int close = s.indexOf(']');
                if (close < 2) return null;
                host = s.substring(1, close);
                String rest = s.substring(close + 1);
                if (!rest.isEmpty()) {
                    if (!rest.startsWith(":")) return null;
                    port = parsePort(rest.substring(1));
                }
            } else {
                int colon = s.indexOf(':');
                if (colon >= 0 && colon == s.lastIndexOf(':')) {
                    host = s.substring(0, colon);
                    port = parsePort(s.substring(colon + 1));
                }
            }
            if (host.isEmpty() || port <= 0 || !validHost(host)) return null;
            return new Endpoint(host, port);
        }

        private static final java.util.regex.Pattern IPV4 = java.util.regex.Pattern.compile("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})"),
                IPV6 = java.util.regex.Pattern.compile("[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*(%[0-9A-Za-z_.-]+)?"),
                LABEL = java.util.regex.Pattern.compile("[A-Za-z0-9_]([A-Za-z0-9_-]{0,61}[A-Za-z0-9_])?");

        /**
         * IPv4 · IPv6(링크 로컬의 %인터페이스 포함, mDNS 가 준다) · 호스트 이름(글자·숫자·-·_ 의 점 구분, 253자까지)만 받는다.
         * 빈칸·물음표·한글 같은 것이 섞인 주소는 페어링 전에 막는다: 상류 NvHTTP 가 okhttp 에서 예외로 던져 그 글이 화면에 나갔다
         */
        static boolean validHost(String host) {
            java.util.regex.Matcher v4 = IPV4.matcher(host);
            if (v4.matches()) {
                for (int i = 1; i <= 4; i++) if (Integer.parseInt(v4.group(i)) > 255) return false;
                return true;
            }
            if (host.indexOf(':') >= 0) return IPV6.matcher(host).matches();
            String h = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
            if (h.isEmpty() || h.length() > 253) return false;
            for (String label : h.split("\\.", -1)) if (!LABEL.matcher(label).matches()) return false;
            return true;
        }

        private static int parsePort(String s) {
            try {
                int p = Integer.parseInt(s);
                return p > 0 && p < 65536 ? p : -1;
            } catch (NumberFormatException e) { return -1; }
        }
    }
}
