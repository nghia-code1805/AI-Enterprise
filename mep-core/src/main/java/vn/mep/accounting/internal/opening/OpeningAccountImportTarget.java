package vn.mep.accounting.internal.opening;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.ImportColumn;

/** Mẫu nhập số dư tài khoản loại 1–4 (ADR 0045): mỗi dòng một tài khoản, một bên. Dòng 131/331 là tổng, chi tiết ở mẫu công nợ. */
@Component
class OpeningAccountImportTarget extends OpeningImportTarget<OpeningBalance.AccountBalance> {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn(
                    "account_code",
                    true,
                    "Số hiệu tài khoản loại 1 đến 4 (danh mục TT99 hoặc tài khoản chi tiết)",
                    "1121"),
            new ImportColumn(
                    "debit", false, "Số dư Nợ, số VND nguyên, không dấu phân cách (bỏ trống là 0)", "250000000"),
            new ImportColumn("credit", false, "Số dư Có, số VND nguyên (đúng một bên khác 0)", ""),
            new ImportColumn("description", false, "Diễn giải", "Tiền gửi ngân hàng chuyển sang"));

    private final OpeningBalanceService service;

    OpeningAccountImportTarget(OpeningBalanceRepository documents, OpeningBalanceService service) {
        super(documents);
        this.service = service;
    }

    @Override
    public String kind() {
        return "OPENING_ACCOUNT";
    }

    @Override
    public String displayName() {
        return "Số dư đầu kỳ: số dư tài khoản";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    Parser<OpeningBalance.AccountBalance> parser(LocalDate conversionDate) {
        SeenKeys codes = new SeenKeys();
        return row -> {
            String code = row.text("account_code", 20);
            BigDecimal debit = row.amount("debit");
            BigDecimal credit = row.amount("credit");
            String description = row.optionalText("description", 1000);
            if (code == null || debit == null || credit == null) {
                return null;
            }
            String account = OpeningRules.normalize(code);
            if (!OpeningRules.isBalanceSheetAccount(account)) {
                row.issue("account_code", "chỉ nhập số dư tài khoản loại 1 đến 4");
            }
            Integer same = codes.record(account, row.rowNo());
            if (same != null) {
                row.issue("account_code", "trùng tài khoản với dòng " + same);
            }
            String side = OpeningRules.sideProblem(debit, credit);
            if (side != null) {
                row.issue("debit", side);
            }
            return row.ok() ? new OpeningBalance.AccountBalance(account, debit, credit, description) : null;
        };
    }

    @Override
    void save(List<OpeningBalance.AccountBalance> lines) {
        service.replaceAccounts(lines);
    }
}
