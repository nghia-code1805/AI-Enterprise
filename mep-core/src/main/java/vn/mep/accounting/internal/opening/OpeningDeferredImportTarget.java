package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Mẫu nhập thẻ chi phí chờ phân bổ đầu kỳ (ADR 0045): số còn lại chưa phân bổ và số tháng còn lại; phân bổ từ tháng chuyển đổi.
 */
@Component
class OpeningDeferredImportTarget extends OpeningImportTarget<OpeningBalance.DeferredItem> {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã thẻ, duy nhất, tối đa 30 ký tự", "CP-001"),
            new ImportColumn("name", true, "Tên khoản chi phí, tối đa 200 ký tự", "Tiền thuê kho trả trước"),
            new ImportColumn("org_unit_code", true, "Mã đơn vị (bộ phận) chịu chi phí", "KHO-1"),
            new ImportColumn("deferred_account", true, "Tài khoản 242…", "242"),
            new ImportColumn("expense_account", true, "Tài khoản chi phí 627…, 641…, 642…", "6417"),
            new ImportColumn("remaining_amount", true, "Số còn lại chưa phân bổ, số VND nguyên", "36000000"),
            new ImportColumn("remaining_periods", true, "Số tháng còn phân bổ kể từ tháng chuyển đổi", "6"));

    private final OpeningBalanceService service;
    private final OrgUnitDirectory orgUnits;

    OpeningDeferredImportTarget(
            OpeningBalanceRepository documents, OpeningBalanceService service, OrgUnitDirectory orgUnits) {
        super(documents);
        this.service = service;
        this.orgUnits = orgUnits;
    }

    @Override
    public String kind() {
        return "OPENING_DEFERRED_EXPENSE";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: chi phí chờ phân bổ";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    Parser<OpeningBalance.DeferredItem> parser(LocalDate conversionDate) {
        CodeLookup<UUID> units = new CodeLookup<>(orgUnits::idByCode);
        SeenKeys codes = new SeenKeys();
        return row -> {
            String code = row.text("code", 30);
            String name = row.text("name", 200);
            String unitCode = row.text("org_unit_code", 50);
            String deferredAccount = row.text("deferred_account", 20);
            String expenseAccount = row.text("expense_account", 20);
            BigDecimal remaining = row.amount("remaining_amount");
            Integer periods = row.integer("remaining_periods", 1, OpeningRules.MAX_MONTHS);
            if (code == null
                    || name == null
                    || unitCode == null
                    || deferredAccount == null
                    || expenseAccount == null
                    || remaining == null
                    || periods == null) {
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
            OpeningBalance.DeferredItem item = new OpeningBalance.DeferredItem(
                    code,
                    name,
                    unit,
                    OpeningRules.normalize(deferredAccount),
                    OpeningRules.normalize(expenseAccount),
                    remaining,
                    periods);
            report(row, OpeningRules.deferredProblems(item));
            return row.ok() ? item : null;
        };
    }

    @Override
    void save(List<OpeningBalance.DeferredItem> lines) {
        service.replaceDeferredItems(lines);
    }
}
