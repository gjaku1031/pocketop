package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;
import java.util.function.Supplier;

/**
 * 카메라·마이크·소리 명령 (ADR-0070 결정 2·5). 카메라와 마이크의 "켜기" 는 게스트에 폰의 카메라·마이크를 붙이는 스위치다:
 * 폰 화면의 카메라·마이크 페이지에서 장치를 고르는 것과 같은 설정({@link PocketopSettings#CAMERA_FACING}·{@link PocketopSettings#MIC_DEVICE})을
 * 같은 길({@link SettingsCommands.Port#store}·{@link SettingsCommands.Port#applied}, 설정 반영 표)로 바꾼다. 영상과 소리를 꺼내는 명령은 없다.
 * <ul>
 * <li>켜기는 사생활에 닿아 개발자 옵션 + 폰 허용, 끄기는 개발자 옵션, 상태는 늘.</li>
 * <li>{@code settings set}·{@code reset}·{@code reset-all}·가져오기·복원으로 켜는 옆길은 {@link io.github.gjaku1031.pocketop.settings.AskToTurnOn} 한 곳이 막는다.</li>
 * </ul>
 * 소리는 폰 화면 소리 페이지의 출력 장치 고르기와 미디어 음량이다. 데스크톱(KDE) 음량은 미디어 음량을 비추므로 따로 명령이 없다
 * ({@code media.VolumeSync}). 안드로이드 API 를 쓰지 않는다 (MediaCommandsTest).
 */
public final class MediaCommands {
    /** 장치 목록과 소리. 운영은 {@code ScreenFeatures} */
    public interface Port {
        /** @return 게스트 웹캠으로 낼 수 있는 카메라: 줄마다 {열쇠, 이름, 카메라 id}. 맨 끝은 끄기({@code off}, id 는 빈 글) */
        List<String[]> cameras();
        /** @return 카메라를 지금 쓰는 프로그램 한 줄, 쓰지 않으면 null */
        String cameraUser();
        /** @return 게스트 'Pocketop 마이크' 로 낼 수 있는 입력 장치: 줄마다 {열쇠, 이름, 장치 id}. 맨 끝은 무음({@code mute}, id 는 빈 글) */
        List<String[]> mics();
        /** @return 마이크를 지금 쓰는 프로그램 한 줄, 쓰지 않으면 null */
        String micUser();
        /** @return 소리 출력 장치: 줄마다 {열쇠, 이름, 고름 "on"/"off"}. 화면이 없으면 빈 목록 */
        List<String[]> outputs();
        /**
         * 소리 출력 장치를 고른다 (소리 페이지의 줄 누르기).
         * @param key {@link #outputs} 의 열쇠
         * @return 할 수 없는 이유. 됐으면 null
         */
        String useOutput(String key);
        /** @return 미디어 음량 0~100 */
        int volume();
        /**
         * 미디어 음량을 바꾼다.
         *
         * @param percent 미디어 음량 0~100 (소리 페이지의 음량 막대)
         */
        void setVolume(int percent);
        /** @return 미디어 음량이 음소거인가 */
        boolean muted();
        /**
         * 미디어 음량을 음소거하거나 푼다 (데스크톱 음소거가 따라간다).
         *
         * @param mute true 면 음소거, false 면 풂
         */
        void setMuted(boolean mute);
    }

    /** 카메라·마이크를 끈 값 */
    static final String CAMERA_OFF = "off", MIC_OFF = "mute";

    private MediaCommands() { }

    /**
     * 카메라·마이크·소리 명령을 넣는다.
     *
     * @param cs       채울 명령 코어
     * @param port     장치 목록과 소리 (문서를 만들 때는 null)
     * @param settings 설정 저장소: 폰 화면의 고르기와 같은 열쇠를 같은 길로 쓴다
     */
    public static void add(Commands cs, Port port, SettingsCommands.Port settings) {
        cs.add(Command.of("camera_status", Texts.get(R.string.cmd_camera_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_camera_status_desc))
                .body(call -> Reply.ok(state(port.cameras(), now(settings, PocketopSettings.CAMERA_FACING, "front"), port.cameraUser()))));
        cs.add(Command.of("camera_on", Texts.get(R.string.cmd_camera_on_title))
                .desc(Texts.get(R.string.cmd_camera_on_desc))
                .optStr("camera", Texts.get(R.string.cmd_camera_arg))
                .dangerous()
                .warn(call -> warning(R.string.cmd_camera_on_warn, call))
                .inTurn()
                .check(call -> find(call, "camera", port::cameras, "front", CAMERA_OFF))
                .body(call -> turnOn(call, settings, PocketopSettings.CAMERA_FACING, port::cameras)));
        cs.add(Command.of("camera_off", Texts.get(R.string.cmd_camera_off_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_camera_off_desc))
                .inTurn()
                .body(call -> choose(settings, PocketopSettings.CAMERA_FACING, CAMERA_OFF, port.cameras())));
        cs.add(Command.of("mic_status", Texts.get(R.string.cmd_mic_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_mic_status_desc))
                .body(call -> Reply.ok(state(port.mics(), now(settings, PocketopSettings.MIC_DEVICE, "builtin"), port.micUser()))));
        cs.add(Command.of("mic_on", Texts.get(R.string.cmd_mic_on_title))
                .desc(Texts.get(R.string.cmd_mic_on_desc))
                .optStr("device", Texts.get(R.string.cmd_mic_arg))
                .dangerous()
                .warn(call -> warning(R.string.cmd_mic_on_warn, call))
                .inTurn()
                .check(call -> find(call, "device", port::mics, "builtin", MIC_OFF))
                .body(call -> turnOn(call, settings, PocketopSettings.MIC_DEVICE, port::mics)));
        cs.add(Command.of("mic_off", Texts.get(R.string.cmd_mic_off_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_mic_off_desc))
                .inTurn()
                .body(call -> choose(settings, PocketopSettings.MIC_DEVICE, MIC_OFF, port.mics())));
        cs.add(Command.of("audio_status", Texts.get(R.string.cmd_audio_status_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_audio_status_desc))
                .body(call -> {
                    StringBuilder sb = new StringBuilder(Texts.get(port.muted() ? R.string.cmd_audio_volume_now_muted : R.string.cmd_audio_volume_now, port.volume()));
                    for (String[] o : port.outputs()) sb.append('\n').append("on".equals(o[2]) ? "* " : "  ").append(o[0]).append(" — ").append(o[1]);
                    return Reply.ok(sb.toString());
                }));
        cs.add(Command.of("audio_use", Texts.get(R.string.cmd_audio_use_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_audio_use_desc))
                .str("target", Texts.get(R.string.cmd_audio_use_arg))
                .body(call -> {
                    String key = call.str("target");
                    for (String[] o : port.outputs()) {
                        if (!o[0].equals(key)) continue;
                        String why = port.useOutput(key);
                        return why != null ? Reply.fail(why) : Reply.ok(Texts.get(R.string.cmd_audio_used, o[1]));
                    }
                    return Reply.fail(Texts.get(R.string.cmd_no_device, key), Exit.USAGE);
                }));
        cs.add(Command.of("audio_volume", Texts.get(R.string.cmd_audio_volume_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_audio_volume_desc))
                .str("level", Texts.get(R.string.cmd_audio_volume_arg))
                .body(call -> {
                    Boolean mute = mute(call.str("level"));
                    if (mute != null) {
                        port.setMuted(mute);
                        return Reply.ok(Texts.get(mute ? R.string.cmd_audio_muted : R.string.cmd_audio_unmuted, port.volume()));
                    }
                    int before = port.volume(), to = level(call.str("level"), before);
                    port.setVolume(to);
                    return Reply.ok(Texts.get(R.string.cmd_audio_volume_done, before, port.volume()));
                }));
    }

    /**
     * 음량 인자가 음소거인지 읽는다.
     * @param text 인자
     * @return mute 면 true, unmute 면 false, 다른 것이면 null ({@link #level} 이 읽는다)
     */
    static Boolean mute(String text) {
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        return t.equals("mute") ? Boolean.TRUE : t.equals("unmute") ? Boolean.FALSE : null;
    }

    /**
     * 음량 인자를 읽는다: 0~100, 또는 up·down (10 씩).
     * @param text 인자
     * @param now  지금 음량
     * @return 넣을 음량 0~100
     */
    static int level(String text, int now) {
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        if (t.equals("up")) return Math.min(100, now + 10);
        if (t.equals("down")) return Math.max(0, now - 10);
        if (t.endsWith("%")) t = t.substring(0, t.length() - 1);
        if (t.matches("\\d{1,3}") && Integer.parseInt(t) <= 100) return Integer.parseInt(t);
        throw new Call.BadArgs(Texts.get(R.string.cmd_audio_volume_bad, text));
    }

    /**
     * 켤 장치를 지금 목록에서 찾아 부름에 적어 둔다. 이름은 허용 창에 보이고 뒤에 다시 견주므로 폰의 언어로 읽는다.
     *
     * @return 없는 장치면 그 까닭, 찾았으면 null
     */
    private static String find(Call call, String param, Supplier<List<String[]>> list, String def, String off) {
        List<String[]> now = Texts.onPhone(list::get);
        String key = pick(now, call.str(param), def, off);
        for (String[] e : now) {
            if (!e[0].equals(key)) continue;
            call.keep(e);
            return null;
        }
        return Texts.get(R.string.cmd_no_device, call.str(param).isEmpty() ? def : call.str(param));
    }

    /** 허용 창의 글: 켤 장치의 이름과 열쇠. 블루투스 장치의 이름은 남이 짓는 글이라 인자처럼 다듬는다 */
    private static String warning(int text, Call call) {
        String[] e = (String[]) call.kept();
        return Texts.get(text, Commands.shown(e[1]), Commands.shown(e[0]));
    }

    /** 허용한 바로 그 장치가 지금도 있으면 켠다. 기다리는 동안 빠졌거나 같은 열쇠의 다른 장치가 되었으면 아무것도 바꾸지 않는다 */
    private static Reply turnOn(Call call, SettingsCommands.Port settings, String key, Supplier<List<String[]>> list) {
        String[] allowed = (String[]) call.kept();
        for (String[] e : Texts.onPhone(list::get))
            if (java.util.Arrays.equals(e, allowed)) return choose(settings, key, allowed[0], list.get());
        return Reply.fail(Texts.get(R.string.cmd_device_changed, allowed[0]));
    }

    /**
     * 켤 장치의 열쇠를 고른다: 비었으면 기본, 목록의 번호(1부터)나 열쇠. 끄는 값은 켜기로 받지 않는다.
     * @param list 장치 목록 ({열쇠, 이름})
     * @param arg  사람이 준 것 (빈 글이면 기본)
     * @param def  기본 열쇠
     * @param off  끄는 열쇠
     * @return 열쇠. 맞는 것이 없으면 null
     */
    static String pick(List<String[]> list, String arg, String def, String off) {
        String a = arg == null ? "" : arg.trim();
        if (a.isEmpty()) return def;
        if (a.equals(off)) return null;
        if (a.matches("\\d{1,3}")) {
            int n = Integer.parseInt(a);
            if (n >= 1 && n <= list.size() && !list.get(n - 1)[0].equals(off)) return list.get(n - 1)[0];
            return null;
        }
        for (String[] e : list) if (e[0].equals(a)) return a;
        return null;
    }

    private static String now(SettingsCommands.Port settings, String key, String def) {
        Object v = settings.stored(key);
        return v == null ? def : String.valueOf(v);
    }

    private static String label(List<String[]> list, String key) {
        for (String[] e : list) if (e[0].equals(key)) return e[1];
        return key;
    }

    /** 고른 장치·쓰는 프로그램과 번호를 붙인 목록 (고른 것에 *) */
    private static String state(List<String[]> list, String chosen, String user) {
        StringBuilder sb = new StringBuilder(Texts.get(R.string.cmd_media_chosen, label(list, chosen), chosen));
        sb.append('\n').append(user == null ? Texts.get(R.string.cmd_media_idle) : Texts.get(R.string.cmd_media_user, user));
        for (int i = 0; i < list.size(); i++)
            sb.append('\n').append(list.get(i)[0].equals(chosen) ? "* " : "  ").append(i + 1).append(". ").append(list.get(i)[1]).append(" [").append(list.get(i)[0]).append(']');
        return sb.toString();
    }

    /** 폰 화면의 고르기와 같이: 저장하고 설정 반영 표에 알린다 (쓰는 중이면 바로 바뀌고 폰 타일 부제도) */
    private static Reply choose(SettingsCommands.Port settings, String key, String value, List<String[]> list) {
        Object before = settings.stored(key);
        settings.store(key, value);
        settings.applied(key);
        String was = before == null ? "" : String.valueOf(before);
        return Reply.ok(Texts.get(R.string.cmd_media_changed, was.isEmpty() ? "—" : label(list, was), label(list, value)));
    }
}
