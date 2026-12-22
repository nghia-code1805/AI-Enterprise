package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.accounting.internal.gl.PartnerType;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.ImportColumn;

/**
 * Mẫu nhập công nợ đầu kỳ theo từng hóa đơn còn mở (ADR 0045): 131 theo mã khách hàng, 331 theo mã nhà cung cấp; còn phải thu ở bên
 * Nợ, còn phải trả ở bên Có (tiền ứng trước ở bên ngược lại). Đối tượng còn dùng được hay không kiểm lúc trình.
 */
@Component
class OpeningOpenItemImportTarget extends OpeningImportTarget<OpeningBalance.OpenItem> {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("account_code", true, "Tài khoản 131… (khách hàng) hoặc 331… (nhà cung cấp)", "131"),
            new ImportColumn("partner_code", true, "Mã khách hàng (131) hoặc mã nhà cung cấp (331)", "KH-001"),
            new ImportColumn("invoice_no", true, "Số hóa đơn hoặc chứng từ gốc, tối đa 30 ký tự", "HD-2025-0912"),
            new ImportColumn(
                    "invoice_date",
                    true,
                    "Ngày hóa đơn yyyy-mm-dd, trước ngày chuyển đổi (ô Excel để dạng văn bản)",
                    "2025-12-15"),
            new ImportColumn("due_date", false, "Hạn thanh toán yyyy-mm-dd", "2026-01-14"),
            new ImportColumn("debit", false, "Số còn mở bên Nợ, số VND nguyên", "33000000"),
            new ImportColumn("credit", false, "Số còn mở bên Có, số VND nguyên (đúng một bên khác 0)", ""),
            new ImportColumn("description", false, "Diễn giải", ""));

    private final OpeningBalanceService service;
    private final MasterDataApi masterData;

    OpeningOpenItemImportTarget(
            OpeningBalanceRepository documents, OpeningBalanceService service, MasterDataApi masterData) {
        super(documents);
        this.service = service;
        this.masterData = masterData;
    }

    @Override
    public String kind() {
        return "OPENING_OPEN_ITEM";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: công nợ theo hóa đơn";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    Parser<OpeningBalance.OpenItem> parser(LocalDate conversionDate) {
        CodeLookup<UUID> customers = new CodeLookup<>(masterData::customerIdByCode);
        CodeLookup<UUID> suppliers = new CodeLookup<>(masterData::supplierIdByCode);
        SeenKeys invoices = new SeenKeys();
        return row -> {
            String code = row.text("account_code", 20);
            String partnerCode = row.text("partner_code", 50);
            String invoiceNo = row.text("invoice_no", 30);
            LocalDate invoiceDate = row.date("invoice_date", true);
            LocalDate dueDate = row.date("due_date", false);
            BigDecimal debit = row.amount("debit");
            BigDecimal credit = row.amount("credit");
            String description = row.optionalText("description", 1000);
            if (code == null
                    || partnerCode == null
                    || invoiceNo == null
                    || invoiceDate == null
                    || debit == null
                    || credit == null) {
                return null;
            }
            String account = OpeningRules.normalize(code);
            PartnerType type = OpeningRules.partnerOf(account);
            UUID partner = null;
            if (type == null) {
                row.issue("account_code", "công nợ theo hóa đơn chỉ cho tài khoản 131 hoặc 331");
            } else if (type == PartnerType.CUSTOMER) {
                partner = customers.find(partnerCode, row, "partner_code", "khách hàng");
            } else {
                partner = suppliers.find(partnerCode, row, "partner_code", "nhà cung cấp");
            }
            Integer same = invoices.record(account + "|" + partnerCode + "|" + invoiceNo, row.rowNo());
            if (same != null) {
                row.issue("invoice_no", "trùng hóa đơn của cùng đối tượng với dòng " + same);
            }
            if (!invoiceDate.isBefore(conversionDate)) {
                row.issue("invoice_date", "phải trước ngày chuyển đổi " + conversionDate);
            }
            if (dueDate != null && dueDate.isBefore(invoiceDate)) {
                row.issue("due_date", "không được trước ngày hóa đơn");
            }
            String side = OpeningRules.sideProblem(debit, credit);
            if (side != null) {
                row.issue("debit", side);
            }
            if (!row.ok() || type == null || partner == null) {
                return null;
            }
            return new OpeningBalance.OpenItem(
                    account, type, partner, invoiceNo, invoiceDate, dueDate, debit, credit, description);
        };
    }

    @Override
    void save(List<OpeningBalance.OpenItem> lines) {
        service.replaceOpenItems(lines);
    }
}
