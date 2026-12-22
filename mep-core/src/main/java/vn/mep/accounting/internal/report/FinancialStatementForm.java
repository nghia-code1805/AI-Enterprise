package vn.mep.accounting.internal.report;

/** Ba mẫu báo cáo tài chính năm theo TT99 (ADR 0043); mã số và tên chỉ tiêu theo khung TT200, cần đối chiếu văn bản gốc. */
public enum FinancialStatementForm {
    B01("B01-DN", "BÁO CÁO TÌNH HÌNH TÀI CHÍNH", "Số cuối kỳ", "Số đầu năm"),
    B02("B02-DN", "BÁO CÁO KẾT QUẢ HOẠT ĐỘNG KINH DOANH", "Kỳ này", "Cùng kỳ năm trước"),
    B03("B03-DN", "BÁO CÁO LƯU CHUYỂN TIỀN TỆ (theo phương pháp trực tiếp)", "Kỳ này", "Cùng kỳ năm trước");

    private final String formCode;
    private final String title;
    private final String currentLabel;
    private final String previousLabel;

    FinancialStatementForm(String formCode, String title, String currentLabel, String previousLabel) {
        this.formCode = formCode;
        this.title = title;
        this.currentLabel = currentLabel;
        this.previousLabel = previousLabel;
    }

    public String formCode() {
        return formCode;
    }

    public String title() {
        return title;
    }

    public String currentLabel() {
        return currentLabel;
    }

    public String previousLabel() {
        return previousLabel;
    }
}
