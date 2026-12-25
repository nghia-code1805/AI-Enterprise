package vn.mep.accounting.internal.report;

/** Mẫu sổ kế toán của Phụ lục III Thông tư 99/2025/TT-BTC mà hệ thống lập được, theo hình thức Nhật ký chung. */
public enum LedgerBookForm {
    /** Sổ Nhật ký chung. */
    S03A("S03a-DN", "SỔ NHẬT KÝ CHUNG"),
    /** Sổ Cái của một tài khoản. */
    S03B("S03b-DN", "SỔ CÁI"),
    /** Bảng cân đối số phát sinh. */
    S06("S06-DN", "BẢNG CÂN ĐỐI SỐ PHÁT SINH"),
    /** Sổ kế toán chi tiết quỹ tiền mặt (TK 111). */
    S07A("S07a-DN", "SỔ KẾ TOÁN CHI TIẾT QUỸ TIỀN MẶT"),
    /** Sổ tiền gửi không kỳ hạn (TK 112). */
    S08("S08-DN", "SỔ TIỀN GỬI KHÔNG KỲ HẠN"),
    /** Sổ chi tiết thanh toán với một người mua (TK 131) hoặc người bán (TK 331). */
    S31("S31-DN", "SỔ CHI TIẾT THANH TOÁN VỚI NGƯỜI MUA (NGƯỜI BÁN)"),
    /** Sổ chi tiết của một tài khoản. */
    S38("S38-DN", "SỔ CHI TIẾT CÁC TÀI KHOẢN");

    private final String formCode;
    private final String title;

    LedgerBookForm(String formCode, String title) {
        this.formCode = formCode;
        this.title = title;
    }

    String formCode() {
        return formCode;
    }

    String title() {
        return title;
    }

    /** Sổ in số trang và số thứ tự dòng của Nhật ký chung. */
    boolean showsJournalNumbers() {
        return this == S03A || this == S03B;
    }

    /** Sổ có cột số dư sau từng dòng. */
    boolean showsRunningBalance() {
        return switch (this) {
            case S07A, S08, S31, S38 -> true;
            case S03A, S03B, S06 -> false;
        };
    }
}
