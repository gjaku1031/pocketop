package io.github.gjaku1031.pocketop.capability;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 이 폰의 영상 칩이 푸는 코덱. 폰의 이름이 아니라 안드로이드에 묻는다: 가상 머신의 우분투는 드라이버의 버릇을 앱이 가려 주므로 확인한 폰의 목록이 없다.
 * 어느 프로세스에서나 부른다. 처음 한 번만 묻는다
 */
public final class VideoChip {
    /** 우분투에 말하는 이름(vm/session/video)과 안드로이드의 이름 */
    private static final String[][] NAMES = {{"h264", "video/avc"}, {"hevc", "video/hevc"}, {"vp9", "video/x-vnd.on2.vp9"}, {"av1", "video/av01"}};

    /**
     * 안드로이드가 말하는 해독기 하나.
     *
     * @param name     해독기의 이름
     * @param hardware 영상 칩의 것이면 true, CPU 로 푸는 것이면 false
     * @param types    푸는 꼴 (안드로이드의 이름)
     */
    record Decoder(String name, boolean hardware, List<String> types) { }

    private static volatile List<String> codecs;

    private VideoChip() { }

    /**
     * 칩이 푸는 코덱.
     *
     * @return {@code h264 hevc vp9 av1} 가운데 이 차례로. 없거나 안드로이드가 답하지 않으면 빈 목록
     */
    public static List<String> codecs() {
        List<String> known = codecs;
        if (known != null) return known;
        List<Decoder> all = new ArrayList<>();
        try {
            for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos())
                if (!i.isEncoder()) all.add(new Decoder(i.getName(), i.isHardwareAccelerated(), List.of(i.getSupportedTypes())));
        } catch (RuntimeException e) {
            Log.w(Capabilities.TAG, "영상 해독기를 묻지 못함: 다음에 다시 묻는다", e);
            return List.of();
        }
        return codecs = of(all);
    }

    /** 잠긴 영상만 푸는 것({@code .secure})은 세지 않는다 */
    static List<String> of(List<Decoder> all) {
        List<String> found = new ArrayList<>();
        for (String[] n : NAMES)
            for (Decoder d : all)
                if (d.hardware() && !d.name().endsWith(".secure") && d.types().stream().anyMatch(n[1]::equalsIgnoreCase)) {
                    found.add(n[0]);
                    break;
                }
        return List.copyOf(found);
    }
}
