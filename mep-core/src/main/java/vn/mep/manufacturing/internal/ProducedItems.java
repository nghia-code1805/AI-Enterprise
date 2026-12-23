package vn.mep.manufacturing.internal;

import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.FieldViolation;

/** Kiểm mặt hàng làm ra được: đang dùng, thuộc nhóm bán thành phẩm hoặc sản phẩm. */
public final class ProducedItems {

    private ProducedItems() {}

    /** Kiểm mặt hàng {@code itemId}; lỗi thêm vào {@code violations} ở trường {@code itemId}. */
    public static void check(MasterDataApi masterData, UUID itemId, List<FieldViolation> violations) {
        String problem = problem(masterData.item(itemId).orElse(null));
        if (problem != null) {
            violations.add(new FieldViolation("itemId", problem));
        }
    }

    /** Lý do mặt hàng không làm ra được, hoặc {@code null}. */
    public static @Nullable String problem(@Nullable ItemInfo item) {
        if (item == null) {
            return "Không có mặt hàng này.";
        }
        if (!item.active()) {
            return "Mặt hàng " + item.code() + " đã ngừng dùng.";
        }
        if (item.accountingGroup() != AccountingGroup.SEMI_FINISHED
                && item.accountingGroup() != AccountingGroup.FINISHED_GOODS) {
            return "Mặt hàng " + item.code() + " không thuộc nhóm bán thành phẩm hoặc sản phẩm.";
        }
        return null;
    }
}
