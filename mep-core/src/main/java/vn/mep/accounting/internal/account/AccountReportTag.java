package vn.mep.accounting.internal.account;

import java.util.List;

/**
 * Nhãn trình bày báo cáo tài chính của tài khoản chi tiết ({@code acc.account.report_tag}, ADR 0043). Không có nhãn là ngắn hạn.
 * Nhãn áp cho số hiệu hạch toán có tài khoản chi tiết đó làm tiền tố dài nhất mang nhãn (kể cả chính nó).
 */
public enum AccountReportTag {

    /** Dài hạn: chỉ tiêu nhóm B của Báo cáo tình hình tài chính. */
    LONG_TERM(List.of(
            "1281", "1282", "1283", "1288", "131", "331", "1362", "1363", "1368", "3362", "3363", "3368", "1388", "338",
            "141", "244", "344", "242", "335", "3411", "3412", "3431", "352", "153", "154", "2288", "2293")),

    /** Tương đương tiền (chỉ tiêu 112), và là tiền của Báo cáo lưu chuyển tiền tệ. */
    CASH_EQUIVALENT(List.of("1281", "1288")),

    /** Chi phí lãi vay (chỉ tiêu 23 của kết quả kinh doanh, 04 của lưu chuyển tiền tệ). */
    INTEREST(List.of("635", "335", "242"));

    private final List<String> allowedPrefixes;

    AccountReportTag(List<String> allowedPrefixes) {
        this.allowedPrefixes = allowedPrefixes;
    }

    /** Tiền tố số hiệu danh mục mà tài khoản chi tiết mang được nhãn này. */
    public List<String> allowedPrefixes() {
        return allowedPrefixes;
    }

    /** Nút danh mục {@code catalogCode} có nhận nhãn này không. */
    public boolean allowedFor(String catalogCode) {
        return allowedPrefixes.stream().anyMatch(catalogCode::startsWith);
    }
}
