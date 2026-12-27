package vn.mep.purchasing.internal.supplierinvoice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.OrgUnitDirectory;
import vn.mep.purchasing.internal.PurchasingErrorCode;
import vn.mep.purchasing.internal.receipt.GoodsReceiptLine;

/**
 * Kiểm và dựng dòng của hóa đơn mua không qua kho: dịch vụ (PUR-SVC) và tài sản cố định (FA-ACQ), thiết kế GĐ 2 mục 5.3. Tài khoản kiểm
 * theo nhóm số hiệu như chứng từ ghi tăng của kế toán (ADR 0038); tài khoản có hạch toán được hay không do bộ hạch toán kiểm, vì mua hàng
 * không gọi kế toán.
 */
@Component
class DirectInvoiceLines {

    private static final int MAX_LIFE_MONTHS = 1200;
    /** Tài khoản chi phí khấu hao của thẻ tài sản. */
    private static final String[] DEPRECIATION = {"627", "641", "642"};

    /** Tài khoản của dòng dịch vụ: thêm 811 cho chi phí thanh lý, nhượng bán tài sản (ADR 0070). */
    private static final String[] SERVICE = {"627", "641", "642", "811"};

    private final MasterDataApi masterData;
    private final OrgUnitDirectory orgUnits;
    private final LandedCosts landedCosts;

    DirectInvoiceLines(MasterDataApi masterData, OrgUnitDirectory orgUnits, LandedCosts landedCosts) {
        this.masterData = masterData;
        this.orgUnits = orgUnits;
        this.landedCosts = landedCosts;
    }

    /** @throws BusinessException {@code INVOICE_INVALID} */
    List<SupplierInvoiceServiceLine.Content> services(
            List<SupplierInvoiceService.ServiceInput> inputs,
            UUID orgUnitId,
            LocalDate invoiceDate,
            Map<UUID, GoodsReceiptLine> locked) {
        List<FieldViolation> violations = new ArrayList<>();
        List<List<LandedCostAllocation.Content>> allocations = new ArrayList<>();
        if (inputs.isEmpty()) {
            violations.add(new FieldViolation("serviceLines", "Hóa đơn dịch vụ cần ít nhất một dòng."));
        }
        for (int i = 0; i < inputs.size(); i++) {
            SupplierInvoiceService.ServiceInput input = inputs.get(i);
            String path = "serviceLines[" + i + "].";
            requireText(violations, path + "description", input.description(), 500, "Diễn giải");
            requireAmount(violations, path + "amount", input.amount());
            if (input.purpose() == ServiceLinePurpose.LANDED_COST) {
                allocations.add(landedCosts.allocate(path, input, orgUnitId, locked, violations));
                continue;
            }
            allocations.add(List.of());
            String account = input.expenseAccount();
            requireAccount(violations, path + "expenseAccount", account == null ? "" : account, "Chi phí", SERVICE);
            UUID expenseOrgUnitId = input.expenseOrgUnitId();
            if (expenseOrgUnitId == null) {
                violations.add(new FieldViolation(path + "expenseOrgUnitId", "Chọn đơn vị chịu chi phí."));
            } else {
                requireOrgUnit(violations, path + "expenseOrgUnitId", expenseOrgUnitId);
            }
            if (!input.allocations().isEmpty()) {
                violations.add(new FieldViolation(
                        path + "allocations", "Chỉ dòng chi phí mua hàng (LANDED_COST) mới chia cho lần nhận."));
            }
        }
        requireNone(violations);
        List<SupplierInvoiceServiceLine.Content> contents = new ArrayList<>();
        for (int i = 0; i < inputs.size(); i++) {
            SupplierInvoiceService.ServiceInput input = inputs.get(i);
            boolean landed = input.purpose() == ServiceLinePurpose.LANDED_COST;
            String account = input.expenseAccount();
            BigDecimal rate = masterData.vatRate(input.vatCategory(), invoiceDate);
            contents.add(new SupplierInvoiceServiceLine.Content(
                    input.description().strip(),
                    input.purpose(),
                    account == null ? null : account.strip(),
                    input.expenseOrgUnitId(),
                    landed ? input.basis() : null,
                    allocations.get(i),
                    input.amount(),
                    input.vatCategory(),
                    rate,
                    Amounts.vndPercentOf(input.amount(), rate)));
        }
        return contents;
    }

    /** @throws BusinessException {@code INVOICE_INVALID} */
    List<SupplierInvoiceAssetLine.Content> assets(
            List<SupplierInvoiceService.AssetInput> inputs, LocalDate invoiceDate) {
        List<FieldViolation> violations = new ArrayList<>();
        if (inputs.isEmpty()) {
            violations.add(new FieldViolation("assetLines", "Hóa đơn mua tài sản cần ít nhất một tài sản."));
        }
        for (int i = 0; i < inputs.size(); i++) {
            SupplierInvoiceService.AssetInput input = inputs.get(i);
            String path = "assetLines[" + i + "].";
            requireText(violations, path + "assetName", input.assetName(), 200, "Tên tài sản");
            requireOrgUnit(violations, path + "assetOrgUnitId", input.assetOrgUnitId());
            requireAccount(violations, path + "assetAccount", input.assetAccount(), "Nguyên giá", "211", "213");
            requireAccount(violations, path + "accumulatedAccount", input.accumulatedAccount(), "Hao mòn", "214");
            requireAccount(
                    violations, path + "expenseAccount", input.expenseAccount(), "Chi phí khấu hao", DEPRECIATION);
            if (input.usefulLifeMonths() < 1 || input.usefulLifeMonths() > MAX_LIFE_MONTHS) {
                violations.add(new FieldViolation(
                        path + "usefulLifeMonths", "Số tháng sử dụng từ 1 đến " + MAX_LIFE_MONTHS + "."));
            }
            requireAmount(violations, path + "amount", input.amount());
        }
        requireNone(violations);
        return inputs.stream()
                .map(input -> {
                    BigDecimal rate = masterData.vatRate(input.vatCategory(), invoiceDate);
                    return new SupplierInvoiceAssetLine.Content(
                            input.assetName().strip(),
                            input.assetOrgUnitId(),
                            input.assetAccount().strip(),
                            input.accumulatedAccount().strip(),
                            input.expenseAccount().strip(),
                            input.usefulLifeMonths(),
                            input.inServiceDate(),
                            input.amount(),
                            input.vatCategory(),
                            rate,
                            Amounts.vndPercentOf(input.amount(), rate));
                })
                .toList();
    }

    private static void requireNone(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(PurchasingErrorCode.INVOICE_INVALID, "Hóa đơn mua không hợp lệ.", violations);
        }
    }

    private static void requireText(
            List<FieldViolation> violations, String field, String value, int maxLength, String label) {
        int length = value.strip().length();
        if (length == 0 || length > maxLength) {
            violations.add(new FieldViolation(field, label + " từ 1 đến " + maxLength + " ký tự."));
        }
    }

    private static void requireAmount(List<FieldViolation> violations, String field, BigDecimal amount) {
        if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > 0) {
            violations.add(new FieldViolation(field, "Tiền trước thuế là số VND nguyên dương."));
        }
    }

    private void requireOrgUnit(List<FieldViolation> violations, String field, UUID orgUnitId) {
        if (!orgUnits.existsActive(orgUnitId)) {
            violations.add(new FieldViolation(field, "Đơn vị đã ngừng dùng hoặc không có trong doanh nghiệp."));
        }
    }

    private static void requireAccount(
            List<FieldViolation> violations, String field, String account, String label, String... prefixes) {
        String code = account.strip();
        for (String prefix : prefixes) {
            if (code.startsWith(prefix) && code.length() <= 20) {
                return;
            }
        }
        violations.add(new FieldViolation(
                field, label + " phải là tài khoản bắt đầu bằng " + String.join(", ", prefixes) + "."));
    }
}
