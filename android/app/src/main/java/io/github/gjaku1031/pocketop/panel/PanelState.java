package io.github.gjaku1031.pocketop.panel;

import io.github.gjaku1031.pocketop.door.ShellFile;
import io.github.gjaku1031.pocketop.door.ShellFiles;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;

/**
 * 폰 패널의 상태 한 줄. 지킴이({@link PanelGuard})가 {@value #FILE} 에 적고 표준 출력으로도 낸다. 앱은 파일을 읽고 상주는 출력을 읽는다.
 * 셸 uid 만 쓰는 폴더라 다른 앱이 꾸미지 못한다. 시각은 부팅 뒤 ms 라서 앱의 시계와 바로 견준다.
 *
 * @param what 무엇
 * @param why  까닭 (낱말 하나, 없으면 {@value #NONE})
 * @param at   적은 때 (부팅 뒤 ms)
 */
@NotShown("셸 프로세스와 앱이 주고받는 줄")
public record PanelState(What what, String why, long at) {
    /** 상태 파일 */
    public static final String FILE = ShellFiles.AT + "panel";
    /** 이만큼 새로 적지 않은 '꺼짐' 은 지킴이가 없는 것으로 본다 (박동의 세 배) */
    public static final long STALE_MS = 3 * PanelGuard.BEAT_MS;
    static final String NONE = "-";

    /** 줄의 첫 낱말 */
    public enum What {
        /** 꺼져 있다. 지킴이가 지키는 중 */
        OFF,
        /** 다시 켜는 중 */
        TURNING,
        /** 켜졌다 */
        ON,
        /** 끄지 않았다 (끄기 전의 거절) */
        REFUSED
    }

    /**
     * 적을 글.
     *
     * @return {@code off - 12345} 꼴의 한 줄
     */
    public String line() { return what.name().toLowerCase(java.util.Locale.ROOT) + " " + why + " " + at; }

    /**
     * 상태 파일을 읽는다 (앱과 상주).
     *
     * @return 파일의 글, 없거나 읽지 못하면 null. {@link #parse} 가 푼다
     */
    public static String read() { return ShellFile.read(new File(FILE)); }

    /**
     * 읽은 글을 푼다.
     *
     * @param line 읽은 글 (null 이어도 된다)
     * @return 상태, 꼴이 다르면 null
     */
    public static PanelState parse(String line) {
        if (line == null) return null;
        String[] f = line.trim().split(" ");
        if (f.length != 3) return null;
        for (What w : What.values()) {
            if (!w.name().toLowerCase(java.util.Locale.ROOT).equals(f[0])) continue;
            try { return new PanelState(w, f[1], Long.parseLong(f[2])); } catch (NumberFormatException e) { return null; }
        }
        return null;
    }

    /**
     * 패널이 우리 때문에 꺼져 있을 수 있는지.
     *
     * @return 꺼짐이거나 켜는 중이면 참
     */
    public boolean dark() { return what == What.OFF || what == What.TURNING; }

    /**
     * 지킴이가 살아서 지키는 중인지.
     *
     * @param now 지금 (부팅 뒤 ms)
     * @return 박동이 {@link #STALE_MS} 안이면 참. 앞날의 시각(폰을 다시 켜기 전에 적은 것)은 거짓
     */
    public boolean fresh(long now) { return at <= now && now - at <= STALE_MS; }
}
