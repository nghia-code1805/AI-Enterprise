package vn.mep.masterdata.internal.importing;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.internal.partner.CustomerRepository;
import vn.mep.masterdata.internal.partner.CustomerService;
import vn.mep.masterdata.internal.partner.PartnerStatus;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Nhập khách hàng hàng loạt (ADR 0030, ADR 0028): mỗi dòng tạo một khách hàng ở {@code DRAFT} qua {@code CustomerService.create}, nên
 * vẫn phải có người khác (người duyệt khách hàng, khác người nhập) duyệt từng khách trước khi dùng. Hạn mức công nợ không nằm trong mẫu:
 * chỉ đặt bằng quyền riêng ({@code masterdata.customer-credit-limit}).
 */
@Component
class CustomerImportTarget implements ImportTarget {

    static final Pattern CODE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");
    static final String CODE_HINT = "chỉ gồm chữ, số, dấu chấm, gạch dưới, gạch ngang; bắt đầu bằng chữ hoặc số";
    static final Pattern TAX_CODE = Pattern.compile("^\\d{10}(-\\d{3})?$");
    static final String TAX_CODE_HINT = "phải gồm 10 chữ số, hoặc 10 chữ số, gạch ngang, 3 chữ số";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã khách hàng, duy nhất trong doanh nghiệp, tối đa 50 ký tự", "KH001"),
            new ImportColumn("name", true, "Tên khách hàng, tối đa 200 ký tự", "Công ty TNHH An Phát"),
            new ImportColumn(
                    "tax_code", false, "Mã số thuế: 10 chữ số hoặc 10 chữ số-3 chữ số; duy nhất", "0101234567"),
            new ImportColumn("address", false, "Địa chỉ, tối đa 500 ký tự", "12 Lê Lợi, Quận 1, TP.HCM"),
            new ImportColumn("payment_term_days", false, "Số ngày được nợ, 0 đến 365 (bỏ trống là 0)", "30"));

    private final CustomerRepository customers;
    private final CustomerService service;

    CustomerImportTarget(CustomerRepository customers, CustomerService service) {
        this.customers = customers;
        this.service = service;
    }

    @Override
    public String kind() {
        return "CUSTOMER";
    }

    @Override
    public String displayName() {
        return "Khách hàng";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.customer:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('masterdata.customer:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        List<ImportIssue> issues = new ArrayList<>();
        SeenKeys codes = new SeenKeys();
        SeenKeys taxCodes = new SeenKeys();
        for (ImportRecord record : rows) {
            RowReader row = new RowReader(record);
            Parsed parsed = parse(row);
            if (parsed != null) {
                Integer sameCode = codes.record(parsed.code(), row.rowNo());
                if (sameCode != null) {
                    row.issue("code", "trùng mã với dòng " + sameCode);
                } else if (customers.existsByCodeIgnoreCaseAndStatusNot(parsed.code(), PartnerStatus.CANCELLED)) {
                    row.issue("code", "mã đã được dùng");
                }
                String tax = parsed.taxCode();
                if (tax != null) {
                    Integer sameTax = taxCodes.record(tax, row.rowNo());
                    if (sameTax != null) {
                        row.issue("tax_code", "trùng mã số thuế với dòng " + sameTax);
                    } else if (customers.existsByTaxCodeAndStatusNot(tax, PartnerStatus.CANCELLED)) {
                        row.issue("tax_code", "mã số thuế đã được dùng");
                    }
                }
            }
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.customer:create')")
    public void commit(List<ImportRecord> rows) {
        for (ImportRecord record : rows) {
            Parsed parsed = parse(new RowReader(record));
            if (parsed == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(parsed.code(), parsed.name(), parsed.taxCode(), parsed.address(), parsed.paymentTermDays());
        }
    }

    private static @Nullable Parsed parse(RowReader row) {
        String code = row.text("code", 50, CODE, CODE_HINT);
        String name = row.text("name", 200, null, "");
        String taxCode = row.optionalText("tax_code", 14, TAX_CODE, TAX_CODE_HINT);
        String address = row.optionalText("address", 500, null, "");
        Integer days = row.integer("payment_term_days", 0, 365, 0);
        if (!row.ok() || code == null || name == null || days == null) {
            return null;
        }
        return new Parsed(code, name, taxCode, address, days);
    }

    private record Parsed(
            String code,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays) {}
}
