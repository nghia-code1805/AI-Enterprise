package vn.mep.finance.internal.bank;

/** Trạng thái đối chiếu của một dòng sao kê. */
public enum BankMatchStatus {
    /** Chưa xử lý. */
    UNMATCHED,
    /** Đã khớp một–một với một phiếu thu hoặc phiếu chi. */
    MATCHED,
    /** Kế toán đã xem và bỏ qua kèm lý do (phí, lãi, giao dịch ngoài hệ thống): lập phiếu kế toán nếu cần ghi sổ. */
    IGNORED
}
