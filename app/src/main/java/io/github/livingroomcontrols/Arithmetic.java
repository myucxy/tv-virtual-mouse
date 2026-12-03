package io.github.livingroomcontrols;

import java.math.BigDecimal;
import java.math.MathContext;

final class Arithmetic {
    private static final MathContext PRECISION = MathContext.DECIMAL64;
    private final String input;
    private int index;

    private Arithmetic(String input) { this.input = input; }

    static String evaluate(String input) {
        if (input.length() > 256) throw new IllegalArgumentException("算式过长");
        Arithmetic parser = new Arithmetic(input);
        BigDecimal result = parser.sum(0);
        parser.skipSpaces();
        if (parser.index != input.length()) throw new IllegalArgumentException("无法读取算式");
        return result.stripTrailingZeros().toPlainString();
    }

    private BigDecimal sum(int nesting) {
        BigDecimal result = product(nesting);
        for (;;) {
            if (check('+')) result = result.add(product(nesting), PRECISION);
            else if (check('-')) result = result.subtract(product(nesting), PRECISION);
            else return result;
        }
    }

    private BigDecimal product(int nesting) {
        BigDecimal result = operand(nesting);
        for (;;) {
            if (check('*')) result = result.multiply(operand(nesting), PRECISION);
            else if (check('/')) result = result.divide(operand(nesting), PRECISION);
            else if (check('%')) result = result.remainder(operand(nesting), PRECISION);
            else return result;
        }
    }

    private BigDecimal operand(int depth) {
        if (depth > 20) throw new IllegalArgumentException("算式嵌套过深");
        if (check('-')) return operand(depth + 1).negate(PRECISION);
        if (check('+')) return operand(depth + 1);
        if (check('(')) {
            BigDecimal result = sum(depth + 1);
            if (!check(')')) throw new IllegalArgumentException("缺少右括号");
            return result;
        }
        int start = index;
        while (index < input.length() && (Character.isDigit(input.charAt(index)) || input.charAt(index) == '.')) index++;
        if (start == index) throw new IllegalArgumentException("需要数字");
        return new BigDecimal(input.substring(start, index), PRECISION);
    }

    private boolean check(char token) {
        skipSpaces();
        if (index >= input.length() || input.charAt(index) != token) return false;
        index++;
        return true;
    }

    private void skipSpaces() { while (index < input.length() && Character.isWhitespace(input.charAt(index))) index++; }
}
