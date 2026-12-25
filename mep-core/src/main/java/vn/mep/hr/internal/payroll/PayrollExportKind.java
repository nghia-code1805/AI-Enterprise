package vn.mep.hr.internal.payroll;

/** Loại bảng kê Excel của một bảng lương. */
public enum PayrollExportKind {
    /** Bảng lương: công, từng khoản, thực lĩnh. */
    PAYROLL("Bảng lương", "bang-luong"),
    /** Lương đóng và số đóng bảo hiểm, KPCĐ. */
    INSURANCE("Bảng kê bảo hiểm và kinh phí công đoàn", "bao-hiem"),
    /** Thu nhập tính thuế và thuế khấu trừ. */
    INCOME_TAX("Bảng kê thuế thu nhập cá nhân khấu trừ", "thue-tncn"),
    /** Giờ và tiền làm đêm, làm thêm giờ, để giải trình phần miễn thuế. */
    OVERTIME("Bảng kê làm đêm và làm thêm giờ", "lam-them");

    private final String title;
    private final String fileName;

    PayrollExportKind(String title, String fileName) {
        this.title = title;
        this.fileName = fileName;
    }

    String title() {
        return title;
    }

    String fileName() {
        return fileName;
    }
}
