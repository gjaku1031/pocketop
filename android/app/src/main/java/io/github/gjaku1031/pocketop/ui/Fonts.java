package io.github.gjaku1031.pocketop.ui;

import android.content.res.AssetManager;
import android.graphics.Typeface;
import android.graphics.fonts.Font;
import android.graphics.fonts.FontFamily;
import android.util.Log;

import java.io.File;

/**
 * 앱에 내장한 글꼴(assets/fonts/)을 읽는 한 곳: 터미널(OpenMono Nerd + 대체 글꼴)과 화면 틀(Pretendard).
 * Theme 이 클래스 로드 때 글꼴을 읽으므로 PocketopApp.onCreate 에서 Theme 보다 먼저 init 한다 (#56).
 */
public final class Fonts {
    private static final String TAG = "Fonts";
    private static final String DIR = "fonts/";
    private static final String TERM_PREFIX = "OpenMonoNerd-", UI_PREFIX = "Pretendard-";
    /**
     * 터미널 주 글꼴 뒤에 차례로 붙는 기호 글꼴. 그다음 한글 글꼴({@link Hangul}), 그다음 시스템(이모지 등).
     * Claude Code 기호(⏵ ⏺ ⎿ ✻ 등)는 폰 기본 폰트에 없거나 컬러 이모지뿐이라 기호 폰트를 먼저 두고,
     * 한글은 앱에 든 Pretendard 로 그린다 (폰 글꼴 설정과 무관하게 같은 모양, #222). 2칸에 맞추는 것은 GhosttyView.
     */
    private static final String[] TERM_SYMBOLS = {"NotoSansSymbols2-Regular.ttf", "NotoSansSymbols-Regular.ttf"};

    /** 터미널 한글 글꼴 (#222). SYSTEM 은 대체 글꼴을 두지 않고 폰 시스템 글꼴로 */
    public enum Hangul {
        D2CODING("D2Coding-Regular.ttf"), PRETENDARD("Pretendard-Regular.otf"), SYSTEM(null);
        final String file;
        Hangul(String file) { this.file = file; }

        /** 이름(대소문자 무시)으로. 모르면 null */
        public static Hangul of(String name) {
            for (Hangul h : values()) if (h.name().equalsIgnoreCase(name)) return h;
            return null;
        }
    }

    /** 기본 Pretendard (#222, 사용자가 모니터 캡처 비교로 고름): D2Coding 보다 획이 둥글어 맥 Apple SD Gothic Neo 에 가깝다 */
    private static volatile Hangul hangul = Hangul.PRETENDARD;

    public static Hangul hangul() { return hangul; }

    /** 다음에 만드는 터미널 Typeface 부터 이 한글 글꼴 */
    public static void setHangul(Hangul h) { hangul = h; }

    /** 터미널 글꼴 스타일 (OpenMonoNerd-{file}.ttf) */
    public enum TermStyle {
        REGULAR("Regular"), BOLD("Bold"), ITALIC("Italic"), BOLD_ITALIC("BoldItalic");
        final String file;
        TermStyle(String file) { this.file = file; }
    }

    /** 화면 틀 글꼴 굵기 (Pretendard-{file}.otf) */
    public enum UiWeight {
        REGULAR("Regular"), MEDIUM("Medium"), BOLD("Bold");
        final String file;
        UiWeight(String file) { this.file = file; }
    }

    private static AssetManager assets;

    public static void init(AssetManager a) { assets = a; }

    /** 내장 OpenMono Nerd 한 스타일 + 대체 글꼴. 주 글꼴을 못 읽으면 시스템 고정폭 */
    public static Typeface terminal(TermStyle style) {
        Font.Builder primary = asset(TERM_PREFIX + style.file + ".ttf");
        Typeface t = primary == null ? null : withFallback(primary, TERM_PREFIX + style.file);
        return t != null ? t : Typeface.MONOSPACE;
    }

    private static final java.util.Map<String, Typeface> icons = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 폰 쪽 아이콘 글꼴 (#462): 그 내장 파일({@link FontChoice#iconAsset}, 늘 OpenMono Nerd)을 한 번 읽어 둔다
     * (글꼴 설정을 바꿔도 아이콘 파일은 그대로라 다시 읽을 일이 없다). 못 읽으면 시스템 고정폭 (다음에 다시 읽어 본다)
     */
    public static Typeface icons(String asset) {
        Typeface t = icons.get(asset);
        if (t != null) return t;
        t = terminalAsset(asset);
        if (t == null) return Typeface.MONOSPACE;
        icons.put(asset, t);
        return t;
    }

    /** 내장 글꼴 파일 하나(assets/fonts/)를 주 글꼴로 + 대체 글꼴 (#229 글꼴 설정). 못 읽으면 null */
    public static Typeface terminalAsset(String file) {
        Font.Builder primary = asset(file);
        return primary == null ? null : withFallback(primary, file);
    }

    /** 사용자 글꼴 파일 + 대체 글꼴. 없거나 못 읽으면 null (내장 글꼴을 쓰라는 뜻) */
    public static Typeface userTerminal(File f) {
        return f.canRead() ? withFallback(new Font.Builder(f), f.getPath()) : null;
    }

    /** 폰 화면의 글꼴 이름 (#43, 규격 3.7) */
    private static volatile String pocketop = "default";

    /** 다음에 세우는 폰 화면부터 이 글꼴. 모르는 이름이면 처음 글꼴 */
    public static void setPocketop(String name) { pocketop = name; }

    /** 폰 화면의 글꼴: "mono" 는 내장 고정폭, 그 밖은 폰의 글꼴 */
    public static Typeface pocketop(boolean bold) {
        if (pocketop.equals("mono")) return terminal(bold ? TermStyle.BOLD : TermStyle.REGULAR);
        return bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
    }

    /** 폰 화면의 글 하나에 글꼴을. 처음 글꼴의 보통 글은 건드리지 않는다: 안드로이드 화면 테마가 준 글꼴 그대로 */
    public static void pocketop(android.widget.TextView t, boolean bold) { if (bold || pocketop.equals("mono")) t.setTypeface(pocketop(bold)); }

    /** Pretendard 한 굵기. 못 읽으면 fallback (시스템 글꼴) */
    static Typeface ui(UiWeight weight, Typeface fallback) {
        if (!ready(UI_PREFIX + weight.file)) return fallback;
        try {
            return Typeface.createFromAsset(assets, DIR + UI_PREFIX + weight.file + ".otf");
        } catch (RuntimeException e) {
            Log.w(TAG, UI_PREFIX + weight.file + " 실패, 시스템 글꼴", e);
            return fallback;
        }
    }

    private static boolean ready(String what) {
        if (assets == null) Log.w(TAG, "init 전에 " + what + " 을 읽으려 함, 시스템 글꼴");
        return assets != null;
    }

    private static Font.Builder asset(String name) {
        return ready(name) ? new Font.Builder(assets, DIR + name) : null;
    }

    /** 주 글꼴 → 기호 글꼴 → 한글 글꼴 → 시스템. 대체 글꼴 하나가 실패하면 그것만 건너뛴다. 주 글꼴이 실패하면 null */
    private static Typeface withFallback(Font.Builder primary, String name) {
        Typeface.CustomFallbackBuilder b;
        try {
            b = new Typeface.CustomFallbackBuilder(new FontFamily.Builder(primary.build()).build());
        } catch (Exception e) {
            Log.w(TAG, name + " 실패", e);
            return null;
        }
        java.util.List<String> fallbacks = new java.util.ArrayList<>(java.util.Arrays.asList(TERM_SYMBOLS));
        if (hangul.file != null) fallbacks.add(hangul.file);
        for (String fb : fallbacks) {
            Font.Builder f = asset(fb);
            if (f == null) continue;
            try {
                b.addCustomFallback(new FontFamily.Builder(f.build()).build());
            } catch (Exception e) {
                Log.w(TAG, "대체 글꼴 " + fb + " 건너뜀", e);
            }
        }
        return b.setSystemFallback("sans-serif").build();
    }

    private Fonts() { }
}
