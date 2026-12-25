package vn.mep.finance.internal.bank;

/** Vì sao một dòng sao kê không tự khớp được; giao diện nêu lý do để người dùng xử lý tay. */
public enum AutoMatchReason {
    /** Nội dung không có số phiếu, số tham chiếu không có trên phiếu thu nào. */
    NO_REFERENCE,
    /** Nội dung có số phiếu nhưng doanh nghiệp không có phiếu đó. */
    DOCUMENT_NOT_FOUND,
    /** Có từ hai số phiếu hoặc hai phiếu cùng thỏa, hoặc hai dòng cùng trỏ một phiếu chỉ khớp được một dòng. */
    AMBIGUOUS,
    OTHER_CASH_ACCOUNT,
    NOT_APPROVED,
    ALREADY_MATCHED,
    AMOUNT_DIFFERS,
    /** Người bấm không được xem loại phiếu của dòng này. */
    NO_PERMISSION
}
