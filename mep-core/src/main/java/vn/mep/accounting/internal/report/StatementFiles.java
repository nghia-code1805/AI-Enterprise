package vn.mep.accounting.internal.report;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import org.jspecify.annotations.Nullable;

/** Phần dùng chung của bản PDF và Excel: định dạng số, tên tệp, dòng mô tả kỳ (ADR 0043, mục 9). */
final class StatementFiles {

    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private StatementFiles() {}

    /** Số VND kiểu Việt Nam: nhóm nghìn bằng dấu chấm, số âm trong ngoặc, số 0 để trống. */
    static String amount(@Nullable BigDecimal value) {
        if (value == null || value.signum() == 0) {
            return "";
        }
        String digits = value.abs().toPlainString();
        StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (digits.length() - i) % 3 == 0) {
                grouped.append('.');
            }
            grouped.append(digits.charAt(i));
        }
        return value.signum() < 0 ? "(" + grouped + ")" : grouped.toString();
    }

    static String period(FinancialStatement statement) {
        return "Từ ngày " + DAY.format(statement.from()) + " đến ngày " + DAY.format(statement.to());
    }

    static String status(FinancialStatement statement) {
        return statement.official()
                ? "Báo cáo chính thức: mọi kỳ đã khóa sổ"
                : "Số liệu tạm, chưa khóa đủ các kỳ trong khoảng báo cáo";
    }

    static String company(FinancialStatement statement) {
        String name = statement.companyName();
        return "Đơn vị báo cáo: " + (name == null || name.isBlank() ? "" : name);
    }

    static String fileName(FinancialStatement statement, String extension) {
        return statement.formCode() + "_" + statement.from() + "_" + statement.to() + "." + extension;
    }
}
