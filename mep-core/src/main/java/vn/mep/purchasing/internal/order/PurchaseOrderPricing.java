package vn.mep.purchasing.internal.order;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.purchasing.internal.ItemLines;

/**
 * Kiểm và tính dòng đơn mua: thành tiền = số lượng × đơn giá − chiết khấu, không âm; thuế suất tra theo loại thuế GTGT của mặt hàng ở
 * ngày đơn. Dùng chung cho đơn lập tay và mẫu nhập đơn đang dở đầu kỳ. Gọi trong transaction của người gọi.
 */
@Component
class PurchaseOrderPricing {

    private final MasterDataApi masterData;

    PurchaseOrderPricing(MasterDataApi masterData) {
        this.masterData = masterData;
    }

    /** Lỗi thêm vào {@code violations} theo đường dẫn {@code lines[i].…}; dòng lỗi không có trong kết quả. */
    List<PurchaseOrderLine.Content> compute(
            LocalDate docDate, List<PurchaseOrderService.LineInput> inputs, List<FieldViolation> violations) {
        List<PurchaseOrderLine.Content> lines = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            PurchaseOrderService.LineInput line = inputs.get(i);
            String path = "lines[" + i + "].";
            int before = violations.size();
            ItemLines.Checked item =
                    ItemLines.check(masterData, path, line.itemId(), line.uomId(), line.quantity(), violations);
            LocalDate expected = line.expectedDate();
            if (expected != null && expected.isBefore(docDate)) {
                violations.add(
                        new FieldViolation(path + "expectedDate", "Ngày nhận dự kiến không trước ngày đơn mua."));
            }
            BigDecimal discount = line.discountAmount() == null ? BigDecimal.ZERO : line.discountAmount();
            if (line.unitPrice().signum() < 0
                    || line.unitPrice().stripTrailingZeros().scale() > Amounts.UNIT_PRICE_SCALE) {
                violations.add(new FieldViolation(path + "unitPrice", "Đơn giá không âm, tối đa bốn chữ số lẻ."));
            }
            if (discount.signum() < 0 || discount.stripTrailingZeros().scale() > 0) {
                violations.add(new FieldViolation(path + "discountAmount", "Chiết khấu là số VND nguyên không âm."));
            }
            if (item == null || violations.size() > before) {
                continue;
            }
            BigDecimal gross = Amounts.lineAmount(line.quantity(), line.unitPrice());
            BigDecimal amount = gross.subtract(discount);
            if (amount.signum() < 0) {
                violations.add(new FieldViolation(path + "discountAmount", "Chiết khấu vượt thành tiền của dòng."));
                continue;
            }
            BigDecimal rate = masterData.vatRate(item.item().vatCategory(), docDate);
            lines.add(new PurchaseOrderLine.Content(
                    line.itemId(),
                    line.uomId(),
                    line.quantity(),
                    item.baseQuantity(),
                    line.unitPrice(),
                    discount,
                    amount,
                    item.item().vatCategory(),
                    rate,
                    Amounts.vndPercentOf(amount, rate),
                    expected));
        }
        return lines;
    }
}
