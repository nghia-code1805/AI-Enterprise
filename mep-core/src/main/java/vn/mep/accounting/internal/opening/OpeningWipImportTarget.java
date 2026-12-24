package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.manufacturing.ManufacturingApi;
import vn.mep.platform.kernel.ImportColumn;

/**
 * Mẫu nhập chi phí dở dang đầu kỳ (thiết kế GĐ 3 mục 10): mỗi dòng một lệnh đang làm đã nhập ở mẫu {@code OPENING_PRODUCTION_ORDER} và đã
 * duyệt, chi phí chia nguyên vật liệu, nhân công, chung.
 */
@Component
class OpeningWipImportTarget extends OpeningImportTarget<OpeningBalance.WipItem> {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("order_no", true, "Số lệnh ở sổ cũ, đã nhập và đã duyệt trên hệ thống", "LSX-0125"),
            new ImportColumn("account_code", true, "Tài khoản 154…", "154"),
            new ImportColumn("material_amount", false, "Chi phí nguyên vật liệu, số VND nguyên, trống là 0", "5000000"),
            new ImportColumn("labor_amount", false, "Chi phí nhân công, số VND nguyên, trống là 0", "1200000"),
            new ImportColumn("overhead_amount", false, "Chi phí sản xuất chung, số VND nguyên, trống là 0", "800000"));

    private final OpeningBalanceService service;
    private final ManufacturingApi manufacturing;

    OpeningWipImportTarget(
            OpeningBalanceRepository documents, OpeningBalanceService service, ManufacturingApi manufacturing) {
        super(documents);
        this.service = service;
        this.manufacturing = manufacturing;
    }

    @Override
    public String kind() {
        return "OPENING_WIP";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: chi phí dở dang theo lệnh";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    Parser<OpeningBalance.WipItem> parser(LocalDate conversionDate) {
        CodeLookup<UUID> orders = new CodeLookup<>(manufacturing::orderIdByOpeningRef);
        SeenKeys refs = new SeenKeys();
        return row -> {
            String ref = row.text("order_no", 50);
            String account = row.text("account_code", 20);
            BigDecimal material = row.amount("material_amount");
            BigDecimal labor = row.amount("labor_amount");
            BigDecimal overhead = row.amount("overhead_amount");
            if (ref == null || account == null || material == null || labor == null || overhead == null) {
                return null;
            }
            Integer same = refs.record(ref, row.rowNo());
            if (same != null) {
                row.issue("order_no", "trùng lệnh với dòng " + same);
            }
            UUID order = orders.find(ref, row, "order_no", "lệnh đang làm đầu kỳ đã duyệt");
            if (order == null) {
                return null;
            }
            OpeningBalance.WipItem item =
                    new OpeningBalance.WipItem(order, OpeningRules.normalize(account), material, labor, overhead);
            report(row, OpeningRules.wipProblems(item));
            return row.ok() ? item : null;
        };
    }

    @Override
    void save(List<OpeningBalance.WipItem> lines) {
        service.replaceWipItems(lines);
    }
}
