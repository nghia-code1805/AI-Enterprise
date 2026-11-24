package vn.mep.platform.internal.document;

/** Kết quả của luồng duyệt sau một lần gửi duyệt hoặc duyệt: còn cấp phải duyệt hay đã đủ. */
public enum ApprovalOutcome {

    /** Còn ít nhất một cấp chưa duyệt: chứng từ ở lại (hoặc chuyển sang) Chờ duyệt. */
    PENDING,

    /** Đã đủ cấp, hoặc luồng không đòi ai duyệt: chứng từ chuyển sang Đã duyệt và được cấp số. */
    APPROVED
}
