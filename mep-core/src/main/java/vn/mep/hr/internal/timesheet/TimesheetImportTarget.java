package vn.mep.hr.internal.timesheet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.HrApi;
import vn.mep.hr.internal.ImportCells;
import vn.mep.hr.internal.calendar.WorkCalendars;
import vn.mep.hr.internal.leave.LeaveType;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.OrgUnitDirectory;

/**
 * Mẫu nhập bảng công: mỗi dòng một người một ngày. Dòng ghi vào bảng công nháp của đơn vị và tháng (thêm, hoặc đè dòng cùng người cùng
 * ngày), nên một đơn vị đông người nạp được bằng nhiều tệp.
 */
@Component
class TimesheetImportTarget implements ImportTarget {

    private static final String HOURS = "số giờ không âm, tối đa bốn chữ số lẻ";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("org_unit_code", true, "Mã đơn vị của bảng công", "PX1"),
            new ImportColumn("employee_code", true, "Mã nhân viên", "NV-001"),
            new ImportColumn("work_date", true, "Ngày, dạng yyyy-mm-dd", "2027-01-04"),
            new ImportColumn("shift_code", false, "Mã ca", "HC"),
            new ImportColumn("work_hours", false, "Giờ thường; trống là 0", "8"),
            new ImportColumn("night_hours", false, "Phần giờ thường làm ban đêm", ""),
            new ImportColumn("overtime_day_hours", false, "Giờ làm thêm ban ngày", ""),
            new ImportColumn("overtime_night_hours", false, "Giờ làm thêm ban đêm", ""),
            new ImportColumn("leave_type", false, ImportCells.names(LeaveType.class), ""),
            new ImportColumn("leave_days", false, "Phần ngày nghỉ, từ 0 đến 1", ""));

    private static final Map<String, String> COLUMN_OF_FIELD = Map.of(
            "orgUnitId", "org_unit_code",
            "employeeId", "employee_code",
            "workDate", "work_date",
            "shiftId", "shift_code",
            "workHours", "work_hours",
            "nightHours", "night_hours",
            "overtimeDayHours", "overtime_day_hours",
            "overtimeNightHours", "overtime_night_hours",
            "leaveType", "leave_type",
            "leaveDays", "leave_days");

    private final TimesheetService service;
    private final HrApi employees;
    private final OrgUnitDirectory orgUnits;
    private final WorkCalendars calendars;

    TimesheetImportTarget(
            TimesheetService service, HrApi employees, OrgUnitDirectory orgUnits, WorkCalendars calendars) {
        this.service = service;
        this.employees = employees;
        this.orgUnits = orgUnits;
        this.calendars = calendars;
    }

    private record Sheet(UUID orgUnitId, YearMonth month) {}

    private record Row(ImportRowReader reader, TimesheetLine.Content line) {}

    /** Bộ tra mã có bộ nhớ đệm của một lần đọc tệp. */
    private record Codes(CodeLookup<UUID> units, CodeLookup<UUID> employees, CodeLookup<UUID> shifts) {}

    @Override
    public String kind() {
        return "TIMESHEET";
    }

    @Override
    public String displayName() {
        return "Bảng công";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        List<ImportRowReader> readers = rows.stream().map(ImportRowReader::new).toList();
        sheets(readers).forEach((sheet, sheetRows) -> {
            for (TimesheetRules.Problem problem :
                    service.importProblems(sheet.orgUnitId(), sheet.month(), lines(sheetRows))) {
                sheetRows
                        .get(problem.index())
                        .reader()
                        .issue(COLUMN_OF_FIELD.getOrDefault(problem.field(), "work_date"), problem.message());
            }
        });
        List<ImportIssue> issues = new ArrayList<>();
        readers.forEach(reader -> issues.addAll(reader.issues()));
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.timesheet:create')")
    public void commit(List<ImportRecord> rows) {
        List<ImportRowReader> readers = rows.stream().map(ImportRowReader::new).toList();
        Map<Sheet, List<Row>> sheets = sheets(readers);
        if (!readers.stream().allMatch(ImportRowReader::ok)) {
            throw new IllegalStateException("Có dòng chưa qua kiểm tra");
        }
        sheets.forEach((sheet, sheetRows) -> service.importLines(sheet.orgUnitId(), sheet.month(), lines(sheetRows)));
    }

    private static List<TimesheetLine.Content> lines(List<Row> rows) {
        return rows.stream().map(Row::line).toList();
    }

    /** Dòng đọc được, gộp theo đơn vị và tháng; dòng hỏng thì để lỗi ở bộ đọc của nó. */
    private Map<Sheet, List<Row>> sheets(List<ImportRowReader> readers) {
        Codes codes = new Codes(
                new CodeLookup<>("đơn vị", orgUnits::idByCode),
                new CodeLookup<>("nhân viên", employees::employeeIdByCode),
                new CodeLookup<>("ca", calendars::shiftIdByCode));
        Map<Sheet, List<Row>> sheets = new LinkedHashMap<>();
        for (ImportRowReader reader : readers) {
            String unitCode = reader.text("org_unit_code", 50);
            UUID unit = unitCode == null ? null : codes.units().find(unitCode, reader, "org_unit_code");
            TimesheetLine.Content line = line(reader, codes);
            if (unit != null && line != null) {
                sheets.computeIfAbsent(new Sheet(unit, YearMonth.from(line.workDate())), key -> new ArrayList<>())
                        .add(new Row(reader, line));
            }
        }
        return sheets;
    }

    private static TimesheetLine.@Nullable Content line(ImportRowReader row, Codes codes) {
        String employeeCode = row.text("employee_code", 50);
        UUID employee = employeeCode == null ? null : codes.employees().find(employeeCode, row, "employee_code");
        LocalDate date = row.date("work_date", true);
        String shiftCode = row.optionalText("shift_code", 20);
        UUID shift = shiftCode == null ? null : codes.shifts().find(shiftCode, row, "shift_code");
        LeaveType leaveType = ImportCells.choice(row, "leave_type", LeaveType.class, false);
        BigDecimal work = hours(row, "work_hours");
        BigDecimal night = hours(row, "night_hours");
        BigDecimal overtimeDay = hours(row, "overtime_day_hours");
        BigDecimal overtimeNight = hours(row, "overtime_night_hours");
        BigDecimal leaveDays = hours(row, "leave_days");
        if (!row.ok() || employee == null || date == null) {
            return null;
        }
        return new TimesheetLine.Content(
                employee, date, shift, work, night, overtimeDay, overtimeNight, leaveType, leaveDays);
    }

    private static BigDecimal hours(ImportRowReader row, String column) {
        BigDecimal value = row.decimal(column, false, Amounts.QUANTITY_SCALE, "phải là " + HOURS);
        return value == null ? BigDecimal.ZERO : value;
    }
}
