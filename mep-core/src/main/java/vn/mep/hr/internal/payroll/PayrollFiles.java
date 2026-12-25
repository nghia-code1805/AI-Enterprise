package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import vn.mep.hr.internal.payroll.PayslipQueries.Head;
import vn.mep.platform.kernel.DocumentStatus;

/** Chữ dùng chung của phiếu lương PDF và bảng kê Excel. */
final class PayrollFiles {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MM/yyyy", Locale.ROOT);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT);

    private PayrollFiles() {}

    static String period(Head head) {
        return "Tháng " + MONTH.format(head.month()) + ", ngày trả " + DAY.format(head.payDate());
    }

    static String status(Head head) {
        boolean approved = head.status() == DocumentStatus.APPROVED || head.status() == DocumentStatus.POSTED;
        return approved ? "Số " + head.docNo() : "Bản chưa duyệt";
    }

    /** Số kiểu Việt Nam: chấm ngăn hàng nghìn, phẩy thập phân. */
    static String number(BigDecimal value) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ROOT);
        symbols.setGroupingSeparator('.');
        symbols.setDecimalSeparator(',');
        return new DecimalFormat("#,##0.####", symbols).format(value);
    }
}
