package io.github.gjaku1031.pocketop.catalog;

import java.util.regex.Pattern;

/** 확장의 판 X.Y.Z (규격 3.1). 꼬리는 없다. 수는 얼마든지 길 수 있어 정수로 바꾸지 않고 견준다 */
public final class ExtVersion implements Comparable<ExtVersion> {
    private static final Pattern FORM = Pattern.compile("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)");
    private final String text;

    private ExtVersion(String text) { this.text = text; }

    /** @return 꼴이 아니면 null */
    public static ExtVersion of(String text) {
        return text != null && text.length() <= 32 && FORM.matcher(text).matches() ? new ExtVersion(text) : null;
    }

    @Override public int compareTo(ExtVersion o) {
        String[] a = text.split("\\."), b = o.text.split("\\.");
        for (int i = 0; i < 3; i++) {
            // 앞에 0 이 붙지 않으므로 긴 쪽이 크고, 길이가 같으면 글자 차례가 수의 차례다
            int c = a[i].length() != b[i].length() ? Integer.compare(a[i].length(), b[i].length()) : a[i].compareTo(b[i]);
            if (c != 0) return c;
        }
        return 0;
    }

    @Override public boolean equals(Object o) { return o instanceof ExtVersion && ((ExtVersion) o).text.equals(text); }
    @Override public int hashCode() { return text.hashCode(); }
    @Override public String toString() { return text; }
}
