package vn.mep.sales.internal.pricelist;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.ItemInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.masterdata.VatCategory;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.FieldViolation;

/**
 * Tính dòng hàng của báo giá và đơn bán (thiết kế GĐ 2 mục 2.2, 6.1, 6.2): mặt hàng lưu kho đang dùng, đơn vị tính quy đổi được,
 * số lượng; đơn giá trước thuế nhập tay, bỏ trống thì lấy giá gợi ý ({@link PriceLookup}), không có giá gợi ý là lỗi; chiết khấu
 * phần trăm (0–100, bốn chữ số lẻ). Thành tiền = {@code Amounts.lineAmount(số lượng, đơn giá)} trừ chiết khấu
 * ({@code Amounts.vndPercentOf}); thuế = {@code vndPercentOf(thành tiền, thuế suất)}, thuế suất tra theo loại thuế GTGT của mặt
 * hàng ở ngày chứng từ và chép vào dòng.
 */
@Component
public class SalesLinePricing {

    private final MasterDataApi masterData;
    private final PriceLookup lookup;

    SalesLinePricing(MasterDataApi masterData, PriceLookup lookup) {
        this.masterData = masterData;
        this.lookup = lookup;
    }

    /** Một dòng như người lập nhập: đơn giá và chiết khấu có thể trống. */
    public record LineInput(
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            @Nullable BigDecimal unitPrice,
            @Nullable BigDecimal discountPercent) {

        public LineInput {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            Objects.requireNonNull(quantity, "quantity");
        }
    }

    /** Dòng đã tính: số lượng cơ sở, đơn giá, chiết khấu, thành tiền, thuế (đã chuẩn hóa scale). */
    public record Computed(
            UUID itemId,
            UUID uomId,
            BigDecimal quantity,
            BigDecimal baseQuantity,
            BigDecimal unitPrice,
            BigDecimal discountPercent,
            BigDecimal amount,
            VatCategory vatCategory,
            BigDecimal vatRate,
            BigDecimal vatAmount) {

        public Computed {
            Objects.requireNonNull(itemId, "itemId");
            Objects.requireNonNull(uomId, "uomId");
            quantity = Amounts.quantity(quantity);
            baseQuantity = Amounts.quantity(baseQuantity);
            unitPrice = Amounts.unitPrice(unitPrice);
            discountPercent = Amounts.quantity(discountPercent);
            amount = Amounts.vnd(amount);
            Objects.requireNonNull(vatCategory, "vatCategory");
            vatRate = Amounts.quantity(vatRate);
            vatAmount = Amounts.vnd(vatAmount);
        }

        /** Nội dung để băm (chuỗi ổn định qua lần nạp lại). */
        public Map<String, @Nullable Object> forHash(int lineNo) {
            Map<String, @Nullable Object> content = new LinkedHashMap<>();
            content.put("lineNo", lineNo);
            content.put("itemId", itemId);
            content.put("uomId", uomId);
            content.put("quantity", quantity);
            content.put("baseQuantity", baseQuantity);
            content.put("unitPrice", unitPrice);
            content.put("discountPercent", discountPercent);
            content.put("amount", amount);
            content.put("vatCategory", vatCategory.name());
            content.put("vatRate", vatRate);
            content.put("vatAmount", vatAmount);
            return content;
        }
    }

    /**
     * Kiểm và tính các dòng; lỗi thêm vào {@code violations} theo đường dẫn {@code lines[i].…}. Dòng lỗi không có trong kết quả.
     * Gọi trong transaction của service (tra mặt hàng, quy đổi, thuế suất, giá gợi ý).
     */
    public List<Computed> compute(
            @Nullable UUID customerId, LocalDate docDate, List<LineInput> lines, List<FieldViolation> violations) {
        List<Computed> computed = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            LineInput line = lines.get(i);
            String path = "lines[" + i + "].";
            int before = violations.size();
            if (line.quantity().signum() <= 0
                    || line.quantity().stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
                violations.add(new FieldViolation(path + "quantity", "Số lượng lớn hơn 0, tối đa bốn chữ số lẻ."));
            }
            BigDecimal discount = line.discountPercent() == null ? BigDecimal.ZERO : line.discountPercent();
            if (discount.signum() < 0
                    || discount.compareTo(BigDecimal.valueOf(100)) > 0
                    || discount.stripTrailingZeros().scale() > Amounts.QUANTITY_SCALE) {
                violations.add(new FieldViolation(
                        path + "discountPercent", "Chiết khấu là phần trăm từ 0 đến 100, tối đa bốn chữ số lẻ."));
            }
            ItemInfo item = masterData.item(line.itemId()).orElse(null);
            if (item == null) {
                violations.add(new FieldViolation(path + "itemId", "Không có mặt hàng này."));
                continue;
            }
            if (!item.active()) {
                violations.add(new FieldViolation(path + "itemId", "Mặt hàng " + item.code() + " đã ngừng dùng."));
            }
            if (!item.stocked()) {
                violations.add(new FieldViolation(
                        path + "itemId",
                        "Dịch vụ " + item.code() + " không bán qua đơn bán hàng hóa (làm ở lát sau)."));
            }
            BigDecimal factor =
                    masterData.uomFactor(line.itemId(), line.uomId()).orElse(null);
            BigDecimal baseQuantity = BigDecimal.ZERO;
            if (factor == null) {
                violations.add(new FieldViolation(
                        path + "uomId", "Đơn vị tính không quy đổi được về đơn vị cơ sở của " + item.code() + "."));
            } else {
                baseQuantity = Amounts.quantity(line.quantity().multiply(factor));
                if (baseQuantity.signum() <= 0 && line.quantity().signum() > 0) {
                    violations.add(new FieldViolation(path + "quantity", "Số lượng quy đổi về đơn vị cơ sở bằng 0."));
                }
            }
            BigDecimal unitPrice = line.unitPrice();
            if (unitPrice == null) {
                unitPrice = lookup.suggested(customerId, line.itemId(), line.uomId(), docDate)
                        .map(PriceLookup.SuggestedPrice::unitPrice)
                        .orElse(null);
                if (unitPrice == null) {
                    violations.add(new FieldViolation(
                            path + "unitPrice",
                            "Không có bảng giá nào cho " + item.code() + " ở ngày chứng từ: nhập đơn giá."));
                }
            } else if (unitPrice.signum() < 0 || unitPrice.stripTrailingZeros().scale() > Amounts.UNIT_PRICE_SCALE) {
                violations.add(new FieldViolation(path + "unitPrice", "Đơn giá không âm, tối đa bốn chữ số lẻ."));
            }
            if (violations.size() > before || unitPrice == null) {
                continue;
            }
            BigDecimal gross = Amounts.lineAmount(line.quantity(), unitPrice);
            BigDecimal amount = gross.subtract(Amounts.vndPercentOf(gross, discount));
            BigDecimal rate = masterData.vatRate(item.vatCategory(), docDate);
            computed.add(new Computed(
                    line.itemId(),
                    line.uomId(),
                    line.quantity(),
                    baseQuantity,
                    unitPrice,
                    discount,
                    amount,
                    item.vatCategory(),
                    rate,
                    Amounts.vndPercentOf(amount, rate)));
        }
        return computed;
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
