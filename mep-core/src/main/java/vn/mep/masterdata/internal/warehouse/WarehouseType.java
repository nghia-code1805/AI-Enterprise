package vn.mep.masterdata.internal.warehouse;

/** Loại kho (mục 3): kho thường, kho hàng gửi bán, kho dở dang tại xưởng, kho hàng lỗi. */
public enum WarehouseType {
    STANDARD,
    CONSIGNMENT,
    WORK_IN_PROGRESS,
    DEFECTIVE
}
