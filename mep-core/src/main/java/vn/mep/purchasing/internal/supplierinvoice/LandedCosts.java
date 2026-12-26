package vn.mep.purchasing.internal.supplierinvoice;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Shares;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLineRepository;

/**
 * Chia chi phí mua hàng của một dòng dịch vụ cho các lần nhận (ADR 0068, bổ sung lát 2 mục 7). Trọng số là phần hàng còn giữ (đã nhận trừ đã
 * trả), vì hàng đã trả không còn gánh chi phí.
 */
@Component
class LandedCosts {

    private final GoodsReceiptLineRepository receiptLines;
    private final MasterDataApi masterData;

    LandedCosts(GoodsReceiptLineRepository receiptLines, MasterDataApi masterData) {
        this.receiptLines = receiptLines;
        this.masterData = masterData;
    }

    /**
     * Các phần của dòng ở {@code path}; vi phạm ghi vào {@code violations}. {@code locked} là dòng nhận hàng đã khóa (lúc duyệt); trống thì đọc
     * thường.
     */
    List<LandedCostAllocation.Content> allocate(
            String path,
            SupplierInvoiceService.ServiceInput input,
            UUID orgUnitId,
            Map<UUID, GoodsReceiptLine> locked,
            List<FieldViolation> violations) {
        int before = violations.size();
        if (input.expenseAccount() != null || input.expenseOrgUnitId() != null) {
            violations.add(new FieldViolation(
                    path + "expenseAccount",
                    "Chi phí mua hàng vào giá trị hàng, không có tài khoản và đơn vị chịu chi phí."));
        }
        List<SupplierInvoiceService.AllocationInput> parts = input.allocations();
        if (parts.isEmpty()) {
            violations.add(new FieldViolation(path + "allocations", "Chọn ít nhất một lần nhận hàng để chia chi phí."));
        }
        List<GoodsReceiptLine> receipts = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < parts.size(); i++) {
            UUID receiptId = parts.get(i).receiptLineId();
            String problem = null;
            GoodsReceiptLine receipt = locked.containsKey(receiptId)
                    ? locked.get(receiptId)
                    : receiptLines.findById(receiptId).orElse(null);
            if (receipt == null) {
                problem = "Không có dòng nhận hàng này.";
            } else if (!seen.add(receiptId)) {
                problem = "Lần nhận đã có ở phần khác.";
            } else if (receipt.isReversed()) {
                problem = "Phiếu nhập của lần nhận này đã bị đảo.";
            } else if (!receipt.getOrgUnitId().equals(orgUnitId)) {
                problem = "Lần nhận thuộc kho của đơn vị khác với đơn vị của hóa đơn.";
            } else if (receipt.returnableQuantity().signum() == 0) {
                problem = "Lần nhận đã trả hết cho nhà cung cấp.";
            } else {
                receipts.add(receipt);
            }
            if (problem != null) {
                violations.add(new FieldViolation(path + "allocations[" + i + "].receiptLineId", problem));
            }
        }
        if (violations.size() == before && input.basis() == LandedCostBasis.QUANTITY && !sameBaseUom(receipts)) {
            violations.add(new FieldViolation(
                    path + "basis",
                    "Chia theo số lượng chỉ được khi mọi mặt hàng cùng đơn vị cơ sở; hãy chia theo giá trị."));
        }
        if (violations.size() > before) {
            return List.of();
        }
        List<BigDecimal> amounts = amounts(path, input, receipts, violations);
        List<LandedCostAllocation.Content> contents = new ArrayList<>();
        for (int i = 0; i < amounts.size(); i++) {
            GoodsReceiptLine receipt = receipts.get(i);
            contents.add(new LandedCostAllocation.Content(
                    receipt.requireId(), receipt.getStockMoveLineId(), receipt.getItemId(), amounts.get(i)));
        }
        return contents;
    }

    /** Tiền từng phần: để trống cả thì chia hết từng đồng, nhập thì phải đủ và cộng đúng bằng tiền của dòng. Trống khi có vi phạm. */
    private static List<BigDecimal> amounts(
            String path,
            SupplierInvoiceService.ServiceInput input,
            List<GoodsReceiptLine> receipts,
            List<FieldViolation> violations) {
        List<@Nullable BigDecimal> entered = new ArrayList<>();
        input.allocations().forEach(part -> entered.add(part.amount()));
        List<BigDecimal> amounts = new ArrayList<>();
        if (entered.stream().allMatch(amount -> amount == null)) {
            List<BigDecimal> weights = receipts.stream()
                    .map(receipt -> input.basis() == LandedCostBasis.QUANTITY
                            ? receipt.returnableQuantity()
                            : receipt.keptProvisional())
                    .toList();
            if (weights.stream().allMatch(weight -> weight.signum() == 0)) {
                violations.add(new FieldViolation(
                        path + "basis",
                        "Các lần nhận có giá tạm bằng 0; hãy chia theo số lượng hoặc nhập tiền từng phần."));
                return List.of();
            }
            amounts.addAll(Shares.split(Amounts.vnd(input.amount()), weights));
        } else {
            for (BigDecimal amount : entered) {
                if (amount == null || amount.stripTrailingZeros().scale() > 0) {
                    violations.add(new FieldViolation(
                            path + "allocations", "Nhập tiền (VND nguyên) cho mọi phần, hoặc để trống mọi phần."));
                    return List.of();
                }
                amounts.add(amount);
            }
            BigDecimal total = amounts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (total.compareTo(input.amount()) != 0) {
                violations.add(new FieldViolation(
                        path + "allocations",
                        "Tổng các phần là " + total.toPlainString() + ", phải bằng tiền của dòng "
                                + input.amount().toPlainString() + "."));
                return List.of();
            }
        }
        if (amounts.stream().anyMatch(amount -> amount.signum() <= 0)) {
            violations.add(new FieldViolation(
                    path + "allocations", "Mỗi phần phải lớn hơn 0; bỏ lần nhận không gánh chi phí."));
            return List.of();
        }
        return amounts;
    }

    private boolean sameBaseUom(List<GoodsReceiptLine> receipts) {
        return receipts.stream()
                        .map(receipt -> masterData
                                .item(receipt.getItemId())
                                .orElseThrow(() ->
                                        new IllegalStateException("Không có mặt hàng " + receipt.getItemId() + "."))
                                .baseUomId())
                        .distinct()
                        .count()
                == 1;
    }
}
