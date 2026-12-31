package io.github.gjaku1031.pocketop.text;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.R;

import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * 단위 시험의 글 (#10): 안드로이드 리소스 대신 res 의 strings.xml 을 바로 읽는다. 모든 시험에 저절로 붙고 (junit-platform.properties)
 * 시험마다 한국어로 되돌린다. 영어를 보는 시험은 {@code TestTexts.use("en")} 으로 시작한다. 터미널 글({@link Texts#inTerminal})은 늘 영어 벌이다.
 */
public final class TestTexts implements BeforeAllCallback, BeforeEachCallback {
    private static final Map<String, Map<String, String>> LOADED = new HashMap<>();
    private static final Map<Integer, String> NAMES = names();

    @Override public void beforeAll(ExtensionContext c) { use("ko"); }

    @Override public void beforeEach(ExtensionContext c) { use("ko"); }

    /** @param language "ko"·"en" */
    public static void use(String language) {
        Texts.use(source(language));
        Texts.useTerminal(source("en"));   // 터미널 글은 늘 영어 (Texts.inTerminal)
    }

    private static Texts.Source source(String language) {
        Map<String, String> all = all(language);
        return (id, args) -> {
            String name = NAMES.get(id), s = name == null ? null : all.get(name);
            if (s == null) throw new IllegalArgumentException("글이 없음: " + language + " " + name + " (" + id + ")");
            return args.length == 0 ? s : String.format(Locale.forLanguageTag(language), s, args);
        };
    }

    /** 그 언어의 이름 → 글 */
    static synchronized Map<String, String> all(String language) {
        return LOADED.computeIfAbsent(language, l -> {
            String values = "/res/" + (l.equals("en") ? "values" : "values-" + l);
            Map<String, String> out = read(new File("src/main" + values + "/strings.xml"));
            // 한 판에만 있는 글은 카드마다 파일 하나다: src/avf/res/values*/strings_*.xml
            File[] own = new File("src/" + BuildConfig.FLAVOR + values).listFiles((d, name) -> name.startsWith("strings"));
            if (own != null) for (File f : own) out.putAll(read(f));
            return out;
        });
    }

    private static Map<String, String> read(File f) {
        try {
            NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("string");
            Map<String, String> out = new LinkedHashMap<>();
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                out.put(e.getAttribute("name"), unescape(e.getTextContent()));
            }
            return out;
        } catch (Exception e) {
            throw new IllegalStateException(f.getAbsolutePath() + " 를 읽지 못함", e);
        }
    }

    /** aapt 가 하는 만큼만: 따옴표 밖의 빈칸을 하나로 줄이고(양끝은 지운다) 역슬래시를 푼다. 따옴표 안은 그대로 */
    static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        boolean quoted = false, space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!quoted && Character.isWhitespace(c)) { space = true; continue; }
            if (space && b.length() > 0) b.append(' ');
            space = false;
            if (c == '"') { quoted = !quoted; continue; }
            if (c != '\\') { b.append(c); continue; }
            char n = s.charAt(++i);
            if (n == 'u') { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
            else b.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
        }
        return b.toString();
    }

    private static Map<Integer, String> names() {
        Map<Integer, String> out = new HashMap<>();
        try {
            for (Field f : R.string.class.getFields()) {
                String before = out.put(f.getInt(null), f.getName());
                if (before != null) throw new IllegalStateException("번호가 같은 글: " + before + " · " + f.getName());
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
        return out;
    }
}
