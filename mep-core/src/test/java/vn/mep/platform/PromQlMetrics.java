package vn.mep.platform;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ trích tên metric và bộ chọn nhãn từ một biểu thức PromQL, cho {@code ObservabilityAssetsIT} (chống lệch giữa luật cảnh
 * báo, dashboard và số liệu mà ứng dụng thật sự xuất ra). Đây không phải bộ phân tích cú pháp PromQL: là bộ tách từ thận trọng
 * đủ cho các dạng dùng trong repo (hàm, {@code by (...)}, khoảng {@code [5m]}, bộ chọn nhãn, {@code offset}, biến Grafana).
 * <p>
 * Cách làm: bỏ chuỗi ký tự, bỏ biến Grafana ({@code $application}, {@code $__rate_interval}), bỏ khoảng thời gian trong ngoặc
 * vuông, bỏ bộ chọn nhãn trong ngoặc nhọn (đã ghi lại riêng), bỏ mệnh đề {@code by/without/on/ignoring/group_left/group_right
 * (...)}, bỏ số và thời lượng; còn lại thì mọi định danh <b>không</b> đứng ngay trước dấu ngoặc tròn (hàm, phép gộp) và không
 * phải từ khóa của PromQL là tên metric.
 */
final class PromQlMetrics {

    /** Một bộ chọn nhãn {@code metric{label op "value"}}: {@code op} là {@code =}, {@code !=}, {@code =~} hoặc {@code !~}. */
    record LabelMatcher(String metric, String label, String op, String value) {}

    private static final Pattern STRING = Pattern.compile("\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^'\\\\]|\\\\.)*'|`[^`]*`");
    private static final Pattern GRAFANA_VARIABLE = Pattern.compile("\\$(?:\\{[^}]*\\}|\\w+)");
    private static final Pattern RANGE = Pattern.compile("\\[[^\\]]*\\]");
    private static final Pattern BRACES = Pattern.compile("\\{[^}]*\\}");
    private static final Pattern GROUPING = Pattern.compile(
            "\\b(?:by|without|on|ignoring|group_left|group_right)\\s*\\([^)]*\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER = Pattern.compile("\\b\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?[a-zA-Z]*\\b");
    private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_:][a-zA-Z0-9_:]*");
    private static final Pattern SELECTOR = Pattern.compile("([a-zA-Z_:][a-zA-Z0-9_:]*)\\s*\\{([^}]*)\\}");
    private static final Pattern LABEL_MATCHER =
            Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)\\s*(=~|!~|!=|=)\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** Từ khóa và hằng của PromQL không phải tên metric. */
    private static final Set<String> KEYWORDS = Set.of(
            "and",
            "or",
            "unless",
            "by",
            "without",
            "on",
            "ignoring",
            "group_left",
            "group_right",
            "offset",
            "bool",
            "inf",
            "nan",
            "start",
            "end");

    private PromQlMetrics() {}

    /** Tên metric trong biểu thức, theo thứ tự xuất hiện, không trùng. */
    static Set<String> metricNames(String expression) {
        String text = STRING.matcher(expression).replaceAll("\"\"");
        text = GRAFANA_VARIABLE.matcher(text).replaceAll(" ");
        text = RANGE.matcher(text).replaceAll(" ");
        text = BRACES.matcher(text).replaceAll(" ");
        text = GROUPING.matcher(text).replaceAll(" ");
        text = NUMBER.matcher(text).replaceAll(" ");
        Set<String> names = new LinkedHashSet<>();
        Matcher identifier = IDENTIFIER.matcher(text);
        while (identifier.find()) {
            String name = identifier.group();
            if (KEYWORDS.contains(name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            // Hàm và phép gộp (rate, sum, histogram_quantile…) đứng ngay trước dấu ngoặc tròn; tên metric thì không.
            int next = identifier.end();
            while (next < text.length() && Character.isWhitespace(text.charAt(next))) {
                next++;
            }
            if (next < text.length() && text.charAt(next) == '(') {
                continue;
            }
            names.add(name);
        }
        return names;
    }

    /** Mọi bộ chọn nhãn dạng {@code metric{...}} (chỉ khi {@code metric} đứng sát trước dấu ngoặc nhọn). */
    static List<LabelMatcher> matchers(String expression) {
        String text = GRAFANA_VARIABLE.matcher(expression).replaceAll("VARIABLE");
        List<LabelMatcher> result = new ArrayList<>();
        Matcher selector = SELECTOR.matcher(text);
        while (selector.find()) {
            Matcher label = LABEL_MATCHER.matcher(selector.group(2));
            while (label.find()) {
                result.add(new LabelMatcher(selector.group(1), label.group(1), label.group(2), label.group(3)));
            }
        }
        return result;
    }
}
