package vn.mep.masterdata.internal.importing;

import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.masterdata.internal.partner.PartnerStatus;
import vn.mep.masterdata.internal.partner.SupplierRepository;
import vn.mep.masterdata.internal.partner.SupplierService;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Nhập nhà cung cấp hàng loạt (ADR 0030, ADR 0028): mỗi dòng tạo một nhà cung cấp ở {@code DRAFT} qua {@code SupplierService.create};
 * người duyệt (khác người nhập) duyệt từng nhà cung cấp trước khi dùng. Tài khoản ngân hàng không nằm trong mẫu (chuyển sang GĐ 1).
 */
@Component
class SupplierImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã nhà cung cấp, duy nhất trong doanh nghiệp, tối đa 50 ký tự", "NCC001"),
            new ImportColumn("name", true, "Tên nhà cung cấp, tối đa 200 ký tự", "Công ty CP Gỗ Việt"),
            new ImportColumn(
                    "tax_code", false, "Mã số thuế: 10 chữ số hoặc 10 chữ số-3 chữ số; duy nhất", "0307654321"),
            new ImportColumn("address", false, "Địa chỉ, tối đa 500 ký tự", "Khu công nghiệp Sóng Thần, Bình Dương"),
            new ImportColumn("payment_term_days", false, "Số ngày được nợ, 0 đến 365 (bỏ trống là 0)", "45"),
            new ImportColumn("rating", false, "Đánh giá 1 đến 5 (bỏ trống là chưa đánh giá)", "4"));

    private final SupplierRepository suppliers;
    private final SupplierService service;

    SupplierImportTarget(SupplierRepository suppliers, SupplierService service) {
        this.suppliers = suppliers;
        this.service = service;
    }

    @Override
    public String kind() {
        return "SUPPLIER";
    }

    @Override
    public String displayName() {
        return "Nhà cung cấp";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.supplier:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('masterdata.supplier:create')")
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
                } else if (suppliers.existsByCodeIgnoreCaseAndStatusNot(parsed.code(), PartnerStatus.CANCELLED)) {
                    row.issue("code", "mã đã được dùng");
                }
                String tax = parsed.taxCode();
                if (tax != null) {
                    Integer sameTax = taxCodes.record(tax, row.rowNo());
                    if (sameTax != null) {
                        row.issue("tax_code", "trùng mã số thuế với dòng " + sameTax);
                    } else if (suppliers.existsByTaxCodeAndStatusNot(tax, PartnerStatus.CANCELLED)) {
                        row.issue("tax_code", "mã số thuế đã được dùng");
                    }
                }
            }
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('masterdata.supplier:create')")
    public void commit(List<ImportRecord> rows) {
        for (ImportRecord record : rows) {
            Parsed parsed = parse(new RowReader(record));
            if (parsed == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(
                    parsed.code(),
                    parsed.name(),
                    parsed.taxCode(),
                    parsed.address(),
                    parsed.paymentTermDays(),
                    parsed.rating());
        }
    }

    private static @Nullable Parsed parse(RowReader row) {
        String code = row.text("code", 50, CustomerImportTarget.CODE, CustomerImportTarget.CODE_HINT);
        String name = row.text("name", 200, null, "");
        String taxCode =
                row.optionalText("tax_code", 14, CustomerImportTarget.TAX_CODE, CustomerImportTarget.TAX_CODE_HINT);
        String address = row.optionalText("address", 500, null, "");
        Integer days = row.integer("payment_term_days", 0, 365, 0);
        Integer rating = row.optionalInteger("rating", 1, 5);
        if (!row.ok() || code == null || name == null || days == null) {
            return null;
        }
        return new Parsed(code, name, taxCode, address, days, rating);
    }

    private record Parsed(
            String code,
            String name,
            @Nullable String taxCode,
            @Nullable String address,
            int paymentTermDays,
            @Nullable Integer rating) {}
}
