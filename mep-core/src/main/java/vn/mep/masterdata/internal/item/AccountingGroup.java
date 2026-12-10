package vn.mep.masterdata.internal.item;

/**
 * Nhóm hạch toán của mặt hàng (mục 3, ADR 0028 mục 6): nhãn để {@code acc.posting_rule} chọn tài khoản (152, 153, 155, 156…).
 * {@code masterdata} chỉ lưu nhãn, không biết số tài khoản.
 */
public enum AccountingGroup {
    RAW_MATERIAL,
    SEMI_FINISHED,
    FINISHED_GOODS,
    MERCHANDISE,
    TOOLS,
    SERVICE
}
