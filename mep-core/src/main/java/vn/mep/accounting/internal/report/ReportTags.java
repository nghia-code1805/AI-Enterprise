package vn.mep.accounting.internal.report;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.account.AccountReportTag;

/**
 * Nhãn báo cáo của từng số hiệu hạch toán (ADR 0043, mục 4): nhãn của tài khoản chi tiết dài nhất làm tiền tố của số hiệu (kể cả
 * chính nó) có nhãn; không có thì {@code null} (ngắn hạn).
 */
final class ReportTags {

    private final List<Map.Entry<String, AccountReportTag>> byLongestCode;

    /** @param tagged số hiệu tài khoản chi tiết có nhãn → nhãn */
    ReportTags(Map<String, AccountReportTag> tagged) {
        this.byLongestCode = tagged.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, AccountReportTag> e) ->
                                e.getKey().length())
                        .reversed()
                        .thenComparing(Map.Entry::getKey))
                .toList();
    }

    static ReportTags none() {
        return new ReportTags(Map.of());
    }

    @Nullable
    AccountReportTag of(String accountCode) {
        // Số hiệu không phân biệt hoa thường (ADR 0029).
        String code = accountCode.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, AccountReportTag> entry : byLongestCode) {
            if (code.startsWith(entry.getKey().toLowerCase(Locale.ROOT))) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** Có tài khoản chi tiết nào dưới {@code prefix} mang nhãn {@code tag}. */
    boolean anyTagged(String prefix, AccountReportTag tag) {
        return byLongestCode.stream()
                .anyMatch(e -> e.getValue() == tag && e.getKey().startsWith(prefix));
    }

    /** Số hiệu tài khoản chi tiết mang nhãn tương đương tiền (để lọc dòng tiền ở database). */
    List<String> cashEquivalentCodes() {
        return byLongestCode.stream()
                .filter(e -> e.getValue() == AccountReportTag.CASH_EQUIVALENT)
                .map(Map.Entry::getKey)
                .toList();
    }

    /** Số hiệu là tiền của B03: 111, 112, 113 và tài khoản mang nhãn tương đương tiền. */
    boolean isCash(String accountCode) {
        return accountCode.startsWith("111")
                || accountCode.startsWith("112")
                || accountCode.startsWith("113")
                || of(accountCode) == AccountReportTag.CASH_EQUIVALENT;
    }
}
