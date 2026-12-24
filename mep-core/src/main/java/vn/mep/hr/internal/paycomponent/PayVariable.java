package vn.mep.hr.internal.paycomponent;

/** Biến đọc được trong công thức (thiết kế GĐ 4 mục 5). */
public enum PayVariable {
    AMOUNT("Số tiền trên hợp đồng, hoặc số nhập trong tháng"),
    CONTRACT_WAGE("Lương tháng theo hợp đồng"),
    STANDARD_DAYS("Công chuẩn của tháng"),
    WORKED_DAYS("Ngày làm việc thực tế"),
    PAID_DAYS("Ngày được trả lương: ngày làm, phép năm, việc riêng có lương, ngày lễ"),
    UNPAID_DAYS("Ngày làm việc của tháng không hưởng lương"),
    OVERTIME_HOURS("Giờ làm thêm, cả ngày và đêm"),
    NIGHT_HOURS("Giờ làm đêm, cả trong giờ và làm thêm"),
    SENIORITY_MONTHS("Số tháng tròn từ ngày vào làm tới cuối tháng lương"),
    DEPENDENTS("Số người phụ thuộc được giảm trừ");

    private final String description;

    PayVariable(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
