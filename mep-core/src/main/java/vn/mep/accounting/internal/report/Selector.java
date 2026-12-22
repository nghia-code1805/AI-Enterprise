package vn.mep.accounting.internal.report;

import java.util.List;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.account.AccountReportTag;

/**
 * Chọn số hiệu hạch toán cho một công thức: bắt đầu bằng {@code prefix}, không bắt đầu bằng tiền tố nào trong {@code excludes}, và
 * nhãn báo cáo khớp {@code tag} (ADR 0043). Viết trong mẫu dạng {@code 338@S!3387}.
 */
record Selector(String prefix, TagFilter tag, List<String> excludes) {

    /** Lọc theo nhãn của số hiệu: không có nhãn là ngắn hạn. */
    enum TagFilter {
        ANY,
        /** Ngắn hạn: không dài hạn, không tương đương tiền (lãi vay vẫn là ngắn hạn). */
        SHORT,
        LONG,
        CASH_EQUIVALENT,
        INTEREST;

        boolean accepts(@Nullable AccountReportTag tag) {
            return switch (this) {
                case ANY -> true;
                case SHORT -> tag != AccountReportTag.LONG_TERM && tag != AccountReportTag.CASH_EQUIVALENT;
                case LONG -> tag == AccountReportTag.LONG_TERM;
                case CASH_EQUIVALENT -> tag == AccountReportTag.CASH_EQUIVALENT;
                case INTEREST -> tag == AccountReportTag.INTEREST;
            };
        }
    }

    Selector {
        excludes = List.copyOf(excludes);
    }

    /** Đọc dạng {@code tiền-tố[@S|@L|@CE|@I][!loại-trừ…]}. */
    static Selector parse(String text) {
        String[] parts = text.strip().split("!");
        String head = parts[0];
        TagFilter filter = TagFilter.ANY;
        int at = head.indexOf('@');
        if (at >= 0) {
            filter = switch (head.substring(at + 1)) {
                case "S" -> TagFilter.SHORT;
                case "L" -> TagFilter.LONG;
                case "CE" -> TagFilter.CASH_EQUIVALENT;
                case "I" -> TagFilter.INTEREST;
                default -> throw new IllegalArgumentException("Nhãn lạ trong bộ chọn " + text);
            };
            head = head.substring(0, at);
        }
        if (!head.matches("[0-9]{1,6}")) {
            throw new IllegalArgumentException("Tiền tố lạ trong bộ chọn " + text);
        }
        return new Selector(head, filter, List.of(parts).subList(1, parts.length));
    }

    boolean matches(String accountCode, @Nullable AccountReportTag accountTag) {
        return accountCode.startsWith(prefix)
                && excludes.stream().noneMatch(accountCode::startsWith)
                && tag.accepts(accountTag);
    }
}
