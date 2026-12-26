package vn.mep.purchasing.internal;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import vn.mep.inventory.InventoryApi;
import vn.mep.inventory.events.GroupAmounts;
import vn.mep.platform.kernel.PostableEvent;
import vn.mep.purchasing.events.PurchaseRevalued;

/**
 * Phần giá trị hàng mà một chứng từ mua làm đổi: vào tồn theo nhóm hạch toán và vào 632 (hàng đã xuất), có dấu. Sự kiện hạch toán không
 * mang số âm nên mỗi chiều đọc riêng.
 */
public record ValueChange(Map<String, BigDecimal> stockByGroup, BigDecimal issued) {

    public static final ValueChange NONE = new ValueChange(Map.of(), BigDecimal.ZERO);

    public ValueChange {
        stockByGroup = Map.copyOf(stockByGroup);
    }

    public static ValueChange of(String group, BigDecimal stock, BigDecimal issued) {
        return new ValueChange(Map.of(group, stock), issued);
    }

    public static ValueChange of(Iterable<InventoryApi.CostAdjusted> adjusted) {
        ValueChange total = NONE;
        for (InventoryApi.CostAdjusted line : adjusted) {
            total = total.plus(of(line.accountingGroup().name(), line.stockAmount(), line.issuedAmount()));
        }
        return total;
    }

    public ValueChange plus(ValueChange other) {
        Map<String, BigDecimal> sum = new HashMap<>(stockByGroup);
        other.stockByGroup.forEach((group, amount) -> sum.merge(group, amount, BigDecimal::add));
        return new ValueChange(sum, issued.add(other.issued));
    }

    public GroupAmounts stockIncrease() {
        return side(1);
    }

    public GroupAmounts stockDecrease() {
        return side(-1);
    }

    public BigDecimal cogsIncrease() {
        return issued.max(BigDecimal.ZERO);
    }

    public BigDecimal cogsDecrease() {
        return issued.negate().max(BigDecimal.ZERO);
    }

    public boolean isZero() {
        return issued.signum() == 0 && stockByGroup.values().stream().allMatch(amount -> amount.signum() == 0);
    }

    /** Bút toán chia lại của phiếu đảo {@code reversal}; chỉ gọi khi {@code this} là chênh lệch hai lần chia, tổng bằng 0. */
    public PurchaseRevalued revaluationOf(PostableEvent reversal) {
        return new PurchaseRevalued(
                PurchaseRevalued.DOCUMENT_TYPE,
                reversal.documentId(),
                reversal.docNo(),
                reversal.docDate(),
                reversal.orgUnitId(),
                stockIncrease(),
                stockDecrease(),
                cogsIncrease(),
                cogsDecrease());
    }

    private GroupAmounts side(int sign) {
        Map<String, BigDecimal> amounts = new HashMap<>();
        stockByGroup.forEach((group, amount) -> {
            if (amount.signum() == sign) {
                amounts.put(group, amount.abs());
            }
        });
        return GroupAmounts.of(amounts);
    }
}
