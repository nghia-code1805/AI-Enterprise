package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Mẫu nhập thẻ TSCĐ đầu kỳ (ADR 0045): nguyên giá, hao mòn lũy kế đến cuối ngày trước ngày chuyển đổi và số tháng còn khấu hao;
 * khấu hao bắt đầu từ tháng chuyển đổi, chia đều phần còn lại.
 */
@Component
class OpeningAssetImportTarget extends OpeningImportTarget<OpeningBalance.Asset> {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã thẻ, duy nhất, tối đa 30 ký tự", "TS-001"),
            new ImportColumn("name", true, "Tên tài sản, tối đa 200 ký tự", "Máy cưa CNC"),
            new ImportColumn("org_unit_code", true, "Mã đơn vị (bộ phận) sử dụng", "XUONG-1"),
            new ImportColumn("asset_account", true, "Tài khoản nguyên giá 211… hoặc 213…", "2112"),
            new ImportColumn("accumulated_account", true, "Tài khoản hao mòn 214…", "2141"),
            new ImportColumn("expense_account", true, "Tài khoản chi phí khấu hao 627…, 641…, 642…", "6274"),
            new ImportColumn("original_cost", true, "Nguyên giá, số VND nguyên", "600000000"),
            new ImportColumn(
                    "accumulated_depreciation", false, "Hao mòn lũy kế, số VND nguyên (bỏ trống là 0)", "150000000"),
            new ImportColumn(
                    "remaining_months",
                    true,
                    "Số tháng còn khấu hao kể từ tháng chuyển đổi (0 khi đã khấu hao hết)",
                    "45"),
            new ImportColumn(
                    "in_service_date", true, "Ngày đưa vào sử dụng yyyy-mm-dd, trước ngày chuyển đổi", "2024-04-10"));

    private final OpeningBalanceService service;
    private final OrgUnitDirectory orgUnits;

    OpeningAssetImportTarget(
            OpeningBalanceRepository documents, OpeningBalanceService service, OrgUnitDirectory orgUnits) {
        super(documents);
        this.service = service;
        this.orgUnits = orgUnits;
    }

    @Override
    public String kind() {
        return "OPENING_FIXED_ASSET";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: thẻ tài sản cố định";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    Parser<OpeningBalance.Asset> parser(LocalDate conversionDate) {
        CodeLookup<UUID> units = new CodeLookup<>(orgUnits::idByCode);
        SeenKeys codes = new SeenKeys();
        return row -> {
            String code = row.text("code", 30);
            String name = row.text("name", 200);
            String unitCode = row.text("org_unit_code", 50);
            String assetAccount = row.text("asset_account", 20);
            String accumulatedAccount = row.text("accumulated_account", 20);
            String expenseAccount = row.text("expense_account", 20);
            BigDecimal cost = row.amount("original_cost");
            BigDecimal accumulated = row.amount("accumulated_depreciation");
            Integer months = row.integer("remaining_months", 0, OpeningRules.MAX_MONTHS);
            LocalDate inService = row.date("in_service_date", true);
            if (code == null
                    || name == null
                    || unitCode == null
                    || assetAccount == null
                    || accumulatedAccount == null
                    || expenseAccount == null
                    || cost == null
                    || accumulated == null
                    || months == null
                    || inService == null) {
                return null;
            }
            UUID unit = units.find(unitCode, row, "org_unit_code", "đơn vị");
            Integer same = codes.record(code, row.rowNo());
            if (same != null) {
                row.issue("code", "trùng mã thẻ với dòng " + same);
            }
            if (unit == null) {
                return null;
            }
            OpeningBalance.Asset asset = new OpeningBalance.Asset(
                    code,
                    name,
                    unit,
                    OpeningRules.normalize(assetAccount),
                    OpeningRules.normalize(accumulatedAccount),
                    OpeningRules.normalize(expenseAccount),
                    cost,
                    accumulated,
                    months,
                    inService);
            report(row, OpeningRules.assetProblems(asset, conversionDate));
            return row.ok() ? asset : null;
        };
    }

    @Override
    void save(List<OpeningBalance.Asset> lines) {
        service.replaceAssets(lines);
    }
}
