package io.github.gjaku1031.pocketop.moonlight;

import io.github.gjaku1031.pocketop.failure.FailureText;
import com.limelight.nvstream.http.HostHttpResponseException;

import java.io.InterruptedIOException;
import java.util.Locale;

/**
 * 페어링·연결·PC 세션 끝내기가 실패한 까닭을 사용자 말 한 줄로 (#282). 폰 덱 문라이트 페이지와 모니터 상태 줄에 그대로 나간다.
 * 예외 클래스 이름·상류의 영어 글은 보이지 않는다: 자세한 것은 부르는 쪽이 로그에 남긴다 ({@link AndroidStreamEngine}).
 * 예외는 감싼 것까지 안쪽으로 내려가며 처음 알아본 까닭을 쓴다 (상류 NvHTTP 는 IllegalArgumentException 을 IOException 으로 감싼다).
 * 사슬 내려가기와 망·인증서 같은 일반 까닭은 앱 공용 {@link FailureText} 와 한 벌이고, 여기는 문라이트만 아는 것과 PC 쪽 말만 둔다 (#288)
 */
public final class StreamFailure {
    public enum Reason {
        /** 주소 꼴이 틀림 (okhttp 가 host 로 받지 않음) */
        ADDRESS("PC 주소 형식이 올바르지 않아요 (예: 192." + "168.0.10, pc.local, pc.local:47989)"),
        /** 이름을 IP 로 바꾸지 못함 */
        NOT_FOUND("그 이름의 PC 를 찾지 못했어요 (주소·이름을 확인하세요)"),
        /** 연결 거부·길 없음: PC 가 꺼졌거나 Apollo·Sunshine 이 안 돎 */
        NO_RESPONSE("PC 가 응답하지 않아요 (PC 가 켜져 있고 Apollo·Sunshine 이 도는지, 같은 망·VPN 에 있는지 보세요)"),
        TIMEOUT("PC 가 제때 답하지 않았어요 (시간 초과)"),
        /** 페어링 때 받은 인증서와 PC 의 인증서가 다름 (PC 쪽을 다시 깔았거나 다른 PC 가 그 주소에 있음) */
        CERTIFICATE("PC 의 인증서가 페어링 때와 달라요 (PC 의 Apollo·Sunshine 을 다시 깔았으면 다시 페어링하세요)"),
        /** PC 가 이 기기를 모름 (401): PC 쪽 기기 목록에서 지워졌다 */
        UNPAIRED("PC 가 이 기기를 모른다고 해요 (PC 쪽에서 지워졌으면 다시 페어링하세요)"),
        /** 403: Apollo 는 PIN 으로 새로 페어링한 기기에 권한을 조금만 준다 (앱 목록 보기·실행·입력이 꺼져 있다) */
        FORBIDDEN("PC 의 Apollo 웹 화면 > Clients 에서 이 기기 권한(실행·입력)을 켜세요 (권한 없음)"),
        /** 그 밖의 HTTP 거절 */
        REFUSED("PC 가 요청을 거절했어요"),
        /** 답이 GameStream 꼴이 아님 */
        BAD_REPLY("PC 의 답을 읽지 못했어요 (그 주소에 Apollo·Sunshine 이 도는지 보세요)"),
        OTHER("PC 와 주고받지 못했어요. 자세한 것은 Claude 에게 '앱 로그 봐 줘' 라고 하세요");

        public final String text;

        Reason(String text) { this.text = text; }
    }

    private StreamFailure() { }

    /** 사용자에게 보일 한 줄 */
    public static String text(Throwable e) {
        Reason r = reason(e);
        if (r == Reason.REFUSED) {
            HostHttpResponseException h = http(e);
            if (h != null) return http(h.getErrorCode());
        }
        return r.text;
    }

    /** PC 가 HTTP 코드로 거절했을 때의 한 줄 (상류가 PC 의 글을 붙여 주지만 영어라 보이지 않는다) */
    public static String http(int code) {
        if (code == 401) return Reason.UNPAIRED.text;
        if (code == 403) return Reason.FORBIDDEN.text;
        return Reason.REFUSED.text + " (코드 " + code + ")";
    }

    /** 감싼 예외까지 내려가며 처음 알아본 까닭. 모르면 OTHER. 사슬·일반 표(망·인증서)는 {@link FailureText#walk} 와 한 벌 (#288) */
    public static Reason reason(Throwable e) {
        Reason r = FailureText.walk(e, StreamFailure::own, StreamFailure::general);
        return r != null ? r : Reason.OTHER;
    }

    /** 문라이트만 아는 것: PC 의 HTTP 거절, 주소 꼴, GameStream 답의 꼴. 예외 하나만 보고, 모르면 null (글은 분류에만 쓴다) */
    private static Reason own(Throwable t) {
        if (t instanceof HostHttpResponseException) {
            int code = ((HostHttpResponseException) t).getErrorCode();
            // 상류는 저장한 인증서와 PC 의 인증서가 다를 때도 401 을 만든다 (NvHTTP "Server certificate mismatch")
            String m = ((HostHttpResponseException) t).getErrorMessage();
            if (code == 401 && m != null && m.toLowerCase(Locale.ROOT).contains("certificate")) return Reason.CERTIFICATE;
            return code == 401 ? Reason.UNPAIRED : code == 403 ? Reason.FORBIDDEN : Reason.REFUSED;
        }
        // okhttp 가 host 로 받지 않는 주소 (상류 NvHTTP 는 이것을 IOException 으로 감싼다)
        if (t instanceof IllegalArgumentException && String.valueOf(t.getMessage()).toLowerCase(Locale.ROOT).contains("host")) return Reason.ADDRESS;
        if (t.getClass().getName().endsWith("XmlPullParserException")) return Reason.BAD_REPLY;
        if (t instanceof InterruptedIOException) return Reason.TIMEOUT;   // SocketTimeoutException 말고 읽기·호출 시간 제한도
        return null;
    }

    /** 일반 까닭을 PC 쪽 말로. 문라이트에서 뜻이 없는 것(저장 공간·파일 등)은 null: 더 안쪽을 보고, 끝까지 모르면 OTHER */
    private static Reason general(FailureText.Reason g) {
        switch (g) {
            case NO_HOST: return Reason.NOT_FOUND;
            case NO_RESPONSE: return Reason.NO_RESPONSE;
            case TIMEOUT: return Reason.TIMEOUT;
            case SECURE: return Reason.CERTIFICATE;
            default: return null;
        }
    }

    private static HostHttpResponseException http(Throwable e) {
        return FailureText.walk(e, t -> t instanceof HostHttpResponseException ? (HostHttpResponseException) t : null, g -> null);
    }
}
