package io.github.gjaku1031.pocketop.settings;

import android.content.Context;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 설정 반영 표 (용어집): 설정 키마다 값이 바뀌면 할 일을 한 표로. 설정을 바꾸는 길(명령 {@code pocketop settings …}, 폰 화면 타일,
 * 디버그 {@code mic use}·{@code camera use})은 값을 저장한 뒤 모두 {@link #changed} 를 부른다.
 * 프로세스에 하나 ({@link #of}). 메인 스레드에서 부른다.
 */
public final class SettingEffects {
    /** 화면 없이 하는 일이 닿는 곳 (진짜는 PocketopApp: 서비스·기준 화면·경주·마이크·카메라). 각자 저장된 값을 읽는다 */
    public interface Apps {
        /** 화면 꺼져도 세션 유지가 바뀌었다 ({@link PocketopSettings#KEEP_AWAKE}): 저장된 값을 읽어 반영한다 */
        void keepAwake();
        /** 기준 화면 걸기가 바뀌었다 ({@link PocketopSettings#PACESETTER}): 저장된 값을 읽어 반영한다 */
        void pacesetter();
        /** 모니터 주사율이 바뀌었다 ({@link PocketopSettings#MONITOR_HZ}): 저장된 값을 읽어 반영한다 */
        void monitorHz();
        /** 게스트로 낼 마이크가 바뀌었다 ({@link PocketopSettings#MIC_DEVICE}): 저장된 값을 읽어 반영한다 */
        void mic();
        /** 게스트로 낼 카메라나 영상 방향이 바뀌었다 ({@link PocketopSettings#CAMERA_FACING}·{@link PocketopSettings#CAMERA_ORIENTATION}): 저장된 값을 읽어 반영한다 */
        void camera();
        /** 앱 언어가 바뀌었다 ({@link PocketopSettings#LANGUAGE}): 저장된 값을 읽어 반영한다 */
        void language();
        /** 개발자 옵션이 바뀌었다 ({@link PocketopSettings#DEVELOPER}): 저장된 값을 읽어 반영한다 */
        void developer();
        /** 무선 디버깅 쓰기가 바뀌었다 ({@link PocketopSettings#WIRELESS_USE}): 저장된 값을 읽어 반영한다 */
        void wirelessUse();
        /** 다른 앱을 열어도 모니터로: 입력 상주를 띄우거나 내린다 */
        void shellInput();
        /** 셸 상주가 돌면 무선 디버깅 끄기: 켜면 "끄니 죽음" 표시를 지우고 곧 끌지 본다, 끄면 기다리던 것을 거둔다 */
        void wirelessAutoOff();
        /** 업데이트 채널이 바뀌었다 ({@link PocketopSettings#UPDATE_CHANNEL}): 알던 새 버전을 버리고 새 채널을 확인한다 */
        void updateChannel();
        /** 우분투에서 폰 파일 쓰기가 바뀌었다 ({@link PocketopSettings#PHONE_FILES}): 껐으면 안드로이드의 저장소 권한을 내려놓는다 */
        void phoneFiles();
        /** 영상 하드웨어 해독이 바뀌었다 ({@link PocketopSettings#VIDEO_DECODE}): 부품을 받아 놓거나 지운다 */
        void videoDecode();
        /** 폰 화면 저절로 끄기가 바뀌었다 ({@link PocketopSettings#PHONE_SCREEN_OFF}): 지금부터 센다 */
        void phoneScreenOff();
    }

    /** 화면(PocketopActivity)이 떠 있으면 하는 일. 각자 저장된 값을 읽는다 */
    public interface Screen {
        /** 폰 터미널 글자 크기가 바뀌었다 ({@link PocketopSettings#PHONE_TEXT_SIZE}): 저장된 값을 읽어 반영한다 */
        void phoneTextSize();
        /** 커서 크기가 바뀌었다 ({@link PocketopSettings#CURSOR_SCALE}): 저장된 값을 읽어 반영한다 */
        void cursorScale();
        /** 마우스 빠르기가 바뀌었다 ({@link PocketopSettings#MOUSE_SPEED}): 저장된 값을 읽어 반영한다 */
        void mouseSpeed();
        /** 터미널 글꼴이 바뀌었다 ({@link PocketopSettings#TERM_FONT}): 저장된 값을 읽어 반영한다 */
        void termFont();
        /** 터미널 색 테마가 바뀌었다 ({@link PocketopSettings#TERM_THEME}): 저장된 값을 읽어 반영한다 */
        void look();
        /** 한/영 바꾸기 키가 바뀌었다 ({@link PocketopSettings#HANGUL_TOGGLE}): 저장된 값을 읽어 반영한다 */
        void hangulToggle();
        /** 폰 화면의 배경색이 바뀌었다 ({@link PocketopSettings#PHONE_COLOR}): 저장된 값을 읽어 반영한다 */
        void pocketopLook();
        /** 앱 언어가 바뀌었다 ({@link PocketopSettings#LANGUAGE}): 화면의 글을 다시 쓴다 */
        void language();
    }

    /**
     * 표 한 줄: 화면 없이 할 일(화면이 있어도 늘 한다), 화면이 있으면 더 할 일. 둘 다 없을 수도 있다.
     * 예전엔 '화면이 있을 때'·'없을 때' 두 벌이 따로 같은 일을 적어 어긋났다 (화면이 없을 때 cameraOrientation 이 빠짐)
     */
    private static final class Row {
        final Consumer<Apps> app;
        final Consumer<Screen> screen;
        Row(Consumer<Apps> app, Consumer<Screen> screen) { this.app = app; this.screen = screen; }
    }

    private static final Map<String, Row> TABLE = new LinkedHashMap<>();

    private static void row(String key, Consumer<Apps> app, Consumer<Screen> screen) { TABLE.put(key, new Row(app, screen)); }

    static {
        //  키                                  화면 없이 할 일        화면이 있으면 할 일
        row(PocketopSettings.PHONE_TEXT_SIZE,     null,                  Screen::phoneTextSize);
        row(PocketopSettings.CURSOR_SCALE,        null,                  Screen::cursorScale);
        row(PocketopSettings.MOUSE_SPEED,         null,                  Screen::mouseSpeed);
        row(PocketopSettings.TERM_FONT,           null,                  Screen::termFont);
        row(PocketopSettings.TERM_THEME,          null,                  Screen::look);
        row(PocketopSettings.HANGUL_TOGGLE,       null,                  Screen::hangulToggle);
        row(PocketopSettings.KEEP_AWAKE,          Apps::keepAwake,       null);
        row(PocketopSettings.PACESETTER,          Apps::pacesetter,      null);
        row(PocketopSettings.MONITOR_HZ,          Apps::monitorHz,       null);
        row(PocketopSettings.MIC_DEVICE,          Apps::mic,             null);
        row(PocketopSettings.CAMERA_FACING,       Apps::camera,          null);
        row(PocketopSettings.CAMERA_ORIENTATION,  Apps::camera,          null);
        row(PocketopSettings.PHONE_COLOR,          null,                  Screen::pocketopLook);
        row(PocketopSettings.LANGUAGE,            Apps::language,        Screen::language);
        row(PocketopSettings.DEVELOPER,           Apps::developer,       null);
        row(PocketopSettings.WIRELESS_USE,        Apps::wirelessUse,     null);
        row(PocketopSettings.SHELL_INPUT,         Apps::shellInput,      null);
        row(PocketopSettings.PHONE_FILES,         Apps::phoneFiles,      null);   // 켠 것은 우분투의 프로그램을 띄울 때 읽는다
        row(PocketopSettings.VIDEO_DECODE,        Apps::videoDecode,     null);   // 데스크톱은 다음에 뜰 때 읽는다
        row(PocketopSettings.VIDEO_ENCODE,        null,                  null);   // 데스크톱은 다음에 뜰 때 읽는다
        row(PocketopSettings.WIRELESS_AUTO_OFF,   Apps::wirelessAutoOff, null);
        row(PocketopSettings.UPDATE_CHANNEL,      Apps::updateChannel,   null);
        row(PocketopSettings.PHONE_SCREEN_OFF,    Apps::phoneScreenOff,  null);
        row(PocketopSettings.AUTO_START,          null,                  null);   // 폰을 켤 때·감시 작업이 돌 때 읽는다
        row(PocketopSettings.HOME_TILES,          null,                  null);
        row(PocketopSettings.DESKTOP_PAGE_TILES,  null,                  null);
        row(PocketopSettings.HOME_TILES_WIDE,     null,                  null);
        row(PocketopSettings.DESKTOP_PAGE_TILES_WIDE, null,              null);
        row(PocketopSettings.FAVOURITES,          null,                  null);
        row(PocketopSettings.TILE_ICONS,          null,                  null);
        row(PocketopSettings.SIDE_COLUMN,         null,                  null);
        // 폰 화면(타일 자리·위젯·부제·설정 화면)은 표가 아니라 듣는 쪽({@link #addObserver}, 폰 화면 상태 모으기)이 다시 그린다
    }

    /**
     * 표에 줄이 있는 키 (시험이 설정 키가 모두 표에 있는지 견준다).
     *
     * @return 고칠 수 없는 집합
     */
    public static Set<String> keys() { return Collections.unmodifiableSet(TABLE.keySet()); }

    /**
     * 표를 쥐는 앱. 화면 없이 하는 일({@link Apps})이 서비스·여러 기능에 닿아 앱(조립, {@code PocketopApp})이 만들어 쥔다.
     * 이 패키지는 앱을 모르고 이 인터페이스만 안다 (docs/layers.md 꼴 2)
     */
    public interface Host {
        /** @return 프로세스에 하나인 표. 처음 부를 때 만든다 (메인 스레드) */
        SettingEffects settingEffects();
    }

    /**
     * @param c 아무 Context
     * @return 프로세스에 하나인 표 ({@link Host})
     */
    public static SettingEffects of(Context c) { return ((Host) c.getApplicationContext()).settingEffects(); }

    private final Apps apps;
    /** 떠 있는 화면 (없으면 null) */
    private Screen screen;
    /** 바뀐 키를 듣는 쪽 (폰 화면 상태 모으기, 폰 화면이 보이는 동안만). 부르는 곳은 모두 메인 스레드다 (명령은 onMainRun 으로 넘겨 부른다) */
    private final java.util.List<Consumer<String>> observers = new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * 표를 만든다. 앱({@code PocketopApp})이 하나 만들어 쥔다.
     *
     * @param apps 화면 없이 하는 일이 닿는 곳
     */
    public SettingEffects(Apps apps) { this.apps = apps; }

    /**
     * 화면이 떴다: 그 화면의 할 일을 표에 붙인다. 붙어 있던 화면은 갈아 끼운다.
     *
     * @param s 뜬 화면
     */
    public void attach(Screen s) { screen = s; }

    /**
     * 화면이 내려간다: 그 화면이 붙어 있으면 뗀다 (새 화면이 먼저 붙었으면 그대로).
     *
     * @param s 내려가는 화면
     */
    public void detach(Screen s) { if (screen == s) screen = null; }

    /**
     * 표에 줄이 있는 키가 바뀌면 그 키로 부를 것을 단다 (할 일을 한 뒤).
     *
     * @param o 바뀐 키를 받는다 (메인 스레드)
     */
    public void addObserver(Consumer<String> o) { observers.add(o); }

    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param o 단 것과 같은 객체
     */
    public void removeObserver(Consumer<String> o) { observers.remove(o); }

    /**
     * 저장된 값이 바뀌었다: 화면 없이 할 일을 하고, 화면이 떠 있으면 화면 할 일도, 그 뒤 듣는 쪽에 알린다. 모르는 키면 아무 일 없다.
     * 값을 저장한 뒤에 부른다 (메인 스레드).
     *
     * @param key 바뀐 설정 키
     */
    public void changed(String key) {
        Row r = TABLE.get(key);
        if (r == null) return;
        if (r.app != null) r.app.accept(apps);
        Screen s = screen;
        if (s != null && r.screen != null) r.screen.accept(s);
        for (Consumer<String> o : observers) o.accept(key);
    }
}
