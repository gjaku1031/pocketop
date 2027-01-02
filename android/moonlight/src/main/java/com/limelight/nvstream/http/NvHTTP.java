// Pocketop 이 고친 파일 (modified for Pocketop, 2026-11 ~ 2027-01). 고친 곳은 "Pocketop:" 주석, 목록은 android/moonlight/UPSTREAM.md, 본가와 다르게 한 답 검사는 docs/UPSTREAM.md U-57
// 원본: Artemis (https://github.com/ClassicOldSong/moonlight-android), GPL-3.0
package com.limelight.nvstream.http;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.UnknownHostException;
import java.security.KeyManagementException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Stack;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509KeyManager;
import javax.net.ssl.X509TrustManager;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

import com.limelight.LimeLog;
import com.limelight.nvstream.ConnectionContext;
import com.limelight.nvstream.http.PairingManager.PairState;
import com.limelight.nvstream.jni.MoonBridge;

import okhttp3.ConnectionPool;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;


public class NvHTTP {
    private String uniqueId;
    private String deviceName;
    private PairingManager pm;

    private static final int DEFAULT_HTTPS_PORT = 47984;
    public static final int DEFAULT_HTTP_PORT = 47989;
    public static final int SHORT_CONNECTION_TIMEOUT = 3000;
    public static final int LONG_CONNECTION_TIMEOUT = 5000;
    public static final int READ_TIMEOUT = 7000;
    // Pocketop: 깨지거나 일부러 꼬아 놓은 답을 거절한다 (본가 6f5349ae, 4a0a76b0). 아래 XML 을 읽는 곳들
    private static final int MAX_XML_DEPTH = 64;
    // Pocketop: PC 가 보낸 답을 끝없이 담지 않는다 (본가 2566159a, fc6140a9)
    private static final int MAX_HTTP_RESPONSE_BYTES = 16 * 1024 * 1024;
    private static final int MAX_SERVERINFO_RESPONSE_BYTES = 256 * 1024;

    /** Pocketop: 답이 상한을 넘어 받지 않았다. 부르는 쪽이 다른 실패와 가른다. 글에는 크기만 있고 받은 내용이나 주소는 없다 */
    public static final class ReplyTooLargeException extends IOException {
        /** 넘은 상한 (바이트) */
        public final int maxBytes;

        ReplyTooLargeException(String message, int maxBytes) {
            super(message);
            this.maxBytes = maxBytes;
        }
    }

    // Print URL and content to logcat on debug builds
    // Pocketop: 끈다. Pocketop 은 늘 디버그 빌드라 켜 두면 launch·resume 주소의 rikey(입력 암호 키)와 uniqueid 가 logcat 에 남는다
    private static boolean verbose = false;

    private HttpUrl baseUrlHttp;

    private int httpsPort;
    
    private OkHttpClient httpClientLongConnectTimeout;
    private OkHttpClient httpClientLongConnectNoReadTimeout;
    private OkHttpClient httpClientShortConnectTimeout;

    private X509TrustManager defaultTrustManager;
    private X509TrustManager trustManager;
    private X509KeyManager keyManager;
    private X509Certificate serverCert;

    void setServerCert(X509Certificate serverCert) {
        this.serverCert = serverCert;
    }

    /**
     * Pocketop: 이 객체로 보낸 요청 가운데 진행 중인 것을 모두 끊는다 (기다리던 스레드는 IOException 을 받는다).
     * pair·launch·resume·cancel 은 읽기 시간 제한이 없어, PC 가 답하지 않으면 그만둘 길이 이것뿐이다.
     * 세 클라이언트는 newBuilder() 로 만든 것이라 dispatcher 를 함께 쓴다. 소켓을 닫으므로 메인 스레드에서 부르지 않는다
     */
    public void pocketopCancelAll() {
        httpClientLongConnectTimeout.dispatcher().cancelAll();
    }

    /** Pocketop: 이 객체의 요청을 모두 이 공장이 만든 소켓으로 보낸다 (#64: 와이파이에 묶은 소켓). 첫 요청 앞에서 부른다 */
    public void pocketopSetSocketFactory(javax.net.SocketFactory f) {
        httpClientLongConnectTimeout = httpClientLongConnectTimeout.newBuilder().socketFactory(f).build();
        httpClientShortConnectTimeout = httpClientShortConnectTimeout.newBuilder().socketFactory(f).build();
        httpClientLongConnectNoReadTimeout = httpClientLongConnectNoReadTimeout.newBuilder().socketFactory(f).build();
    }

    private static X509TrustManager getDefaultTrustManager() {
        try {
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init((KeyStore) null);

            for (TrustManager tm : tmf.getTrustManagers()) {
                if (tm instanceof X509TrustManager) {
                    return (X509TrustManager) tm;
                }
            }
        } catch (NoSuchAlgorithmException e) {
            throw new RuntimeException(e);
        } catch (KeyStoreException e) {
            throw new RuntimeException(e);
        }

        throw new IllegalStateException("No X509 trust manager found");
    }

    private void initializeHttpState(final LimelightCryptoProvider cryptoProvider) {
        keyManager = new X509KeyManager() {
            public String chooseClientAlias(String[] keyTypes,
                    Principal[] issuers, Socket socket) { return "Limelight-RSA"; }
            public String chooseServerAlias(String keyType, Principal[] issuers,
                    Socket socket) { return null; }
            public X509Certificate[] getCertificateChain(String alias) {
                return new X509Certificate[] {cryptoProvider.getClientCertificate()};
            }
            public String[] getClientAliases(String keyType, Principal[] issuers) { return null; }
            public PrivateKey getPrivateKey(String alias) {
                return cryptoProvider.getClientPrivateKey();
            }
            public String[] getServerAliases(String keyType, Principal[] issuers) { return null; }
        };

        defaultTrustManager = getDefaultTrustManager();
        trustManager = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
            public void checkClientTrusted(X509Certificate[] certs, String authType) {
                throw new IllegalStateException("Should never be called");
            }
            public void checkServerTrusted(X509Certificate[] certs, String authType) throws CertificateException {
                try {
                    // Try the default trust manager first to allow pairing with certificates
                    // that chain up to a trusted root CA. This will raise CertificateException
                    // if the certificate is not trusted (expected for GFE's self-signed certs).
                    defaultTrustManager.checkServerTrusted(certs, authType);
                } catch (CertificateException e) {
                    // Check the server certificate if we've paired to this host
                    if (certs.length == 1 && NvHTTP.this.serverCert != null) {
                        if (!certs[0].equals(NvHTTP.this.serverCert)) {
                            throw new CertificateException("Certificate mismatch");
                        }
                    }
                    else {
                        // The cert chain doesn't look like a self-signed cert or we don't have
                        // a certificate pinned, so re-throw the original validation error.
                        throw e;
                    }
                }
            }
        };

        HostnameVerifier hv = new HostnameVerifier() {
            public boolean verify(String hostname, SSLSession session) {
                try {
                    Certificate[] certificates = session.getPeerCertificates();
                    if (certificates.length == 1 && certificates[0].equals(NvHTTP.this.serverCert)) {
                        // Allow any hostname if it's our pinned cert
                        return true;
                    }
                } catch (SSLPeerUnverifiedException e) {
                    e.printStackTrace();
                }

                // Fall back to default HostnameVerifier for validating CA-issued certs
                return HttpsURLConnection.getDefaultHostnameVerifier().verify(hostname, session);
            }
        };

        httpClientLongConnectTimeout = new OkHttpClient.Builder()
                .connectionPool(new ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
                .hostnameVerifier(hv)
                .readTimeout(READ_TIMEOUT, TimeUnit.MILLISECONDS)
                .connectTimeout(LONG_CONNECTION_TIMEOUT, TimeUnit.MILLISECONDS)
                // Pocketop: 조금씩 끝없이 보내는 답에 붙들리지 않게 요청 전체의 시간도 막는다 (본가 0b098b30).
                // 사람을 기다리는 pair·launch·resume·cancel 은 아래 NoReadTimeout 이라 막지 않는다
                .callTimeout(LONG_CONNECTION_TIMEOUT + READ_TIMEOUT, TimeUnit.MILLISECONDS)
                // Pocketop: 답이 다른 주소로 가라고 해도 따라가지 않는다 (본가 65abc3b8). Sunshine·Apollo 는 게임 포트에서 넘겨주지 않고,
                // 따라가면 PC 인 척하는 쪽이 폰으로 하여금 다른 기기에 요청하게 할 수 있다
                .followRedirects(false)
                .followSslRedirects(false)
                .proxy(Proxy.NO_PROXY)
                .build();

        httpClientShortConnectTimeout = httpClientLongConnectTimeout.newBuilder()
                .connectTimeout(SHORT_CONNECTION_TIMEOUT, TimeUnit.MILLISECONDS)
                .callTimeout(SHORT_CONNECTION_TIMEOUT + READ_TIMEOUT, TimeUnit.MILLISECONDS)
                .build();

        httpClientLongConnectNoReadTimeout = httpClientLongConnectTimeout.newBuilder()
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .callTimeout(0, TimeUnit.MILLISECONDS)
                .build();
    }

    public HttpUrl getHttpsUrl(boolean likelyOnline) throws IOException {
        if (httpsPort == 0) {
            // Fetch the HTTPS port if we don't have it already
            try {
                httpsPort = getHttpsPort(openHttpConnectionToString(likelyOnline ? httpClientLongConnectTimeout : httpClientShortConnectTimeout,
                        baseUrlHttp, "serverinfo"));
            } catch (XmlPullParserException e) {
                throw new IOException(e);
            }
        }

        return new HttpUrl.Builder().scheme("https").host(baseUrlHttp.host()).port(httpsPort).build();
    }
    
    public NvHTTP(ComputerDetails.AddressTuple address, int httpsPort, String uniqueId, X509Certificate serverCert, LimelightCryptoProvider cryptoProvider) throws IOException {
        this.uniqueId = uniqueId;

        // Pocketop: 상류 DeviceUtils.getModel() 과 같은 값 (DeviceUtils 는 가져오지 않았다)
        this.deviceName = android.os.Build.MODEL == null ? "" : android.os.Build.MODEL.trim().replaceAll("\\s*", "");

        this.serverCert = serverCert;

        initializeHttpState(cryptoProvider);

        this.httpsPort = httpsPort;

        try {
            // If this is an IPv4-mapped IPv6 address, OkHTTP will choke on it if it's
            // in IPv6 form, because InetAddress.getByName() will return an Inet4Address
            // for what OkHTTP thinks is an IPv6 address. Normalize it into IPv4 form
            // to avoid triggering this bug.
            String addressString = address.address;
            if (addressString.contains(":") && addressString.contains(".")) {
                InetAddress addr = InetAddress.getByName(addressString);
                if (addr instanceof Inet4Address) {
                    addressString = ((Inet4Address)addr).getHostAddress();
                }
            }

            this.baseUrlHttp = new HttpUrl.Builder()
                    .scheme("http")
                    .host(addressString)
                    .port(address.port)
                    .build();
        } catch (IllegalArgumentException e) {
            // Encapsulate IllegalArgumentException into IOException for callers to handle more easily
            throw new IOException(e);
        }

        this.pm = new PairingManager(this, cryptoProvider);
    }

    private static XmlPullParser createXmlPullParser() throws XmlPullParserException {
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setValidating(false);
        XmlPullParser xpp = factory.newPullParser();
        if (xpp.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) {
            xpp.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        }
        return xpp;
    }

    static String getXmlString(Reader r, String tagname, boolean throwIfMissing) throws XmlPullParserException, IOException {
        XmlPullParser xpp = createXmlPullParser();
        Stack<String> currentTag = new Stack<>();
        boolean sawRoot = false;
        boolean rootTerminated = false;
        String result = null;
        boolean found = false;
        int capturingDepth = -1;
        StringBuilder tagText = null;

        try {
            xpp.setInput(r);
            int eventType = xpp.getEventType();

            while (eventType != XmlPullParser.END_DOCUMENT) {
                switch (eventType) {
                case (XmlPullParser.START_TAG): {
                    String name = xpp.getName();
                    if (currentTag.size() >= MAX_XML_DEPTH) {
                        throw new XmlPullParserException("Malformed XML: Maximum nesting depth exceeded");
                    }
                    if (currentTag.isEmpty()) {
                        if (sawRoot || !"root".equals(name)) {
                            throw new XmlPullParserException("Malformed XML: Unexpected root element: " + name);
                        }
                        verifyResponseStatus(xpp);
                        sawRoot = true;
                    }
                    currentTag.push(name);
                    if (!found && capturingDepth == -1 && name.equals(tagname)) {
                        capturingDepth = currentTag.size();
                        tagText = new StringBuilder();
                    }
                    break;
                }
                case (XmlPullParser.END_TAG): {
                    if (capturingDepth == currentTag.size()) {
                        if (tagText.length() > 0) {
                            result = tagText.toString();
                            found = true;
                        }
                        capturingDepth = -1;
                        tagText = null;
                    }
                    String popped = currentTag.pop();
                    if (currentTag.isEmpty() && "root".equals(popped)) {
                        rootTerminated = true;
                    }
                    break;
                }
                case (XmlPullParser.TEXT):
                    if (capturingDepth == currentTag.size()) {
                        tagText.append(xpp.getText());
                    }
                    break;
                }
                eventType = xpp.next();
            }
        } catch (RuntimeException e) {
            throw new XmlPullParserException("Malformed XML: " + e.getMessage(), xpp, e);
        }

        if (!rootTerminated) {
            throw new XmlPullParserException("Malformed XML: Root tag was not terminated");
        }

        if (found) {
            return result;
        }

        if (throwIfMissing) {
            // We throw an XmlPullParserException here for ease of handling in all the various callers.
            // We could also throw an IOException, but some callers expect those in cases where the
            // host may not be reachable. We want to distinguish unreachable hosts vs. hosts that
            // are returning garbage XML to us, so we use XmlPullParserException instead.
            throw new XmlPullParserException("Missing mandatory field in host response: "+tagname);
        }

        return null;
    }

    static String getXmlString(String str, String tagname, boolean throwIfMissing) throws XmlPullParserException, IOException {
        return getXmlString(new StringReader(str), tagname, throwIfMissing);
    }

    // Pocketop: Artemis 에만 있는 메서드라, 본가 6f5349ae 가 getXmlString 에 한 것을 여기에도 한다
    static List<String> getXmlArray(Reader r, String tagname, boolean throwIfMissing) throws XmlPullParserException, IOException {
        XmlPullParser xpp = createXmlPullParser();
        Stack<String> currentTag = new Stack<>();
        List<String> array = new ArrayList<>();

        try {
            xpp.setInput(r);
            int eventType = xpp.getEventType();

            while (eventType != XmlPullParser.END_DOCUMENT) {
                switch (eventType) {
                case (XmlPullParser.START_TAG):
                    if (currentTag.size() >= MAX_XML_DEPTH) {
                        throw new XmlPullParserException("Malformed XML: Maximum nesting depth exceeded");
                    }
                    currentTag.push(xpp.getName());
                    break;
                case (XmlPullParser.END_TAG):
                    currentTag.pop();
                    break;
                case (XmlPullParser.TEXT):
                    if (currentTag.peek().equals(tagname)) {
                        array.add(xpp.getText());
                    }
                    break;
                }
                eventType = xpp.next();
            }
        } catch (RuntimeException e) {
            throw new XmlPullParserException("Malformed XML: " + e.getMessage(), xpp, e);
        }

        if (throwIfMissing && array.isEmpty()) {
            throw new XmlPullParserException("Missing mandatory field in host response: "+tagname);
        }

        return array;
    }

    static List<String> getXmlArray(String str, String tagname, boolean throwIfMissing) throws XmlPullParserException, IOException {
        return getXmlArray(new StringReader(str), tagname, throwIfMissing);
    }
    
    private static void verifyResponseStatus(XmlPullParser xpp) throws HostHttpResponseException, XmlPullParserException {
        // We use Long.parseLong() because in rare cases GFE can send back a status code of
        // 0xFFFFFFFF, which will cause Integer.parseInt() to throw a NumberFormatException due
        // to exceeding Integer.MAX_VALUE. We'll get the desired error code of -1 by just casting
        // the resulting long into an int.
        String statusCodeStr = xpp.getAttributeValue(XmlPullParser.NO_NAMESPACE, "status_code");
        if (statusCodeStr == null) {
            throw new XmlPullParserException("Missing status_code attribute in root element");
        }

        int statusCode;
        try {
            statusCode = (int) Long.parseLong(statusCodeStr);
        } catch (NumberFormatException e) {
            throw new XmlPullParserException("Malformed status_code attribute: " + statusCodeStr);
        }

        if (statusCode != 200) {
            String statusMsg = xpp.getAttributeValue(XmlPullParser.NO_NAMESPACE, "status_message");
            if (statusCode == -1 && "Invalid".equals(statusMsg)) {
                // Special case handling an audio capture error which GFE doesn't
                // provide any useful status message for.
                statusCode = 418;
                statusMsg = "Missing audio capture device. Reinstall GeForce Experience.";
            }
            throw new HostHttpResponseException(statusCode, statusMsg);
        }
    }
    
    public String getServerInfo(boolean likelyOnline) throws IOException, XmlPullParserException {
        String resp;

        // If we believe the PC is online, give it a little extra time to respond
        OkHttpClient client = likelyOnline ? httpClientLongConnectTimeout : httpClientShortConnectTimeout;
        
        //
        // TODO: Shield Hub uses HTTP for this and is able to get an accurate PairStatus with HTTP.
        // For some reason, we always see PairStatus is 0 over HTTP and only 1 over HTTPS. It looks
        // like there are extra request headers required to make this stuff work over HTTP.
        //

        // When we have a pinned cert, use HTTPS to fetch serverinfo and fall back on cert mismatch
        if (serverCert != null) {
            try {
                try {
                    resp = openHttpConnectionToString(client, getHttpsUrl(likelyOnline), "serverinfo");
                } catch (SSLHandshakeException e) {
                    // Detect if we failed due to a server cert mismatch
                    if (e.getCause() instanceof CertificateException) {
                        // Jump to the GfeHttpResponseException exception handler to retry
                        // over HTTP which will allow us to pair again to update the cert
                        throw new HostHttpResponseException(401, "Server certificate mismatch");
                    }
                    else {
                        throw e;
                    }
                }

                // This will throw an exception if the request came back with a failure status.
                // We want this because it will throw us into the HTTP case if the client is unpaired.
                getServerVersion(resp);
            }
            catch (HostHttpResponseException e) {
                if (e.getErrorCode() == 401) {
                    // Cert validation error - fall back to HTTP
                    return openHttpConnectionToString(client, baseUrlHttp, "serverinfo");
                }

                // If it's not a cert validation error, throw it
                throw e;
            }

            return resp;
        }
        else {
            // No pinned cert, so use HTTP
            return openHttpConnectionToString(client, baseUrlHttp, "serverinfo");
        }
    }

    private static final Pattern IPV4_LITERAL_PATTERN = Pattern.compile(
            "((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)");

    // Pocketop: PC 가 적어 보낸 주소는 IP 글자일 때만 쓴다 (본가 fe34100a)
    static String parseHostIpLiteral(String ipStr) {
        if (ipStr == null || ipStr.isEmpty() || ipStr.indexOf('%') != -1 ||
                ipStr.indexOf('[') != -1 || ipStr.indexOf(']') != -1) {
            return null;
        }

        // Validate syntax as a numeric IP literal before calling InetAddress.getByName()
        // so host-supplied strings can never trigger DNS resolution.
        String canonicalHost;
        if (ipStr.indexOf(':') != -1) {
            try {
                canonicalHost = new HttpUrl.Builder()
                        .scheme("http")
                        .host(ipStr)
                        .build()
                        .host();
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        else if (IPV4_LITERAL_PATTERN.matcher(ipStr).matches()) {
            canonicalHost = ipStr;
        }
        else {
            return null;
        }

        InetAddress addr;
        try {
            addr = InetAddress.getByName(canonicalHost);
        } catch (UnknownHostException e) {
            return null;
        }

        if (addr.isLoopbackAddress() || addr.isMulticastAddress() || addr.isAnyLocalAddress()) {
            return null;
        }

        if (addr instanceof Inet4Address) {
            byte[] v4Bytes = addr.getAddress();
            if (v4Bytes[0] == (byte) 0xFF && v4Bytes[1] == (byte) 0xFF &&
                    v4Bytes[2] == (byte) 0xFF && v4Bytes[3] == (byte) 0xFF) {
                return null;
            }
        }
        else if (!(addr instanceof Inet6Address) || ((Inet6Address) addr).getScopeId() != 0) {
            return null;
        }

        return addr.getHostAddress();
    }

    private static ComputerDetails.AddressTuple makeTuple(String address, int port) {
        if (address == null) {
            return null;
        }

        return new ComputerDetails.AddressTuple(address, port);
    }

    public ComputerDetails getComputerDetails(String serverInfo) throws IOException, XmlPullParserException {
        ComputerDetails details = new ComputerDetails();

        // Validate mandatory appversion field is present
        getServerVersion(serverInfo);

        details.name = getXmlString(serverInfo, "hostname", false);
        if (details.name == null || details.name.trim().isEmpty()) {
            details.name = "UNKNOWN";
        }

        // UUID is mandatory to determine which machine is responding
        details.uuid = getXmlString(serverInfo, "uniqueid", true);

        String permStr = getXmlString(serverInfo, "Permission", false);
        if (permStr != null) {
            try {
                details.permission = Integer.parseInt(permStr);
            } catch (Exception ignored) {
                details.permission = -1;
            }
        }

        details.httpsPort = getHttpsPort(serverInfo);

        details.macAddress = getXmlString(serverInfo, "mac", false);

        // FIXME: Do we want to use the current port?
        String localIp = getXmlString(serverInfo, "LocalIP", false);
        String parsedLocalIp = parseHostIpLiteral(localIp);
        if (parsedLocalIp != null) {
            details.localAddress = makeTuple(parsedLocalIp, baseUrlHttp.port());
        }
        else if (localIp != null && !localIp.isEmpty() && !localIp.startsWith("127.")) {
            LimeLog.warning("Ignoring invalid LocalIP from serverinfo"); // Pocketop: 주소는 로그에 남기지 않는다
        }

        // This is missing on recent GFE versions, but it's present on Sunshine
        details.externalPort = getExternalPort(serverInfo);
        String externalIp = getXmlString(serverInfo, "ExternalIP", false);
        String parsedExternalIp = parseHostIpLiteral(externalIp);
        if (parsedExternalIp != null) {
            details.remoteAddress = makeTuple(parsedExternalIp, details.externalPort);
        }
        else if (externalIp != null && !externalIp.isEmpty()) {
            LimeLog.warning("Ignoring invalid ExternalIP from serverinfo");
        }

        details.vDisplaySupported = getServerSupportsVDisplay(serverInfo);
        if (details.vDisplaySupported) {
            details.vDisplayDriverReady = getServerVDisplayDriverReady(serverInfo);
        }

        details.serverCommands = getServerCmds(serverInfo);

        details.pairState = getPairState(serverInfo);
        details.runningGameId = getCurrentGame(serverInfo);
        details.runningGameUUID = getCurrentGameUUID(serverInfo);

        // The MJOLNIR codename was used by GFE but never by any third-party server
        details.nvidiaServer = getXmlString(serverInfo, "state", true).contains("MJOLNIR");

        // We could reach it so it's online
        details.state = ComputerDetails.State.ONLINE;

        return details;
    }

    public String getCurrentGameUUID(String serverInfo) throws IOException, XmlPullParserException {
        return getXmlString(serverInfo, "currentgameuuid", false);
    }

    public ComputerDetails getComputerDetails(boolean likelyOnline) throws IOException, XmlPullParserException {
        return getComputerDetails(getServerInfo(likelyOnline));
    }

    // This hack is Android-specific but we do it on all platforms
    // because it doesn't really matter
    private OkHttpClient performAndroidTlsHack(OkHttpClient client) {
        // Doing this each time we create a socket is required
        // to avoid the SSLv3 fallback that causes connection failures
        try {
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(new KeyManager[] { keyManager }, new TrustManager[] { trustManager }, new SecureRandom());
            return client.newBuilder().sslSocketFactory(sc.getSocketFactory(), trustManager).build();
        } catch (NoSuchAlgorithmException | KeyManagementException e) {
            throw new RuntimeException(e);
        }
    }

    private HttpUrl getCompleteUrl(HttpUrl baseUrl, String path, String query) {
        return baseUrl.newBuilder()
                .addPathSegments(path)
                .query(query)
                .addQueryParameter("devicename", deviceName)
                .addQueryParameter("uniqueid", uniqueId)
                .addQueryParameter("uuid", UUID.randomUUID().toString())
                .build();
    }

    // Read timeout should be enabled for any HTTP query that requires no outside action
    // on the GFE server. Examples of queries that DO require outside action are launch, resume, and quit.
    // The initial pair query does require outside action (user entering a PIN) but subsequent pairing
    // queries do not.
    private ResponseBody openHttpConnection(OkHttpClient client, HttpUrl baseUrl, String path, String query, RequestBody requestBody) throws IOException {
        HttpUrl completeUrl = getCompleteUrl(baseUrl, path, query);
        Request.Builder _builder = new Request.Builder().url(completeUrl);
        Request request;
        if (requestBody == null) request = _builder.get().build();
        else request = _builder.post(requestBody).build();

        Response response = performAndroidTlsHack(client).newCall(request).execute();

        ResponseBody body = response.body();
        
        if (response.isSuccessful()) {
            return body;
        }
        
        // Unsuccessful, so close the response body
        if (body != null) {
            body.close();
        }
        
        if (response.code() == 404) {
            throw new FileNotFoundException(completeUrl.toString());
        }
        else {
            throw new HostHttpResponseException(response.code(), response.message());
        }
    }

    // Pocketop: 본가 2566159a 를 옮김. 알린 길이가 크면 읽지 않고, 길이를 알리지 않으면 읽다가 넘는 데서 멈춘다
    private static byte[] readResponseBodyBytes(ResponseBody body, int maxBytes) throws IOException {
        long contentLength = body.contentLength();
        if (contentLength > maxBytes) {
            throw new ReplyTooLargeException("HTTP response body too large: " + contentLength, maxBytes);
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(
                contentLength > 0 ? (int) Math.min(contentLength, 64 * 1024) : 4096);
        byte[] buffer = new byte[8192];
        int total = 0;
        try (InputStream in = body.byteStream()) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new ReplyTooLargeException("HTTP response body exceeded maximum size", maxBytes);
                }
                out.write(buffer, 0, read);
            }
        }
        return out.toByteArray();
    }

    private static String readResponseBodyString(ResponseBody body, int maxBytes) throws IOException {
        byte[] bytes = readResponseBodyBytes(body, maxBytes);
        try (ResponseBody boundedBody = ResponseBody.create(bytes, body.contentType())) {
            return boundedBody.string();
        }
    }

    private String openHttpConnectionToString(OkHttpClient client, HttpUrl baseUrl, String path) throws IOException {
        return openHttpConnectionToString(client, baseUrl, path, null, null);
    }

    private String openHttpConnectionToString(OkHttpClient client, HttpUrl baseUrl, String path, String query) throws IOException {
        return openHttpConnectionToString(client, baseUrl, path, query, null);
    }

    private String openHttpConnectionToString(OkHttpClient client, HttpUrl baseUrl, String path, String query, RequestBody requestBody) throws IOException {
        try (ResponseBody resp = openHttpConnection(client, baseUrl, path, query, requestBody)) {
            String respString = readResponseBodyString(resp, path.equals("serverinfo") ? MAX_SERVERINFO_RESPONSE_BYTES : MAX_HTTP_RESPONSE_BYTES);

            if (verbose && !path.equals("serverinfo")) {
                LimeLog.info(getCompleteUrl(baseUrl, path, query)+" -> "+respString);
            }

            return respString;
        } catch (IOException e) {
            if (verbose && !path.equals("serverinfo")) {
                LimeLog.warning(getCompleteUrl(baseUrl, path, query)+" -> "+e.getMessage());
                e.printStackTrace();
            }
            
            throw e;
        }
    }

    public String getServerVersion(String serverInfo) throws XmlPullParserException, IOException {
        // appversion is present in all supported GFE versions
        return getXmlString(serverInfo, "appversion", true);
    }

    public boolean getServerSupportsVDisplay(String serverInfo) throws XmlPullParserException, IOException {
        String supportVdisplay = getXmlString(serverInfo, "VirtualDisplayCapable", false);
        if (supportVdisplay == null) {
            return false;
        }

        return supportVdisplay.equals("true");
    }

    public boolean getServerVDisplayDriverReady(String serverInfo) throws XmlPullParserException, IOException {
        String driverReady = getXmlString(serverInfo, "VirtualDisplayDriverReady", false);
        if (driverReady == null) {
            return false;
        }

        return driverReady.equals("true");
    }

    public List<String> getServerCmds(String serverInfo) throws XmlPullParserException, IOException {
        return getXmlArray(serverInfo, "ServerCommand", false);
    }

    public PairingManager.PairState getPairState() throws IOException, XmlPullParserException {
        return getPairState(getServerInfo(true));
    }

    public PairingManager.PairState getPairState(String serverInfo) throws IOException, XmlPullParserException {
        String pairStatus = NvHTTP.getXmlString(serverInfo, "PairStatus", true);
        if ("1".equals(pairStatus)) {
            return PairState.PAIRED;
        }
        else if ("0".equals(pairStatus)) {
            return PairState.NOT_PAIRED;
        }
        else {
            throw new XmlPullParserException("Malformed PairStatus field: " + pairStatus);
        }
    }
    
    public long getMaxLumaPixelsH264(String serverInfo) throws XmlPullParserException, IOException {
        // MaxLumaPixelsH264 wasn't present on old GFE versions
        String str = getXmlString(serverInfo, "MaxLumaPixelsH264", false);
        if (str != null) {
            try {
                return Long.parseLong(str);
            } catch (NumberFormatException e) {
                throw new XmlPullParserException("Malformed MaxLumaPixelsH264 field: " + str);
            }
        } else {
            return 0;
        }
    }
    
    public long getMaxLumaPixelsHEVC(String serverInfo) throws XmlPullParserException, IOException {
        // MaxLumaPixelsHEVC wasn't present on old GFE versions
        String str = getXmlString(serverInfo, "MaxLumaPixelsHEVC", false);
        if (str != null) {
            try {
                return Long.parseLong(str);
            } catch (NumberFormatException e) {
                throw new XmlPullParserException("Malformed MaxLumaPixelsHEVC field: " + str);
            }
        } else {
            return 0;
        }
    }

    // Possible meaning of bits
    // Bit 0: H.264 Baseline
    // Bit 1: H.264 High
    // ----
    // Bit 8: HEVC Main
    // Bit 9: HEVC Main10
    // Bit 10: HEVC Main10 4:4:4
    // Bit 11: ???
    public long getServerCodecModeSupport(String serverInfo) throws XmlPullParserException, IOException {
        // ServerCodecModeSupport wasn't present on old GFE versions
        String str = getXmlString(serverInfo, "ServerCodecModeSupport", false);
        if (str != null) {
            try {
                return Long.parseLong(str);
            } catch (NumberFormatException e) {
                throw new XmlPullParserException("Malformed ServerCodecModeSupport field: " + str);
            }
        } else {
            return 0;
        }
    }
    
    public String getGpuType(String serverInfo) throws XmlPullParserException, IOException {
        // ServerCodecModeSupport wasn't present on old GFE versions
        return getXmlString(serverInfo, "gputype", false);
    }

    public String getGfeVersion(String serverInfo) throws XmlPullParserException, IOException {
        // ServerCodecModeSupport wasn't present on old GFE versions
        return getXmlString(serverInfo, "GfeVersion", false);
    }
    
    public boolean supports4K(String serverInfo) throws XmlPullParserException, IOException {
        // Only allow 4K on GFE 3.x. GfeVersion wasn't present on very old versions of GFE.
        String gfeVersionStr = getXmlString(serverInfo, "GfeVersion", false);
        if (gfeVersionStr == null || gfeVersionStr.startsWith("2.")) {
            return false;
        }

        return true;
    }

    public int getCurrentGame(String serverInfo) throws IOException, XmlPullParserException {
        // GFE 2.8 started keeping currentgame set to the last game played. As a result, it no longer
        // has the semantics that its name would indicate. To contain the effects of this change as much
        // as possible, we'll force the current game to zero if the server isn't in a streaming session.
        if (getXmlString(serverInfo, "state", true).endsWith("_SERVER_BUSY")) {
            String currentGameStr = getXmlString(serverInfo, "currentgame", true);
            try {
                return Integer.parseInt(currentGameStr);
            } catch (NumberFormatException e) {
                throw new XmlPullParserException("Malformed currentgame field: " + currentGameStr);
            }
        }
        else {
            return 0;
        }
    }

    public int getHttpsPort(String serverInfo) throws XmlPullParserException, IOException {
        String httpsPortStr = getXmlString(serverInfo, "HttpsPort", false);
        if (httpsPortStr == null) {
            return DEFAULT_HTTPS_PORT;
        }
        int port;
        try {
            port = Integer.parseInt(httpsPortStr);
        } catch (NumberFormatException e) {
            throw new XmlPullParserException("Malformed HttpsPort field: " + httpsPortStr);
        }
        if (port < 1 || port > 65535) {
            throw new XmlPullParserException("Malformed HttpsPort field: " + httpsPortStr);
        }
        return port;
    }

    public int getExternalPort(String serverInfo) throws XmlPullParserException, IOException {
        // This is an extension which is not present in GFE. It is present for Sunshine to be able
        // to support dynamic HTTP WAN ports without requiring the user to manually enter the port.
        String externalPortStr = getXmlString(serverInfo, "ExternalPort", false);
        if (externalPortStr == null) {
            return baseUrlHttp.port();
        }
        int port;
        try {
            port = Integer.parseInt(externalPortStr);
        } catch (NumberFormatException e) {
            throw new XmlPullParserException("Malformed ExternalPort field: " + externalPortStr);
        }
        if (port < 1 || port > 65535) {
            throw new XmlPullParserException("Malformed ExternalPort field: " + externalPortStr);
        }
        return port;
    }

    /**
     * Get an app by ID
     * @param appId The ID of the app
     * @see #getAppByName(String) for alternative.
     * @return app details, or null if no app with that ID exists
     */
    public NvApp getAppById(int appId) throws IOException, XmlPullParserException {
        LinkedList<NvApp> appList = getAppList();
        for (NvApp appFromList : appList) {
            if (appFromList.getAppId() == appId) {
                return appFromList;
            }
        }
        return null;
    }

    /**
     * Get an app by name
     * NOTE: It is perfectly valid for multiple apps to have the same name,
     * this function will only return the first one it finds.
     * Consider using getAppById instead.
     * @param appName The name of the app
     * @see #getAppById(int) for alternative.
     * @return app details, or null if no app with that name exists
     */
    public NvApp getAppByName(String appName) throws IOException, XmlPullParserException {
        LinkedList<NvApp> appList = getAppList();
        for (NvApp appFromList : appList) {
            if (appFromList.getAppName().equalsIgnoreCase(appName)) {
                return appFromList;
            }
        }
        return null;
    }

    public PairingManager getPairingManager() {
        return pm;
    }
    
    public static LinkedList<NvApp> getAppListByReader(Reader r) throws XmlPullParserException, IOException {
        XmlPullParser xpp = createXmlPullParser();
        LinkedList<NvApp> appList = new LinkedList<>();
        Stack<String> currentTag = new Stack<>();
        boolean sawRoot = false;
        boolean rootTerminated = false;
        NvApp currentApp = null;
        int appDepth = -1;
        String currentFieldName = null;
        StringBuilder currentFieldText = null;

        try {
            xpp.setInput(r);
            int eventType = xpp.getEventType();

            while (eventType != XmlPullParser.END_DOCUMENT) {
                switch (eventType) {
                case (XmlPullParser.START_TAG): {
                    String name = xpp.getName();
                    if (currentTag.size() >= MAX_XML_DEPTH) {
                        throw new XmlPullParserException("Malformed XML: Maximum nesting depth exceeded");
                    }
                    if (currentTag.isEmpty()) {
                        if (sawRoot || !"root".equals(name)) {
                            throw new XmlPullParserException("Malformed XML: Unexpected root element: " + name);
                        }
                        verifyResponseStatus(xpp);
                        sawRoot = true;
                    }
                    currentTag.push(name);
                    if ("App".equals(name)) {
                        if (currentApp != null) {
                            throw new XmlPullParserException("Malformed XML: Nested App element");
                        }
                        currentApp = new NvApp();
                        appDepth = currentTag.size();
                        appList.addLast(currentApp);
                    }
                    else if (currentApp != null && currentTag.size() == appDepth + 1 &&
                            ("AppTitle".equals(name) || "UUID".equals(name) || "IDX".equals(name) || "ID".equals(name) || "IsHdrSupported".equals(name))) {
                        currentFieldName = name;
                        currentFieldText = new StringBuilder();
                    }
                    break;
                }
                case (XmlPullParser.END_TAG): {
                    if (currentFieldText != null && currentTag.size() == appDepth + 1) {
                        String value = currentFieldText.toString();
                        if ("AppTitle".equals(currentFieldName)) {
                            if (currentFieldText.length() > 0) {
                                currentApp.setAppName(value);
                            }
                        } else if ("UUID".equals(currentFieldName)) {
                            // Apollo 만 준다. 권한이 없을 때의 앱은 비어 있다
                            currentApp.setAppUUID(value);
                        } else if ("IDX".equals(currentFieldName)) {
                            try {
                                currentApp.setAppIndex(Integer.parseInt(value));
                            } catch (NumberFormatException e) {
                                throw new XmlPullParserException("Malformed app index: " + value);
                            }
                        } else if ("ID".equals(currentFieldName)) {
                            try {
                                currentApp.setAppId(Integer.parseInt(value));
                            } catch (NumberFormatException e) {
                                throw new XmlPullParserException("Malformed app ID: " + value);
                            }
                        } else if ("IsHdrSupported".equals(currentFieldName)) {
                            if (currentFieldText.length() > 0) {
                                if ("1".equals(value)) {
                                    currentApp.setHdrSupported(true);
                                } else if ("0".equals(value)) {
                                    currentApp.setHdrSupported(false);
                                } else {
                                    throw new XmlPullParserException("Malformed IsHdrSupported value: " + value);
                                }
                            }
                        }
                        currentFieldName = null;
                        currentFieldText = null;
                    }
                    if (currentApp != null && currentTag.size() == appDepth) {
                        if (!currentApp.isInitialized()) {
                            throw new XmlPullParserException("Malformed XML: App missing ID");
                        }
                        // Pocketop: 본가는 이름이 없는 앱이 하나라도 있으면 목록을 통째로 거절한다. PC 에서 이름을 비워 둘 수 있어, 지금까지처럼 그대로 둔다
                        currentApp = null;
                        appDepth = -1;
                    }
                    String popped = currentTag.pop();
                    if (currentTag.isEmpty() && "root".equals(popped)) {
                        rootTerminated = true;
                    }
                    break;
                }
                case (XmlPullParser.TEXT):
                    if (currentFieldText != null && currentTag.size() == appDepth + 1) {
                        currentFieldText.append(xpp.getText());
                    }
                    break;
                }
                eventType = xpp.next();
            }
        } catch (RuntimeException e) {
            throw new XmlPullParserException("Malformed XML: " + e.getMessage(), xpp, e);
        }

        // Throw a malformed XML exception if we've not seen the root tag ended
        if (!rootTerminated) {
            throw new XmlPullParserException("Malformed XML: Root tag was not terminated");
        }

        return appList;
    }
    
    public String getAppListRaw() throws IOException {
        return openHttpConnectionToString(httpClientLongConnectTimeout, getHttpsUrl(true), "applist");
    }
    
    public LinkedList<NvApp> getAppList() throws HostHttpResponseException, IOException, XmlPullParserException {
        if (verbose) {
            // Use the raw function so the app list is printed
            return getAppListByReader(new StringReader(getAppListRaw()));
        }
        else {
            try (final ResponseBody resp = openHttpConnection(httpClientLongConnectTimeout, getHttpsUrl(true), "applist", null, null)) {
                return getAppListByReader(new StringReader(readResponseBodyString(resp, MAX_HTTP_RESPONSE_BYTES)));
            }
        }
    }

    String executePairingCommand(String additionalArguments, boolean enableReadTimeout) throws HostHttpResponseException, IOException {
        return openHttpConnectionToString(enableReadTimeout ? httpClientLongConnectTimeout : httpClientLongConnectNoReadTimeout,
                baseUrlHttp, "pair", "updateState=1&" + additionalArguments);
    }

    String executePairingChallenge() throws HostHttpResponseException, IOException {
        return openHttpConnectionToString(httpClientLongConnectTimeout, getHttpsUrl(true),
                "pair", "updateState=1&phrase=pairchallenge");
    }

    // Pocketop: 상류는 여기서 난 예외를 그대로 던져, PairingManager 가 이미 정한 까닭(PIN_WRONG 등)이 부른 쪽에 닿지 못했다.
    // /unpair 는 GFE 에만 있다. Sunshine·Apollo 는 404 를 주므로 맺다 만 페어링을 다른 길로 버리게 한다
    public void unpair() {
        try {
            try {
                openHttpConnectionToString(httpClientLongConnectTimeout, baseUrlHttp, "unpair");
            } catch (FileNotFoundException e) {
                pocketopDropPairing();
            }
        } catch (IOException e) {
            LimeLog.warning("Pocketop: 맺다 만 페어링을 PC 에서 치우지 못함: " + e.getClass().getSimpleName());
        }
    }

    /**
     * Pocketop: Sunshine·Apollo 에 남은 이 폰의 맺다 만 페어링을 버리게 한다. 서버는 페어링을 uniqueid 로 기억하고, 남아 있으면
     * 다음 getservercert 를 PIN 이 맞아도 거절한다 (Apollo "Out of order call", Sunshine 409).
     * 치우라는 요청은 따로 없어, 어느 단계에 있든 서버가 그 기억을 지우고 끝내는 요청을 보낸다: 0 으로 채운 마지막 단계의 답.
     * 차례가 틀리면 그래서, 맞으면 서명이 틀려서 실패한다. 길이는 진짜와 같다 (비밀 16바이트 + RSA-2048 서명): 옛 Sunshine 은 짧은 답이면 지우지 않는다.
     * 남은 것이 없으면 서버는 모르는 uniqueid 라고 답할 뿐이다.
     */
    void pocketopDropPairing() throws IOException {
        executePairingCommand("clientpairingsecret=" + new String(new char[2 * (16 + 256)]).replace('\0', '0'), true);
    }
    
    public InputStream getBoxArt(NvApp app) throws IOException {
        ResponseBody resp = openHttpConnection(httpClientLongConnectTimeout, getHttpsUrl(true), "appasset", "appid=" + app.getAppId() + "&AssetType=2&AssetIdx=0", null);
        return resp.byteStream();
    }
    
    public int getServerMajorVersion(String serverInfo) throws XmlPullParserException, IOException {
        return getServerAppVersionQuad(serverInfo)[0];
    }
    
    public int[] getServerAppVersionQuad(String serverInfo) throws XmlPullParserException, IOException {
        String serverVersion = getServerVersion(serverInfo);
        String[] serverVersionSplit = serverVersion.split("\\.");
        if (serverVersionSplit.length != 4) {
            throw new XmlPullParserException("Malformed server version field: " + serverVersion);
        }
        int[] ret = new int[serverVersionSplit.length];
        for (int i = 0; i < ret.length; i++) {
            try {
                ret[i] = Integer.parseInt(serverVersionSplit[i]);
            } catch (NumberFormatException e) {
                throw new XmlPullParserException("Malformed server version field: " + serverVersion);
            }
        }
        return ret;
    }

    final private static char[] hexArray = "0123456789ABCDEF".toCharArray();
    private static String bytesToHex(byte[] bytes) {
        char[] hexChars = new char[bytes.length * 2];
        for ( int j = 0; j < bytes.length; j++ ) {
            int v = bytes[j] & 0xFF;
            hexChars[j * 2] = hexArray[v >>> 4];
            hexChars[j * 2 + 1] = hexArray[v & 0x0F];
        }
        return new String(hexChars);
    }
    
    public boolean launchApp(ConnectionContext context, String verb, String appUUID, int appId, boolean enableHdr) throws IOException, XmlPullParserException {
        // Using an FPS value over 60 causes SOPS to default to 720p60,
        // so force it to 0 to ensure the correct resolution is set. We
        // used to use 60 here but that locked the frame rate to 60 FPS
        // on GFE 3.20.3.
        float fps = context.isNvidiaServerSoftware && context.streamConfig.getLaunchRefreshRate() > 60 ?
                0 : context.streamConfig.getLaunchRefreshRate();

        int fpsInt = (int)fps;

        if (fpsInt != fps) {
            fpsInt = (int)(fps * 1000);
        }

        boolean enableSops = context.streamConfig.getSops();
        if (context.isNvidiaServerSoftware) {
            // Using an unsupported resolution (not 720p, 1080p, or 4K) causes
            // GFE to force SOPS to 720p60. This is fine for < 720p resolutions like
            // 360p or 480p, but it is not ideal for 1440p and other resolutions.
            // When we detect an unsupported resolution, disable SOPS unless it's under 720p.
            // FIXME: Detect support resolutions using the serverinfo response, not a hardcoded list
            if (context.negotiatedWidth * context.negotiatedHeight > 1280 * 720 &&
                    context.negotiatedWidth * context.negotiatedHeight != 1920 * 1080 &&
                    context.negotiatedWidth * context.negotiatedHeight != 3840 * 2160) {
                LimeLog.info("Disabling SOPS due to non-standard resolution: "+context.negotiatedWidth+"x"+context.negotiatedHeight);
                enableSops = false;
            }
        }

        String xmlStr = openHttpConnectionToString(httpClientLongConnectNoReadTimeout, getHttpsUrl(true), verb,
            "appid=" + appId +
            (appUUID == null ? "" : ("&appuuid=" + appUUID)) +
            "&mode=" + context.negotiatedWidth + "x" + context.negotiatedHeight + "x" + fpsInt +
            "&scaleFactor=" + context.streamConfig.getResolutionScaleFactor() +
            "&additionalStates=1&sops=" + (enableSops ? 1 : 0) +
            "&rikey="+bytesToHex(context.riKey.getEncoded()) +
            "&rikeyid="+context.riKeyId +
            (!enableHdr ? "" : "&hdrMode=1&clientHdrCapVersion=0&clientHdrCapSupportedFlagsInUint32=0&clientHdrCapMetaDataId=NV_STATIC_METADATA_TYPE_1&clientHdrCapDisplayData=0x0x0x0x0x0x0x0x0x0x0") +
            "&virtualDisplay=" + (context.streamConfig.getVirtualDisplay() ? 1 : 0) +
            "&localAudioPlayMode=" + (context.streamConfig.getPlayLocalAudio() ? 1 : 0) +
            "&surroundAudioInfo=" + context.streamConfig.getAudioConfiguration().getSurroundAudioInfo() +
            "&remoteControllersBitmap=" + context.streamConfig.getAttachedGamepadMask() +
            "&gcmap=" + context.streamConfig.getAttachedGamepadMask() +
            "&gcpersist="+(context.streamConfig.getPersistGamepadsAfterDisconnect() ? 1 : 0) +
            MoonBridge.getLaunchUrlQueryParameters());
        if ((verb.equals("launch") && !getXmlString(xmlStr, "gamesession", true).equals("0") ||
                (verb.equals("resume") && !getXmlString(xmlStr, "resume", true).equals("0")))) {
            // sessionUrl0 will be missing for older GFE versions
            context.rtspSessionUrl = getXmlString(xmlStr, "sessionUrl0", false);
            return true;
        }
        else {
            return false;
        }
    }
    
    public boolean quitApp() throws IOException, XmlPullParserException {
        String xmlStr = openHttpConnectionToString(httpClientLongConnectNoReadTimeout, getHttpsUrl(true), "cancel");
        if (getXmlString(xmlStr, "cancel", true).equals("0")) {
            return false;
        }

        // Newer GFE versions will just return success even if quitting fails
        // if we're not the original requestor.
        if (getCurrentGame(getServerInfo(true)) != 0) {
            // Generate a synthetic GfeResponseException letting the caller know
            // that they can't kill someone else's stream.
            throw new HostHttpResponseException(599, "");
        }

        return true;
    }

    public String getClipboard() throws IOException {
        // Add type for future-proof
        // Might return arbitrary type from host if not set
        return openHttpConnectionToString(httpClientLongConnectTimeout, getHttpsUrl(true), "actions/clipboard", "type=text");
    }

    // We currently only support plain text
    public Boolean sendClipboard(String content) throws IOException {
        String resp = openHttpConnectionToString(httpClientLongConnectTimeout, getHttpsUrl(true), "actions/clipboard", "type=text", RequestBody.create(content, MediaType.parse("text/plain")));
        // For handling the 200ed 404 from Sunshine
        if (resp.isEmpty()) {
            return true;
        } else {
            return false;
        }
    }
}
