package vn.mep.hr.internal.personnel;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.HrApi;
import vn.mep.hr.internal.ImportCells;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportTarget;

/** Mẫu nhập người phụ thuộc (thiết kế GĐ 4 mục 10): mỗi dòng một người, ghi qua {@link DependentService}. */
@Component
class DependentImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("employee_code", true, "Mã nhân viên", "NV-001"),
            new ImportColumn("full_name", true, "Họ tên người phụ thuộc", "Nguyễn Văn B"),
            new ImportColumn("relationship", true, ImportCells.names(DependentRelationship.class), "CHILD"),
            new ImportColumn("tax_code", false, "Mã số thuế; bắt buộc khi không có số giấy tờ", "8123456789"),
            new ImportColumn("id_no", false, "Số căn cước hoặc giấy tờ khác; bắt buộc khi không có mã số thuế", ""),
            new ImportColumn("from_month", true, "Tháng bắt đầu giảm trừ, ghi bằng ngày đầu tháng", "2027-01-01"),
            new ImportColumn("to_month", false, "Tháng cuối còn giảm trừ, ghi bằng ngày đầu tháng", ""));

    private static final Map<String, String> COLUMN_OF_FIELD =
            Map.of("taxCode", "tax_code", "fromMonth", "from_month", "toMonth", "to_month");

    private final DependentService service;
    private final HrApi employees;

    DependentImportTarget(DependentService service, HrApi employees) {
        this.service = service;
        this.employees = employees;
    }

    private record Row(UUID employeeId, Dependent.Content content) {}

    /** Khoảng tháng của một người đã gặp ở dòng trước. */
    private record Period(
            int rowNo, LocalDate from, @Nullable LocalDate to) {

        boolean overlaps(Dependent.Content other) {
            LocalDate otherTo = other.toMonth();
            return (to == null || !to.isBefore(other.fromMonth())) && (otherTo == null || !otherTo.isBefore(from));
        }
    }

    @Override
    public String kind() {
        return "DEPENDENT";
    }

    @Override
    public String displayName() {
        return "Người phụ thuộc";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.dependent:update')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('hr.dependent:update')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        CodeLookup<UUID> codes = codes();
        Map<String, List<Period>> seen = new HashMap<>();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            Row parsed = parse(row, codes);
            if (parsed != null) {
                List<FieldViolation> violations = service.violations(parsed.content(), null);
                violations.forEach(
                        v -> row.issue(COLUMN_OF_FIELD.getOrDefault(v.field(), "employee_code"), v.message()));
                if (violations.isEmpty()) {
                    checkFile(row, parsed.content(), seen);
                }
            }
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.dependent:update')")
    public void commit(List<ImportRecord> rows) {
        CodeLookup<UUID> codes = codes();
        for (ImportRecord record : rows) {
            Row parsed = parse(new ImportRowReader(record), codes);
            if (parsed == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(parsed.employeeId(), parsed.content());
        }
    }

    /** Cùng một người ở hai dòng của tệp với tháng giao nhau. */
    private static void checkFile(ImportRowReader row, Dependent.Content content, Map<String, List<Period>> seen) {
        List<String> keys = new ArrayList<>();
        if (content.taxCode() != null) {
            keys.add(content.taxCode().toLowerCase(Locale.ROOT));
        }
        if (content.idNo() != null) {
            keys.add(content.idNo().toLowerCase(Locale.ROOT));
        }
        for (String key : keys) {
            for (Period period : seen.getOrDefault(key, List.of())) {
                if (period.rowNo() != row.rowNo() && period.overlaps(content)) {
                    row.issue("from_month", "cùng người và giao tháng với dòng " + period.rowNo());
                    return;
                }
            }
            seen.computeIfAbsent(key, unused -> new ArrayList<>())
                    .add(new Period(row.rowNo(), content.fromMonth(), content.toMonth()));
        }
    }

    private CodeLookup<UUID> codes() {
        return new CodeLookup<>("nhân viên", employees::employeeIdByCode);
    }

    private @Nullable Row parse(ImportRowReader row, CodeLookup<UUID> codes) {
        String code = row.text("employee_code", 50);
        String fullName = row.text("full_name", 200);
        DependentRelationship relationship = ImportCells.choice(row, "relationship", DependentRelationship.class, true);
        String taxCode = ImportCells.matching(
                row, "tax_code", 20, EmployeePrivateController.TAX_CODE_PATTERN, "phải là 10, 10-3 hoặc 12 chữ số");
        String idNo = ImportCells.matching(
                row, "id_no", 30, EmployeePrivateController.ID_NO_PATTERN, "gồm 5–30 chữ không dấu, số, gạch ngang");
        LocalDate from = row.date("from_month", true);
        LocalDate to = row.date("to_month", false);
        UUID employeeId = code == null ? null : codes.find(code, row, "employee_code");
        if (!row.ok() || employeeId == null || fullName == null || relationship == null || from == null) {
            return null;
        }
        return new Row(employeeId, new Dependent.Content(fullName, relationship, taxCode, idNo, from, to));
    }
}
