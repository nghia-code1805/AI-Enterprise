package vn.mep.accounting.internal.gl;

/** Trạng thái kỳ kế toán (ADR 0032). */
public enum FiscalPeriodStatus {

    /** Đang mở: ghi sổ được vào ngày trong kỳ. */
    OPEN,

    /** Đã khóa: không ghi sổ được; mở lại cần quyền nhạy cảm và lý do. */
    CLOSED
}
