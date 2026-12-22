package vn.mep.masterdata.internal.item;

import vn.mep.masterdata.AccountingGroup;

/** Loại mặt hàng (mục 3): quyết định nhóm hạch toán mặc định. Không đổi sau khi tạo. */
public enum ItemType {
    RAW_MATERIAL(AccountingGroup.RAW_MATERIAL),
    SEMI_FINISHED(AccountingGroup.SEMI_FINISHED),
    FINISHED_GOOD(AccountingGroup.FINISHED_GOODS),
    MERCHANDISE(AccountingGroup.MERCHANDISE),
    TOOL(AccountingGroup.TOOLS),
    SERVICE(AccountingGroup.SERVICE);

    private final AccountingGroup defaultGroup;

    ItemType(AccountingGroup defaultGroup) {
        this.defaultGroup = defaultGroup;
    }

    /** Nhóm hạch toán dùng khi người tạo không chọn (nhóm sửa được sau này). */
    public AccountingGroup defaultAccountingGroup() {
        return defaultGroup;
    }
}
