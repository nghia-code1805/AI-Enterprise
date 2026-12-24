package vn.mep.hr.internal.paycomponent;

/**
 * Khoản lương do hệ thống tính, không sửa được cách tính (ADR 0057). Giữ trong code chứ không nạp vào bảng của từng tenant: cách tính nằm ở
 * {@code PayrollCalculator} nên dòng dữ liệu chỉ lặp lại tên, và tenant đã có không phải nạp tay.
 */
public enum SystemPayComponent {
    TIME_WAGE(PayComponentKind.EARNING, "Lương thời gian"),
    PIECEWORK(PayComponentKind.EARNING, "Lương sản phẩm"),
    OVERTIME(PayComponentKind.EARNING, "Tiền làm thêm giờ"),
    NIGHT_ALLOWANCE(PayComponentKind.EARNING, "Tiền làm đêm"),
    ADJUSTMENT(PayComponentKind.EARNING, "Truy lĩnh, truy thu"),
    SI_EMPLOYEE(PayComponentKind.DEDUCTION, "BHXH người lao động đóng"),
    HI_EMPLOYEE(PayComponentKind.DEDUCTION, "BHYT người lao động đóng"),
    UI_EMPLOYEE(PayComponentKind.DEDUCTION, "BHTN người lao động đóng"),
    INCOME_TAX(PayComponentKind.DEDUCTION, "Thuế thu nhập cá nhân"),
    ADVANCE(PayComponentKind.DEDUCTION, "Trừ tạm ứng"),
    SI_PENSION_EMPLOYER(PayComponentKind.EMPLOYER_COST, "BHXH hưu trí, tử tuất doanh nghiệp đóng"),
    SI_SICKNESS_EMPLOYER(PayComponentKind.EMPLOYER_COST, "BHXH ốm đau, thai sản doanh nghiệp đóng"),
    SI_ACCIDENT_EMPLOYER(PayComponentKind.EMPLOYER_COST, "Bảo hiểm tai nạn lao động, bệnh nghề nghiệp"),
    HI_EMPLOYER(PayComponentKind.EMPLOYER_COST, "BHYT doanh nghiệp đóng"),
    UI_EMPLOYER(PayComponentKind.EMPLOYER_COST, "BHTN doanh nghiệp đóng"),
    UNION_FEE(PayComponentKind.EMPLOYER_COST, "Kinh phí công đoàn");

    private final PayComponentKind kind;
    private final String displayName;

    SystemPayComponent(PayComponentKind kind, String displayName) {
        this.kind = kind;
        this.displayName = displayName;
    }

    public PayComponentKind kind() {
        return kind;
    }

    public String displayName() {
        return displayName;
    }

    /** Công thức của người dùng đọc được khoản thu nhập, không đọc được bảo hiểm, thuế, tạm ứng. */
    public boolean readable() {
        return kind == PayComponentKind.EARNING;
    }
}
