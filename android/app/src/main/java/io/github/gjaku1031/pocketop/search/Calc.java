package io.github.gjaku1031.pocketop.search;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * 검색창의 계산 (#160): {@code + - * / ^ %} 와 괄호. 기호는 {@code × ÷ − x} 로 적어도 된다.
 * 값은 십진수로 셈한다: 0.1+0.2 가 0.3 이다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class Calc {
    private static final MathContext MC = MathContext.DECIMAL128;
    /** 보일 유효 숫자. 셈은 이보다 길게 하므로 1/3*3 이 1 로 돌아온다 */
    private static final int SHOWN = 15;
    /** 이보다 크면 답하지 않는다: 9^9^9 하나로 화면이 멈추지 않게 */
    private static final int MAX_LENGTH = 200, MAX_POWER = 1000, MAX_DIGITS = 60, MAX_DEPTH = 50;
    /** 셈하는 동안의 자릿수. 거듭제곱을 겹치면 지수가 int 끝까지 가고, 거기서 넘친 값을 글로 펴면 메모리가 모자라 앱이 죽는다 */
    private static final int MAX_EXPONENT = 10_000;

    private static final class Wrong extends RuntimeException {
        Wrong() { super(null, null, false, false); }
    }

    private final String s;
    private int at, depth;
    /** 연산이 하나라도 있었다: 숫자만 친 것은 계산이 아니다 */
    private boolean worked;
    /** 방금 읽은 항이 {@code 10%} 꼴이다: 더하고 빼면 왼쪽 값의 몫이다 (200+10% = 220) */
    private boolean percent;

    private Calc(String s) { this.s = s; }

    /** 식의 값. 식이 아니거나 답할 수 없으면(0 으로 나눔, 너무 큼) null. 복사할 글이라 자리 구분 쉼표가 없다 */
    public static String of(String typed) {
        String t = typed.strip();
        if (t.isEmpty() || t.length() > MAX_LENGTH) return null;
        Calc c = new Calc(t.replace('×', '*').replace('÷', '/').replace('−', '-').replace('x', '*').replace('X', '*'));
        try {
            BigDecimal v = c.sum();
            c.blank();
            if (c.at != c.s.length() || !c.worked) return null;
            return text(v);
        } catch (Wrong | ArithmeticException | NumberFormatException e) {
            return null;
        }
    }

    private static String text(BigDecimal v) {
        BigDecimal x = v.stripTrailingZeros();
        if (x.signum() == 0) return "0";
        // 정수는 자르지 않는다: 뒷자리가 0 이 된 답은 틀린 답이다
        if (x.scale() > 0) x = x.round(new MathContext(Math.max(SHOWN, x.precision() - x.scale()), RoundingMode.HALF_EVEN)).stripTrailingZeros();
        return x.precision() - x.scale() > MAX_DIGITS || x.scale() > MAX_DIGITS ? null : x.toPlainString();
    }

    private BigDecimal sum() {
        BigDecimal v = product();
        for (;;) {
            char op = take('+', '-');
            if (op == 0) return v;
            BigDecimal r = product();
            if (percent) r = v.multiply(r, MC);
            percent = false;
            v = op == '+' ? v.add(r, MC) : v.subtract(r, MC);
        }
    }

    private BigDecimal product() {
        BigDecimal v = signed();
        for (;;) {
            char op = take('*', '/');
            if (op == 0) return v;
            BigDecimal r = signed();
            percent = false;
            v = fit(op == '*' ? v.multiply(r, MC) : v.divide(r, MC));
        }
    }

    /** 부호는 거듭제곱보다 늦게 붙는다: -2^2 = -4 */
    private BigDecimal signed() {
        if (++depth > MAX_DEPTH) throw new Wrong();
        blank();
        BigDecimal v;
        if (at < s.length() && (s.charAt(at) == '-' || s.charAt(at) == '+')) {
            boolean minus = s.charAt(at++) == '-';
            v = signed();
            if (minus) v = v.negate();
        } else v = power();
        depth--;
        return v;
    }

    private BigDecimal power() {
        BigDecimal v = value();
        if (take('^', '^') == 0) return v;
        BigDecimal r = signed();   // 오른쪽부터: 2^3^2 = 2^9
        percent = false;
        if (r.abs().compareTo(BigDecimal.valueOf(MAX_POWER)) > 0) throw new Wrong();
        if (r.stripTrailingZeros().scale() <= 0) {
            int n = r.intValueExact();
            return fit(n >= 0 ? v.pow(n, MC) : BigDecimal.ONE.divide(v.pow(-n, MC), MC));
        }
        // 정수가 아닌 거듭제곱은 double 로. 이때 믿을 수 있는 자리까지만 남긴다
        return new BigDecimal(Math.pow(v.doubleValue(), r.doubleValue())).round(new MathContext(14));
    }

    private static BigDecimal fit(BigDecimal v) {
        if (v.signum() == 0) return BigDecimal.ZERO;
        if (Math.abs((long) v.precision() - v.scale()) > MAX_EXPONENT) throw new Wrong();
        return v;
    }

    private BigDecimal value() {
        blank();
        BigDecimal v;
        if (at < s.length() && s.charAt(at) == '(') {
            at++;
            if (++depth > MAX_DEPTH) throw new Wrong();
            v = sum();
            depth--;
            if (take(')', ')') == 0) throw new Wrong();
            percent = false;
        } else v = number();
        if (take('%', '%') != 0) {
            v = v.movePointLeft(2);
            percent = true;
        } else percent = false;
        return v;
    }

    /** 자리 구분 쉼표(1,234)는 세 자리씩일 때만 읽는다 */
    private BigDecimal number() {
        int from = at;
        while (at < s.length() && (digit(s.charAt(at)) || s.charAt(at) == '.' || s.charAt(at) == ',')) at++;
        String n = s.substring(from, at);
        if (!n.matches("(\\d+|\\d{1,3}(,\\d{3})+)(\\.\\d*)?|\\.\\d+")) throw new Wrong();
        return new BigDecimal(n.replace(",", ""));
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private void blank() { while (at < s.length() && s.charAt(at) == ' ') at++; }

    /** 다음 기호가 a 나 b 면 먹고 그 기호, 아니면 0 */
    private char take(char a, char b) {
        blank();
        if (at >= s.length() || s.charAt(at) != a && s.charAt(at) != b) return 0;
        if (a != ')') worked = true;
        return s.charAt(at++);
    }
}
