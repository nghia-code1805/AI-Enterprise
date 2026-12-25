package vn.mep.hr.internal.timeclock;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.HrApi;
import vn.mep.hr.internal.calendar.WorkCalendars;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportTarget;

/** Mẫu nhập phân ca: mỗi dòng một người một khoảng ngày; ghi qua {@link ShiftAssignmentService}. */
@Component
class ShiftAssignmentImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("employee_code", true, "Mã nhân viên", "NV001"),
            new ImportColumn("shift_code", true, "Mã ca", "C3"),
            new ImportColumn("from_date", true, "Ngày đầu theo ca này, dạng yyyy-mm-dd", "2027-01-04"),
            new ImportColumn("to_date", false, "Ngày cuối theo ca này; trống là tới khi có thay đổi", "2027-01-10"));

    private static final Map<String, String> COLUMN_OF_FIELD =
            Map.of("shiftId", "shift_code", "fromDate", "from_date", "toDate", "to_date");

    private final ShiftAssignmentService service;
    private final HrApi employees;
    private final WorkCalendars calendars;

    ShiftAssignmentImportTarget(ShiftAssignmentService service, HrApi employees, WorkCalendars calendars) {
        this.service = service;
        this.employees = employees;
        this.calendars = calendars;
    }

    private record Row(UUID employeeId, UUID shiftId, DatePeriod period) {}

    private record Codes(CodeLookup<UUID> employees, CodeLookup<UUID> shifts) {}

    @Override
    public String kind() {
        return "SHIFT_ASSIGNMENT";
    }

    @Override
    public String displayName() {
        return "Phân ca";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.shift-assignment:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('hr.shift-assignment:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Codes codes = codes();
        Map<UUID, List<DatePeriod>> seen = new HashMap<>();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader reader = new ImportRowReader(record);
            Row row = parse(reader, codes);
            if (row != null) {
                service.violations(row.employeeId(), row.shiftId(), row.period(), null)
                        .forEach(violation -> reader.issue(
                                COLUMN_OF_FIELD.getOrDefault(violation.field(), "employee_code"), violation.message()));
                List<DatePeriod> earlier = seen.computeIfAbsent(row.employeeId(), key -> new ArrayList<>());
                if (earlier.stream().anyMatch(row.period()::overlaps)) {
                    reader.issue("from_date", "giao ngày với một dòng trước đó của tệp");
                }
                earlier.add(row.period());
            }
            issues.addAll(reader.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.shift-assignment:create')")
    public void commit(List<ImportRecord> rows) {
        Codes codes = codes();
        for (ImportRecord record : rows) {
            Row row = parse(new ImportRowReader(record), codes);
            if (row == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(
                    row.employeeId(),
                    row.shiftId(),
                    row.period().from(),
                    row.period().to());
        }
    }

    private Codes codes() {
        return new Codes(
                new CodeLookup<>("nhân viên", employees::employeeIdByCode),
                new CodeLookup<>("ca", calendars::shiftIdByCode));
    }

    private static @Nullable Row parse(ImportRowReader reader, Codes codes) {
        String code = reader.text("employee_code", 50);
        String shiftCode = reader.text("shift_code", 20);
        LocalDate from = reader.date("from_date", true);
        LocalDate to = reader.date("to_date", false);
        UUID employeeId = code == null ? null : codes.employees().find(code, reader, "employee_code");
        UUID shiftId = shiftCode == null ? null : codes.shifts().find(shiftCode, reader, "shift_code");
        if (!reader.ok() || employeeId == null || shiftId == null || from == null) {
            return null;
        }
        return new Row(employeeId, shiftId, new DatePeriod(from, to));
    }
}
