package vn.mep.accounting.internal.openitem;

/** Nguồn của một lần khớp (ADR 0034). */
public enum ClearingKind {
    /** Dòng sổ cái chỉ đích danh chứng từ được đóng. */
    REFERENCE,
    /** Bút toán đảo khớp với bút toán gốc. */
    REVERSAL,
    /** Kế toán khớp bằng tay. */
    MANUAL,
    /** Chứng từ bù trừ công nợ (ACC-NET, lát 3); không hủy được, sửa bằng phiếu đảo. */
    NETTING
}
