package vn.mep.quality.internal.ncr;

/** Cách xử lý hàng không phù hợp; hệ thống không tự làm, người dùng lập chứng từ tương ứng (ADR 0055). */
public enum Disposition {
    /** Trả nhà cung cấp. */
    RETURN_TO_SUPPLIER,
    /** Làm lại, sửa lại. */
    REWORK,
    /** Hủy, phế liệu. */
    SCRAP,
    /** Chấp nhận dùng nguyên trạng. */
    ACCEPT_AS_IS
}
