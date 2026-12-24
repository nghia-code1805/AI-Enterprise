package vn.mep.manufacturing.internal.planning;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import vn.mep.manufacturing.internal.ManufacturingErrorCode;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;

/** Phần kiểm chung của dự báo và kế hoạch. */
final class PlanningChecks {

    private PlanningChecks() {}

    static void item(MasterDataApi masterData, UUID itemId) {
        ItemInfo item = masterData.item(itemId).orElse(null);
        if (item == null || !item.active() || !item.stocked()) {
            throw invalid("itemId", "Mặt hàng không có, đã ngừng dùng hoặc không lưu kho.");
        }
    }

    static void quantity(BigDecimal quantity) {
        if (quantity.signum() <= 0 || quantity.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
            throw invalid("quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ.");
        }
    }

    static void range(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_PARAMETER,
                    "Khoảng ngày không hợp lệ.",
                    List.of(new FieldViolation("from", "Ngày bắt đầu phải trước hoặc bằng ngày kết thúc.")));
        }
    }

    static BusinessException invalid(String field, String message) {
        return new BusinessException(
                ManufacturingErrorCode.PLAN_INVALID,
                "Kế hoạch không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }
}
