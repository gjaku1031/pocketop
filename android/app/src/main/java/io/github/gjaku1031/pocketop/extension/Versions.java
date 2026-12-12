package io.github.gjaku1031.pocketop.extension;

import java.math.BigInteger;

/** 판 번호 {@code X.Y.Z} 견주기와 판 범위 (규격 3.4 의 여섯 꼴). 글은 스키마의 꼴을 통과한 것이다. 뜻은 examples/ranges.json 으로 시험한다 */
final class Versions {
    private Versions() { }

    private static BigInteger[] parse(String v) {
        String[] p = v.split("\\.");
        return new BigInteger[] {new BigInteger(p[0]), new BigInteger(p[1]), new BigInteger(p[2])};
    }

    private static int compare(BigInteger[] a, BigInteger[] b) {
        for (int i = 0; i < 3; i++) {
            int c = a[i].compareTo(b[i]);
            if (c != 0) return c;
        }
        return 0;
    }

    static int compare(String a, String b) { return compare(parse(a), parse(b)); }

    static boolean satisfies(String version, String range) {
        if (range.equals("*")) return true;
        BigInteger[] v = parse(version);
        if (range.startsWith(">=")) {
            String[] ends = range.substring(2).split(" <");
            return compare(v, parse(ends[0])) >= 0 && (ends.length == 1 || compare(v, parse(ends[1])) < 0);
        }
        char kind = range.charAt(0);
        if (kind != '^' && kind != '~') return compare(v, parse(range)) == 0;
        BigInteger[] low = parse(range.substring(1));
        BigInteger one = BigInteger.ONE, zero = BigInteger.ZERO;
        BigInteger[] high;
        if (kind == '~' || low[0].signum() == 0 && low[1].signum() > 0) high = new BigInteger[] {low[0], low[1].add(one), zero};
        else if (low[0].signum() > 0) high = new BigInteger[] {low[0].add(one), zero, zero};
        else high = new BigInteger[] {zero, zero, low[2].add(one)};
        return compare(v, low) >= 0 && compare(v, high) < 0;
    }
}
