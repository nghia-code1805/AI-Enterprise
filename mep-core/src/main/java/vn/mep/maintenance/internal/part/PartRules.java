package vn.mep.maintenance.internal.part;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.maintenance.internal.MaintenanceErrorCode;
import vn.mep.masterdata.AccountingGroup;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.WarehouseType;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;

/** Kiểm danh sách phụ tùng: đúng loại hàng và kho mà phiếu xuất dùng chung nhận, để lỗi lộ ra lúc người bảo trì ghi chứ không ở thủ kho. */
@Component
public class PartRules {

    private final MasterDataApi masterData;

    PartRules(MasterDataApi masterData) {
        this.masterData = masterData;
    }

    public List<FieldViolation> violations(@Nullable UUID warehouseId, List<PartInput> parts) {
        List<FieldViolation> violations = new ArrayList<>();
        if (warehouseId == null) {
            if (!parts.isEmpty()) {
                violations.add(new FieldViolation("warehouseId", "Chọn kho lấy phụ tùng."));
            }
        } else if (masterData
                .warehouse(warehouseId)
                .filter(warehouse -> warehouse.active() && warehouse.type() == WarehouseType.STANDARD)
                .isEmpty()) {
            violations.add(new FieldViolation("warehouseId", "Kho không có, đã ngừng dùng hoặc là kho hàng gửi bán."));
        }
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < parts.size(); i++) {
            PartInput part = parts.get(i);
            String path = "parts[" + i + "].";
            if (!seen.add(part.itemId())) {
                violations.add(new FieldViolation(path + "itemId", "Mỗi mặt hàng một dòng."));
            }
            ItemInfo item = masterData.item(part.itemId()).orElse(null);
            if (item == null || !item.active()) {
                violations.add(new FieldViolation(path + "itemId", "Mặt hàng không có hoặc đã ngừng dùng."));
            } else if (item.accountingGroup() != AccountingGroup.RAW_MATERIAL
                    && item.accountingGroup() != AccountingGroup.TOOLS) {
                violations.add(new FieldViolation(
                        path + "itemId",
                        "Phụ tùng phải là nguyên vật liệu hoặc công cụ dụng cụ: " + item.code() + "."));
            }
            String account = part.expenseAccount();
            if (account != null && !account.matches("(627|641|642).*")) {
                violations.add(new FieldViolation(
                        path + "expenseAccountCode",
                        "Tài khoản phải bắt đầu bằng 627, 641 hoặc 642; phân bổ qua 242 thì chọn lúc lập phiếu xuất."));
            }
        }
        return violations;
    }

    public static void requireValid(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    MaintenanceErrorCode.PARTS_INVALID,
                    "Danh sách phụ tùng có " + violations.size() + " lỗi.",
                    violations);
        }
    }
}
