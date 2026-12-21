package io.github.gjaku1031.pocketop.media;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.ShownText;

import java.util.EnumMap;
import java.util.Map;

/**
 * 막힘 까닭 (용어집): 장치(마이크·카메라) 하나가 막힌 까닭들의 주인. 까닭은 그것을 아는 자리({@link Source})마다 따로 켜고 끈다:
 * 한 자리가 풀려도 다른 자리의 까닭은 남는다 (예전엔 글 한 칸에 마지막으로 쓴 것이 이겨, 권한 없음 + 통화 중에서 하나가 풀리면 남은 것도 사라졌다).
 * 머리줄에 보일 것은 하나: 사용자가 고쳐야 하는 것부터 ({@link Grade}), 같은 등급이면 먼저 켜진 것.
 * {@link MediaInUse} 가 장치마다 하나씩 쥐고 결과(보일 글의 번호)만 Snapshot 에 낸다. 안드로이드 클래스를 쓰지 않는다 (단위 시험). 잠금은 부르는 쪽(MediaInUse).
 */
public final class BlockReasons {
    /** 까닭의 등급: 앞일수록 사용자가 고칠 것 */
    public enum Grade {
        /** 권한 없음: 사용자가 허용해야 한다 */
        PERMISSION,
        /** 장치 없음(마이크 소스 없음·카메라를 찾지 못함)·열지 못함(정책·오류·끊김·찍기 세션 실패·YUV 크기 없음) */
        DEVICE,
        /** 다른 앱이 씀·통화 중: 끝나면 저절로 풀린다 */
        BUSY
    }

    /** 까닭을 아는 자리. 자리마다 까닭 하나 (같은 자리가 다시 켜면 글·등급을 바꾼다) */
    public enum Source {
        /** 마이크 권한 없음 ({@code Mic}) */
        MIC_PERMISSION(MediaInUse.Kind.MIC),
        /** 게스트 pulse 에 'Pocketop 마이크' 소스가 없음 ({@code Mic}) */
        MIC_SOURCE(MediaInUse.Kind.MIC),
        /** 녹음이 막힘: 통화 중·다른 앱이 마이크를 씀 ({@code MicIn}) */
        MIC_RECORD(MediaInUse.Kind.MIC),
        /** 권한이 없어 게스트의 켜기를 거절함 ({@code CameraFeed}) */
        CAMERA_DENIED(MediaInUse.Kind.CAMERA),
        /** 찍는 쪽이 막힘: 권한·찾지 못함·열지 못함·다른 앱 ({@code CameraSession}) */
        CAMERA_SESSION(MediaInUse.Kind.CAMERA);

        public final MediaInUse.Kind kind;
        Source(MediaInUse.Kind kind) { this.kind = kind; }
    }

    /**
     * 권한 없음 글: 할 일까지 ('마이크 권한 없음 — 설정에서 허용'). 따로 뜨던 권한 잠깐 알림은 없앴다
     *
     * @param k 카메라 또는 마이크
     * @return 권한 없음 글 (보일 때마다 꺼낸다)
     */
    public static ShownText permission(MediaInUse.Kind k) {
        return ShownText.of(k == MediaInUse.Kind.CAMERA ? R.string.block_camera_permission : R.string.block_mic_permission);
    }

    private static final class On {
        final Grade grade;
        final ShownText text;
        /** 켜진 차례 (같은 등급이면 먼저 켜진 것) */
        final long order;
        On(Grade grade, ShownText text, long order) { this.grade = grade; this.text = text; this.order = order; }
    }

    private final Map<Source, On> on = new EnumMap<>(Source.class);
    private long turnedOn;

    /**
     * 그 자리의 까닭을 켠다 (이미 켜져 있으면 글·등급만 바꾸고 차례는 그대로)
     *
     * @param s    까닭을 켜는 자리
     * @param g    등급 (사용자가 고칠 것이 앞선다)
     * @param text 보일 까닭
     */
    public void set(Source s, Grade g, ShownText text) {
        On was = on.get(s);
        on.put(s, new On(g, text, was != null ? was.order : ++turnedOn));
    }

    /**
     * 그 자리의 까닭을 끈다
     *
     * @param s 까닭을 끄는 자리 (켜져 있지 않아도 된다)
     */
    public void clear(Source s) { on.remove(s); }

    /**
     * 머리줄에 보일 까닭 하나 (없으면 null)
     *
     * @return 등급이 가장 높고 먼저 켜진 까닭, 없으면 null
     */
    public ShownText shown() {
        On best = null;
        for (On o : on.values()) {
            if (best == null || o.grade.ordinal() < best.grade.ordinal()
                    || (o.grade == best.grade && o.order < best.order)) best = o;
        }
        return best == null ? null : best.text;
    }
}
