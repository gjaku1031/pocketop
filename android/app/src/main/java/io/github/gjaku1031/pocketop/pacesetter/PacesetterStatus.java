package io.github.gjaku1031.pocketop.pacesetter;

/**
 * 기준 화면 상태 (#242). sub = 짧은 상태 이름, message = 안내 한두 줄. MCP(기준 화면 도구·상태)가 보이고, 모니터가 아니면 폰 머리줄이 할 일을 알린다
 * (기준 화면 타일은 #303 에서 없앴다, ADR-0026).
 */
public enum PacesetterStatus {
    OFF("꺼짐", "모니터를 꽂아도 기준 화면을 바꾸지 않아요. 켜면 안드로이드가 박자를 맞추는 화면(기준 화면)을 폰에서 모니터로 바꿔 모니터 쪽 지연·끊김을 줄여요."),
    NO_GUEST("우분투 없음", "우분투(게스트)를 설치한 뒤에 쓸 수 있어요. 게스트의 adb 로 이 폰의 무선 디버깅에 붙어 바꿔요."),
    NOT_PAIRED("페어링 필요", "Pocketop 이 이 폰의 무선 디버깅에 한 번 페어링해야 해요. 그 뒤로는 모니터를 꽂을 때마다 기준 화면을 모니터로 바꿔요."),
    INSTALLING("adb 설치 중", "우분투에 adb 를 설치하고 있어요 (한 번만)."),
    PAIRING("코드 기다림", "개발자 옵션 > 무선 디버깅 > '페어링 코드로 기기 페어링' 을 연 채로, 알림을 내려 Pocketop 알림의 '코드 입력' 에 6자리 코드를 넣어 주세요."),
    PAIRED("페어링됨", "페어링했어요. 모니터가 꽂혀 있으면 바로 걸어요."),
    WIRELESS_OFF("무선 디버깅 꺼짐", "개발자 옵션 > 무선 디버깅을 켜 주세요 (폰을 다시 켜면 꺼져요). 켜면 바로 다시 걸어요."),
    NO_PORT("포트 못 찾음", "무선 디버깅 포트를 찾지 못했어요. 와이파이에 붙어 있는지, 무선 디버깅이 켜져 있는지 봐 주세요."),
    NO_MONITOR("모니터 없음", "모니터를 꽂으면 기준 화면을 모니터로 바꿔요."),
    WORKING("거는 중", "기준 화면을 모니터로 바꾸는 중이에요."),
    APPLIED("모니터", "기준 화면이 모니터예요. 모니터를 뽑으면 저절로 폰으로 돌아가요."),
    IGNORED("폰 (무시됨)", "명령은 받았는데 SurfaceFlinger 가 그대로 폰을 기준으로 해요."),
    FAILED("실패", "기준 화면을 바꾸지 못했어요.");

    public final String sub, message;

    /**
     * 모니터가 꽂혀 있는데 기준 화면이 모니터가 아님 (#276, 폰 머리줄이 알린다). 꺼 둔 것(OFF)·거는 중도 든다 —
     * 그동안은 정말 폰 박자라 문라이트 페이서(#217)·모니터 쪽 지연이 기준 화면=모니터를 전제로 한 값과 어긋난다.
     * 모니터가 없으면 기준 화면은 늘 폰이라 경고할 것이 없다.
     */
    public boolean missesMonitor(boolean monitor) { return monitor && this != APPLIED; }

    PacesetterStatus(String sub, String message) {
        this.sub = sub;
        this.message = message;
    }
}
