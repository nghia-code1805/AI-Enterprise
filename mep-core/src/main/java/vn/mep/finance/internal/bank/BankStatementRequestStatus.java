package vn.mep.finance.internal.bank;

/** Trạng thái một yêu cầu lấy sao kê từ ngân hàng. */
public enum BankStatementRequestStatus {
    /** Chờ ngân hàng trả lời. */
    PENDING,
    /** Đã nhập sao kê, hoặc khoảng ngày không có giao dịch nào. */
    DONE,
    /** Không lấy được, hoặc sao kê không nhập được. */
    FAILED
}
