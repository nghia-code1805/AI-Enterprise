package vn.mep.hr.internal.leave;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.HrApi;
import vn.mep.hr.internal.ImportCells;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;

/** Mẫu nhập phép năm (thiết kế GĐ 4 mục 10): mỗi dòng một người một năm, năm đã khai thì thay số cũ; ghi qua {@link LeaveService}. */
@Component
class LeaveEntitlementImportTarget implements ImportTarget {

    private static final String DAYS = "phải là số không âm, tối đa bốn chữ số lẻ, dấu thập phân là dấu chấm";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("employee_code", true, "Mã nhân viên", "NV001"),
            new ImportColumn("leave_year", true, "Năm", "2027"),
            new ImportColumn("entitled_days", true, "Số ngày phép được hưởng cả năm", "12"),
            new ImportColumn("opening_used_days", false, "Số ngày đã nghỉ trước khi dùng MEP; trống là 0", "3.5"),
            new ImportColumn("note", false, "Ghi chú", ""));

    private static final Map<String, String> COLUMN_OF_FIELD =
            Map.of("entitledDays", "entitled_days", "openingUsedDays", "opening_used_days");

    private final LeaveService service;
    private final HrApi employees;

    LeaveEntitlementImportTarget(LeaveService service, HrApi employees) {
        this.service = service;
        this.employees = employees;
    }

    private record Row(
            UUID employeeId,
            int year,
            BigDecimal entitled,
            BigDecimal openingUsed,
            @Nullable String note) {}

    @Override
    public String kind() {
        return "LEAVE_ENTITLEMENT";
    }

    @Override
    public String displayName() {
        return "Phép năm";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.leave:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('hr.leave:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        CodeLookup<UUID> codes = codes();
        SeenKeys seen = new SeenKeys();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader reader = new ImportRowReader(record);
            Row row = parse(reader, codes);
            if (row != null) {
                Integer first = seen.record(row.employeeId() + "/" + row.year(), reader.rowNo());
                if (first != null) {
                    reader.issue("employee_code", "trùng nhân viên và năm với dòng " + first);
                }
                service.entitlementProblems(row.employeeId(), row.year(), row.entitled(), row.openingUsed())
                        .forEach(problem -> reader.issue(
                                COLUMN_OF_FIELD.getOrDefault(problem.field(), "employee_code"), problem.message()));
            }
            issues.addAll(reader.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.leave:create')")
    public void commit(List<ImportRecord> rows) {
        CodeLookup<UUID> codes = codes();
        for (ImportRecord record : rows) {
            Row row = parse(new ImportRowReader(record), codes);
            if (row == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.putEntitlement(row.employeeId(), row.year(), row.entitled(), row.openingUsed(), row.note());
        }
    }

    private CodeLookup<UUID> codes() {
        return new CodeLookup<>("nhân viên", employees::employeeIdByCode);
    }

    private static @Nullable Row parse(ImportRowReader reader, CodeLookup<UUID> codes) {
        String code = reader.text("employee_code", 50);
        Integer year = ImportCells.year(reader, "leave_year");
        BigDecimal entitled = reader.decimal("entitled_days", true, 4, DAYS);
        BigDecimal used = reader.decimal("opening_used_days", false, 4, DAYS);
        String note = reader.optionalText("note", 500);
        UUID employeeId = code == null ? null : codes.find(code, reader, "employee_code");
        if (!reader.ok() || employeeId == null || year == null || entitled == null) {
            return null;
        }
        return new Row(employeeId, year, entitled, used == null ? BigDecimal.ZERO : used, note);
    }
}
