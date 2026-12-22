package vn.mep.masterdata.internal.partner;

/** Trạng thái đề nghị tăng hạn mức công nợ (ADR 0050). Ba trạng thái sau {@code PENDING} là cuối. */
public enum CreditLimitChangeStatus {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELLED
}
