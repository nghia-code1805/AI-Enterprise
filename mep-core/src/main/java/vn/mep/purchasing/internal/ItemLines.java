package vn.mep.purchasing.internal;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.FieldViolation;

/** Kiểm chung cho dòng hàng của đề nghị mua và đơn mua: mặt hàng đang dùng, lưu kho, đơn vị tính quy đổi được, số lượng. */
public final class ItemLines {

    private ItemLines() {}

    /** Kết quả kiểm một dòng: mặt hàng và số lượng theo đơn vị cơ sở. */
    public record Checked(ItemInfo item, BigDecimal baseQuantity) {}

    /**
     * Kiểm mặt hàng, đơn vị tính và số lượng; lỗi thêm vào {@code violations} theo đường dẫn {@code path}.
     *
     * @return dòng đã kiểm, hoặc {@code null} khi có lỗi
     */
    public static @Nullable Checked check(
            MasterDataApi masterData,
            String path,
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            List<FieldViolation> violations) {
        int before = violations.size();
        if (quantity.signum() <= 0 || quantity.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
            violations.add(new FieldViolation(path + "quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
        }
        ItemInfo item = masterData.item(itemId).orElse(null);
        if (item == null) {
            violations.add(new FieldViolation(path + "itemId", "Không có mặt hàng này."));
            return null;
        }
        if (!item.active()) {
            violations.add(new FieldViolation(path + "itemId", "Mặt hàng " + item.code() + " đã ngừng dùng."));
        }
        if (!item.stocked()) {
            violations.add(new FieldViolation(
                    path + "itemId",
                    "Dịch vụ " + item.code() + " không qua đơn mua và kho; lập hóa đơn mua loại dịch vụ."));
        }
        BigDecimal factor = masterData.uomFactor(itemId, uomId).orElse(null);
        BigDecimal baseQuantity = BigDecimal.ZERO;
        if (factor == null) {
            violations.add(new FieldViolation(
                    path + "uomId", "Đơn vị tính không quy đổi được về đơn vị cơ sở của " + item.code() + "."));
        } else {
            baseQuantity = Amounts.quantity(quantity.multiply(factor));
            if (baseQuantity.signum() <= 0 && quantity.signum() > 0) {
                violations.add(new FieldViolation(path + "quantity", "Số lượng quy đổi về đơn vị cơ sở bằng 0."));
            }
        }
        return violations.size() > before ? null : new Checked(item, baseQuantity);
    }

    /** Chuỗi rỗng hoặc toàn khoảng trắng thành {@code null}, còn lại cắt khoảng trắng. */
    public static @Nullable String blankToNull(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        return stripped.isEmpty() ? null : stripped;
    }
}
