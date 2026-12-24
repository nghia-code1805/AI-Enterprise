package vn.mep.manufacturing.internal.mrp;

/** Trạng thái một lần chạy MRP. {@code FAILED} là lần chạy quá lâu không xong, đã bị lần yêu cầu sau thay. */
public enum MrpRunStatus {
    REQUESTED,
    DONE,
    FAILED
}
