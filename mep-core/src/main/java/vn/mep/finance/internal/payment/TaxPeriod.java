package vn.mep.finance.internal.payment;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Kỳ thuế: tháng {@code 2026-06}, quý {@code 2026-Q2} hoặc năm {@code 2026}. */
record TaxPeriod(String code, LocalDate end) {

    private static final Pattern FORMAT = Pattern.compile("(2\\d{3})(?:-(?:(0[1-9]|1[0-2])|Q([1-4])))?");

    static Optional<TaxPeriod> parse(String text) {
        Matcher matcher = FORMAT.matcher(text);
        if (!matcher.matches()) {
            return Optional.empty();
        }
        String month = matcher.group(2);
        String quarter = matcher.group(3);
        int last = month != null ? Integer.parseInt(month) : quarter != null ? Integer.parseInt(quarter) * 3 : 12;
        return Optional.of(new TaxPeriod(
                text, YearMonth.of(Integer.parseInt(matcher.group(1)), last).atEndOfMonth()));
    }

    /** Kỳ đã kiểm dạng lúc lập phiếu. */
    static TaxPeriod of(String code) {
        return parse(code).orElseThrow(() -> new IllegalArgumentException("Kỳ thuế sai dạng: " + code));
    }
}
