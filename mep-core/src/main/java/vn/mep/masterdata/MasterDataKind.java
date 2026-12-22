package vn.mep.masterdata;

/** Loại dữ liệu chủ mà module nghiệp vụ báo "đang được dùng" qua {@link MasterDataUsage} (GĐ 2, thiết kế mục 2.6). */
public enum MasterDataKind {
    CUSTOMER,
    SUPPLIER,
    ITEM,
    WAREHOUSE,
    LOCATION
}
