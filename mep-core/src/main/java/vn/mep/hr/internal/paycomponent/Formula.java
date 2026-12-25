package vn.mep.hr.internal.paycomponent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import vn.mep.platform.kernel.Amounts;

/**
 * Công thức của một khoản lương (ADR 0057): số thập phân, {@code + - * /}, ngoặc, {@code MIN}, {@code MAX}, {@code IF(điều kiện, a, b)} và tên.
 * Ngôn ngữ cố ý hẹp vì công thức do người dùng của tenant viết và chạy ở worker dùng chung: không chuỗi, không vòng lặp, không gọi được gì khác.
 */
public final class Formula {

    /** Độ dài tối đa của một công thức. */
    public static final int MAX_LENGTH = 500;

    /** Mức lồng tối đa của ngoặc, hàm và dấu âm: chặn đệ quy sâu lúc đọc và lúc tính. */
    static final int MAX_DEPTH = 30;

    /** Từ khóa của ngôn ngữ, không dùng làm tên khoản lương. */
    static final Set<String> KEYWORDS = Set.of("MIN", "MAX", "IF");

    /** Số chữ số lẻ giữ ở mọi bước giữa; kết quả cuối mới làm tròn về đồng. */
    private static final int SCALE = 20;

    /** Trần độ lớn ở mọi bước, để tích lồng nhau không phình thành số dài vô hạn. */
    private static final BigDecimal LIMIT = BigDecimal.TEN.pow(24);

    private static final int MAX_INTEGER_DIGITS = 18;
    private static final int MAX_FRACTION_DIGITS = 10;

    private final String source;
    private final Node root;
    private final Set<String> names;

    private Formula(String source, Node root, Set<String> names) {
        this.source = source;
        this.root = root;
        this.names = Collections.unmodifiableSet(names);
    }

    /** @throws FormulaException khi sai cú pháp hoặc quá dài */
    public static Formula parse(String text) {
        if (text.isBlank()) {
            throw new FormulaException("Công thức để trống.");
        }
        if (text.length() > MAX_LENGTH) {
            throw new FormulaException("Công thức tối đa " + MAX_LENGTH + " ký tự.");
        }
        Parser parser = new Parser(text);
        Node root = parser.expression(0);
        parser.requireEnd();
        return new Formula(text, root, parser.names);
    }

    /** Công thức như người dùng viết. */
    public String source() {
        return source;
    }

    /** Tên khoản lương và biến mà công thức dùng, theo thứ tự gặp. */
    public Set<String> names() {
        return names;
    }

    /**
     * Tính công thức, chưa làm tròn về đồng.
     *
     * @throws FormulaException khi chia cho 0 hoặc số quá lớn
     */
    public BigDecimal evaluate(Function<String, BigDecimal> values) {
        return root.value(values);
    }

    private interface Node {
        BigDecimal value(Function<String, BigDecimal> values);
    }

    private static BigDecimal bounded(BigDecimal value) {
        if (value.abs().compareTo(LIMIT) >= 0) {
            throw new FormulaException("Kết quả quá lớn.");
        }
        return value.scale() > SCALE ? Amounts.divide(value, BigDecimal.ONE, SCALE) : value;
    }

    private static BigDecimal quotient(BigDecimal dividend, BigDecimal divisor) {
        if (divisor.signum() == 0) {
            throw new FormulaException("Chia cho 0.");
        }
        return Amounts.divide(dividend, divisor, SCALE);
    }

    private static boolean holds(String operator, int comparison) {
        return switch (operator) {
            case "=" -> comparison == 0;
            case "<>" -> comparison != 0;
            case "<" -> comparison < 0;
            case "<=" -> comparison <= 0;
            case ">" -> comparison > 0;
            case ">=" -> comparison >= 0;
            default -> throw new IllegalStateException("Phép so sánh lạ: " + operator);
        };
    }

    private static final class Parser {
        private final String text;
        private final Set<String> names = new LinkedHashSet<>();
        private int position;

        Parser(String text) {
            this.text = text;
        }

        Node expression(int depth) {
            Node left = term(depth);
            while (true) {
                Node first = left;
                if (accept('+')) {
                    Node second = term(depth);
                    left = values -> bounded(first.value(values).add(second.value(values)));
                } else if (accept('-')) {
                    Node second = term(depth);
                    left = values -> bounded(first.value(values).subtract(second.value(values)));
                } else {
                    return left;
                }
            }
        }

        private Node term(int depth) {
            Node left = factor(depth);
            while (true) {
                Node first = left;
                if (accept('*')) {
                    Node second = factor(depth);
                    left = values -> bounded(first.value(values).multiply(second.value(values)));
                } else if (accept('/')) {
                    Node second = factor(depth);
                    left = values -> bounded(quotient(first.value(values), second.value(values)));
                } else {
                    return left;
                }
            }
        }

        private Node factor(int depth) {
            if (depth > MAX_DEPTH) {
                throw new FormulaException("Công thức lồng quá " + MAX_DEPTH + " mức.");
            }
            if (accept('-')) {
                Node inner = factor(depth + 1);
                return values -> inner.value(values).negate();
            }
            if (accept('(')) {
                Node inner = expression(depth + 1);
                expect(')');
                return inner;
            }
            char next = peek();
            if (digit(next)) {
                BigDecimal number = number();
                return values -> number;
            }
            if (letter(next)) {
                String name = name();
                return KEYWORDS.contains(name) ? function(name, depth + 1) : reference(name);
            }
            throw unexpected();
        }

        private Node reference(String name) {
            names.add(name);
            return values -> bounded(values.apply(name));
        }

        private Node function(String name, int depth) {
            expect('(');
            if ("IF".equals(name)) {
                Node left = expression(depth);
                String operator = comparison();
                Node right = expression(depth);
                expect(',');
                Node whenTrue = expression(depth);
                expect(',');
                Node whenFalse = expression(depth);
                expect(')');
                return values -> holds(operator, left.value(values).compareTo(right.value(values)))
                        ? whenTrue.value(values)
                        : whenFalse.value(values);
            }
            List<Node> arguments = new ArrayList<>();
            do {
                arguments.add(expression(depth));
            } while (accept(','));
            expect(')');
            if (arguments.size() < 2) {
                throw new FormulaException(name + " cần ít nhất hai đối số.");
            }
            boolean smallest = "MIN".equals(name);
            return values -> {
                BigDecimal result = arguments.getFirst().value(values);
                for (Node argument : arguments.subList(1, arguments.size())) {
                    BigDecimal value = argument.value(values);
                    result = smallest ? result.min(value) : result.max(value);
                }
                return result;
            };
        }

        private String comparison() {
            for (String operator : List.of("<>", "<=", ">=", "=", "<", ">")) {
                skipBlanks();
                if (text.startsWith(operator, position)) {
                    position += operator.length();
                    return operator;
                }
            }
            throw new FormulaException("Điều kiện của IF cần một phép so sánh (= <> < <= > >=), ở " + where() + ".");
        }

        private BigDecimal number() {
            int start = position;
            while (digit(current())) {
                position++;
            }
            int integerDigits = position - start;
            int fractionDigits = 0;
            if (current() == '.') {
                position++;
                int fractionStart = position;
                while (digit(current())) {
                    position++;
                }
                fractionDigits = position - fractionStart;
                if (fractionDigits == 0) {
                    throw unexpected();
                }
            }
            if (integerDigits > MAX_INTEGER_DIGITS || fractionDigits > MAX_FRACTION_DIGITS) {
                throw new FormulaException(
                        "Số tối đa " + MAX_INTEGER_DIGITS + " chữ số nguyên và " + MAX_FRACTION_DIGITS + " chữ số lẻ.");
            }
            return new BigDecimal(text.substring(start, position));
        }

        private String name() {
            int start = position;
            while (letter(current()) || digit(current()) || current() == '_') {
                position++;
            }
            return text.substring(start, position);
        }

        void requireEnd() {
            if (peek() != END) {
                throw unexpected();
            }
        }

        private void expect(char expected) {
            if (!accept(expected)) {
                throw new FormulaException("Thiếu \"" + expected + "\" ở " + where() + ".");
            }
        }

        private boolean accept(char expected) {
            if (peek() == expected) {
                position++;
                return true;
            }
            return false;
        }

        private char peek() {
            skipBlanks();
            return current();
        }

        private void skipBlanks() {
            while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
                position++;
            }
        }

        private char current() {
            return position < text.length() ? text.charAt(position) : END;
        }

        private FormulaException unexpected() {
            return new FormulaException(
                    current() == END
                            ? "Công thức chưa viết xong."
                            : "Không hiểu \"" + current() + "\" ở " + where() + ". Tên viết hoa, số lẻ dùng dấu chấm.");
        }

        private String where() {
            return "vị trí " + (position + 1);
        }

        private static final char END = '\0';

        private static boolean digit(char c) {
            return c >= '0' && c <= '9';
        }

        private static boolean letter(char c) {
            return c >= 'A' && c <= 'Z';
        }
    }
}
