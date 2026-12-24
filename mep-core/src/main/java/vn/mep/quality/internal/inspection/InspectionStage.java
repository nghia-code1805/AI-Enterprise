package vn.mep.quality.internal.inspection;

/** Khâu kiểm tra. */
public enum InspectionStage {
    /** Đầu vào: dòng phiếu nhập mua. */
    IQC,
    /** Trong quá trình: công đoạn của lệnh sản xuất; chỉ ghi nhận, không chặn việc nào. */
    IPQC,
    /** Thành phẩm: dòng phiếu nhập sản phẩm. */
    FQC
}
