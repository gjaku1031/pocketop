package io.github.gjaku1031.pocketop.gui;

/**
 * 컴포지터 박자를 어디서 받을지 (#13, ADR-0019). 디버그 명령 {@code gui "pace ..."} 의 값이고, 같은 글자로 저장한다.
 * 같은 명령의 {@code raw} 는 설정이 아니라 원시 기록을 시작하는 일이다 ({@link Raw}).
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트).
 */
final class PaceSetting {
    /** 폰 박자 (Choreographer) — 기본 */
    static final int OFF = 0;
    /** 모니터 박자, 새 프레임은 박자에만 화면에 올린다 */
    static final int ON = 1;
    /** 모니터 박자, 새 프레임은 커밋 즉시 올린다 (상류의 render-on-commit 그대로) */
    static final int COMMIT = 2;
    /** 박자를 모니터 vsync 에서 옮길 수 있는 한도: 60Hz 한 주기(16.7ms) 안 */
    static final int MAX_OFFSET_US = 16000;
    /** 기본은 commit: 폰 60Hz 실측에서 모니터 기준 끊김이 off 의 절반 (#13, ADR-0019) */
    static final PaceSetting DEFAULT = new PaceSetting(COMMIT, 0);

    /** 네이티브 enum monitor_pace_mode 와 같은 값 */
    final int mode;
    /** 박자를 모니터 vsync 에서 얼마나 뒤(+)·앞(-)에 낼지 (마이크로초) */
    final int offsetUs;

    PaceSetting(int mode, int offsetUs) { this.mode = mode; this.offsetUs = offsetUs; }

    /** "off" | "on [오프셋us]" | "commit [오프셋us]". 모르는 글자·범위 밖 오프셋이면 null */
    static PaceSetting parse(String text) {
        if (text == null) return null;
        String[] a = text.trim().split("\\s+");
        if (a.length > 2) return null;
        int mode;
        switch (a[0]) {
            case "off": mode = OFF; break;
            case "on": mode = ON; break;
            case "commit": mode = COMMIT; break;
            default: return null;
        }
        int offset = 0;
        if (a.length == 2) {
            // 꺼진 박자에 오프셋은 뜻이 없다: 오타로 보고 받지 않는다
            if (mode == OFF) return null;
            try { offset = Integer.parseInt(a[1]); } catch (NumberFormatException e) { return null; }
            if (offset < -MAX_OFFSET_US || offset > MAX_OFFSET_US) return null;
        }
        return new PaceSetting(mode, offset);
    }

    /** 저장한 글자에서. 없거나 깨졌으면 기본(commit) */
    static PaceSetting restore(String stored) {
        PaceSetting p = parse(stored);
        return p == null ? DEFAULT : p;
    }

    /** parse 가 다시 읽을 수 있는 글자 (저장·로그) */
    @Override public String toString() {
        String name = mode == ON ? "on" : mode == COMMIT ? "commit" : "off";
        return mode == OFF || offsetUs == 0 ? name : name + " " + offsetUs;
    }

    /**
     * 원시 기록 명령 {@code gui "pace raw [초] [기다림초]"} (F-24): 박자·fence 사건을 하나하나 파일로 남긴다.
     * 박자 설정이 아니라 한 번 하는 일이라 저장하지 않는다.
     */
    static final class Raw {
        static final int DEFAULT_SECONDS = 30;
        /** 네이티브 PACE_RECORD_MAX_S 와 같은 값 */
        static final int MAX_SECONDS = 120;
        /** 디버그 인텐트(am start)가 모니터의 Surface 를 한 번 내렸다 올린다 (11-29 실측 4~8초): 그 뒤부터 기록한다 */
        static final int DEFAULT_WAIT = 8;
        static final int MAX_WAIT = 60;

        final int seconds;
        final int waitSeconds;

        Raw(int seconds, int waitSeconds) { this.seconds = seconds; this.waitSeconds = waitSeconds; }

        /** 첫 낱말이 raw 인가 (값이 틀려도 원시 기록 명령으로 보고 박자 설정으로 읽지 않는다) */
        static boolean is(String text) {
            return text != null && text.trim().split("\\s+")[0].equals("raw");
        }

        /** "raw" | "raw 초" | "raw 초 기다림초". 숫자가 아니거나 범위(1~120초, 기다림 0~60초) 밖이면 null */
        static Raw parse(String text) {
            if (!is(text)) return null;
            String[] a = text.trim().split("\\s+");
            if (a.length > 3) return null;
            int seconds = DEFAULT_SECONDS, wait = DEFAULT_WAIT;
            try {
                if (a.length >= 2) seconds = Integer.parseInt(a[1]);
                if (a.length == 3) wait = Integer.parseInt(a[2]);
            } catch (NumberFormatException e) { return null; }
            if (seconds < 1 || seconds > MAX_SECONDS || wait < 0 || wait > MAX_WAIT) return null;
            return new Raw(seconds, wait);
        }

        @Override public String toString() { return "raw " + seconds + " " + waitSeconds; }
    }
}
