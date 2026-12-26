package vn.mep.finance.internal.receipt;

/** Loại phiếu thu; không đổi sau khi lập. */
public enum ReceiptKind {
    /** Tiền khách hàng trả (FIN-RCV). */
    CUSTOMER,
    /** Tiền lương ngân hàng trả lại (FIN-SAL-RET, ADR 0067). */
    SALARY_RETURN,
    /** Tiền nhà cung cấp hoàn (FIN-SUP-REF, ADR 0068). */
    SUPPLIER_REFUND
}
