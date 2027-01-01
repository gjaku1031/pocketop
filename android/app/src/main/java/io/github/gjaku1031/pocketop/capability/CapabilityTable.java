package io.github.gjaku1031.pocketop.capability;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Readings.Found;
import io.github.gjaku1031.pocketop.capability.Verdict.State;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

/** 능력마다의 판정 한 벌. {@link Capabilities} 가 읽은 값({@code Readings})으로 만든다. 안드로이드 API 를 쓰지 않는다 (단위 시험) */
public final class CapabilityTable {
    /** 실기로 확인한 기기 (PRD 13장의 지원 표 '확인됨'). 같은 이름이라도 지역판마다 SoC 가 달라 모델 번호 그대로 견준다 */
    private static final Set<String> CONFIRMED = Set.of("SM-N986N", "SM-S928N");
    /** 영상 하드웨어 해독의 색·멈춤·되돌아가기를 실기로 확인한 기기 (ADR-0085) */
    private static final Set<String> VIDEO_DECODED = Set.of("SM-S928N");

    private final Map<Capability, Verdict> rows = new EnumMap<>(Capability.class);

    private CapabilityTable() { }

    static CapabilityTable of(Readings r) { return of(r, null); }

    /** @param vm 가상 머신을 켤 수 있는지. 우분투가 가상 머신에서 돌지 않는 판이면 null */
    static CapabilityTable of(Readings r, Verdict vm) {
        CapabilityTable t = new CapabilityTable();
        t.put(Capability.MONITOR_PACING, r.sfdo(), R.string.capability_why_sfdo, R.string.capability_why_no_sfdo);
        // HAL 은 퀄컴의 것이라 Adreno 가 아니면 셸에 묻지 않아도 안다
        if (r.hal() == Found.UNKNOWN && r.kgsl() == Found.NO) t.rows.put(Capability.PLUG_HZ, new Verdict(State.NO, R.string.capability_why_not_qualcomm));
        else t.put(Capability.PLUG_HZ, r.hal(), R.string.capability_why_hal, R.string.capability_why_no_hal);
        t.put(Capability.KEY_GRAB, r.metaKey() ? Found.YES : Found.NO, R.string.capability_why_meta_key, R.string.capability_why_no_meta_key);
        t.rows.put(Capability.NO_DEX, r.dex() ? new Verdict(State.MAYBE, R.string.capability_why_dex) : new Verdict(State.YES, R.string.capability_why_no_dex));
        t.put(Capability.GPU, r.kgsl(), R.string.capability_why_adreno, R.string.capability_why_no_adreno);
        t.put(Capability.VIDEO_DECODE, r.videoDecode() ? Found.YES : Found.NO, R.string.capability_why_video_decode, R.string.capability_why_no_video_decode);
        t.put(Capability.WIRELESS_DEBUGGING, r.wifi() ? Found.YES : Found.NO, R.string.capability_why_wireless, R.string.capability_why_no_wifi);
        t.put(Capability.KEYBOARD_LAYOUT, r.layouts() ? Found.YES : Found.NO, R.string.capability_why_layouts, R.string.capability_why_no_layouts);
        // 사람이 폰 설정에서 다시 켤 수 있으니 '안 됨' 이 아니다
        t.rows.put(Capability.LOCAL_NETWORK, r.localNetwork() ? new Verdict(State.YES, R.string.capability_why_local_network)
                : new Verdict(State.MAYBE, R.string.capability_why_no_local_network));
        if (vm != null) {
            // 폰의 드라이버를 게스트가 바로 쓰는 판의 일이다. 가상 머신은 렌더러를 거쳐 어느 폰의 GPU 나 쓴다
            t.rows.remove(Capability.GPU);
            t.put(Capability.VIDEO_DECODE, r.videoDecode() ? Found.YES : Found.NO, R.string.capability_why_video_chip, R.string.capability_why_no_video_chip);
            t.rows.put(Capability.VIRTUAL_MACHINE, vm);
        }
        return t;
    }

    private void put(Capability c, Found f, int yes, int no) {
        rows.put(c, f == Found.YES ? new Verdict(State.YES, yes) : f == Found.NO ? new Verdict(State.NO, no)
                : new Verdict(State.MAYBE, R.string.capability_why_unknown));
    }

    /**
     * 능력 하나의 판정.
     *
     * @param c 볼 능력
     * @return 판정. 표에 없는 능력이면 null
     */
    public Verdict get(Capability c) { return rows.get(c); }

    /**
     * 능력과 판정 전부. 지원 표와 설치 가이드가 이것을 그린다.
     *
     * @return 고칠 수 없는 맵, {@link Capability} 의 차례
     */
    public Map<Capability, Verdict> rows() { return Collections.unmodifiableMap(rows); }

    /**
     * 능력마다 한 줄 "능력: 판정 — 까닭". 보고 로그 맨 위에 들어간다.
     *
     * @return 줄마다 줄바꿈으로 끝나는 글 (앱의 언어)
     */
    public String text() {
        StringBuilder sb = new StringBuilder();
        rows.forEach((c, v) -> sb.append(Texts.get(c.label)).append(": ").append(Texts.get(v.state().label)).append(" — ").append(v.why()).append('\n'));
        return sb.toString();
    }

    static boolean videoDecode(String model) { return model != null && VIDEO_DECODED.contains(model); }

    static boolean confirmed(String model) { return CONFIRMED.contains(model); }

    /** 판정만 한 줄로 (로그): 값이 바뀐 때를 견주기 쉽게 이름으로 */
    @Override public String toString() {
        StringBuilder sb = new StringBuilder();
        rows.forEach((c, v) -> sb.append(sb.length() == 0 ? "" : " ").append(c).append('=').append(v.state()));
        return sb.toString();
    }
}
