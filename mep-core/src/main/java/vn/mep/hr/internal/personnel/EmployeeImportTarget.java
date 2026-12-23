package vn.mep.hr.internal.personnel;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.OrgUnitDirectory;

/** Mẫu nhập nhân viên (thiết kế GĐ 3 mục 10): mỗi dòng một nhân viên, ghi qua {@link EmployeeService}. */
@Component
class EmployeeImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã nhân viên, duy nhất trong doanh nghiệp, tối đa 50 ký tự", "NV-001"),
            new ImportColumn("full_name", true, "Họ tên, tối đa 200 ký tự", "Nguyễn Văn A"),
            new ImportColumn("org_unit_code", true, "Mã đơn vị nhân viên thuộc về (đang dùng)", "PX01"));

    private final EmployeeService service;
    private final EmployeeRepository employees;
    private final OrgUnitDirectory orgUnits;

    EmployeeImportTarget(EmployeeService service, EmployeeRepository employees, OrgUnitDirectory orgUnits) {
        this.service = service;
        this.employees = employees;
        this.orgUnits = orgUnits;
    }

    private record Row(String code, String fullName, UUID orgUnitId) {}

    @Override
    public String kind() {
        return "EMPLOYEE";
    }

    @Override
    public String displayName() {
        return "Nhân viên";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.employee:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('hr.employee:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        CodeLookup<UUID> units = units();
        SeenKeys seen = new SeenKeys();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            Row parsed = parse(row, units);
            if (parsed != null) {
                Integer same = seen.record(parsed.code(), row.rowNo());
                if (same != null) {
                    row.issue("code", "trùng mã với dòng " + same);
                } else if (employees.existsByCodeIgnoreCase(parsed.code())) {
                    row.issue("code", "mã đã được dùng");
                }
            }
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.employee:create')")
    public void commit(List<ImportRecord> rows) {
        CodeLookup<UUID> units = units();
        for (ImportRecord record : rows) {
            Row parsed = parse(new ImportRowReader(record), units);
            if (parsed == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(parsed.code(), parsed.fullName(), parsed.orgUnitId());
        }
    }

    private CodeLookup<UUID> units() {
        return new CodeLookup<>("đơn vị", orgUnits::idByCode);
    }

    private @Nullable Row parse(ImportRowReader row, CodeLookup<UUID> units) {
        String code = row.text("code", 50);
        String fullName = row.text("full_name", 200);
        String unitCode = row.text("org_unit_code", 50);
        if (code != null && !code.matches(EmployeeController.CODE_PATTERN)) {
            row.issue("code", "chỉ gồm chữ không dấu, số và . _ / -, bắt đầu bằng chữ hoặc số");
        }
        UUID unit = unitCode == null ? null : units.find(unitCode, row, "org_unit_code");
        if (unit != null && !orgUnits.existsActive(unit)) {
            row.issue("org_unit_code", "đơn vị đã ngừng dùng");
        }
        return !row.ok() || code == null || fullName == null || unit == null ? null : new Row(code, fullName, unit);
    }
}
