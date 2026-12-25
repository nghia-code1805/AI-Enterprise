package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.HrApi;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportTarget;
import vn.mep.platform.kernel.OrgUnitDirectory;

/** Mẫu nhập {@code PAY_INPUT}: số nhập tay của tháng, ghi vào bảng lương nháp của pháp nhân và tháng. */
@Component
class PayrollInputImportTarget implements ImportTarget {

    private static final String AUTHORITY =
            "hasAuthority('hr.payroll:create') and hasAuthority('hr.payroll:update') and hasAuthority('hr.salary:read')";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("legal_entity_code", true, "Mã pháp nhân", "CTY"),
            new ImportColumn("pay_month", true, "Một ngày bất kỳ của tháng lương", "2027-01-01"),
            new ImportColumn("employee_code", true, "Mã nhân viên", "NV001"),
            new ImportColumn(
                    "component_code",
                    true,
                    "Mã khoản nhập hằng tháng, hoặc ADJUSTMENT cho truy lĩnh, truy thu",
                    "BONUS"),
            new ImportColumn("amount", true, "Số tiền VND; âm chỉ với ADJUSTMENT", "2000000"),
            new ImportColumn("note", false, "Ghi chú", ""));

    private static final Map<String, String> COLUMN_OF_FIELD = Map.of(
            "orgUnitId", "legal_entity_code",
            "employeeId", "employee_code",
            "componentCode", "component_code",
            "amount", "amount");

    private final PayrollService service;
    private final HrApi employees;
    private final OrgUnitDirectory orgUnits;

    PayrollInputImportTarget(PayrollService service, HrApi employees, OrgUnitDirectory orgUnits) {
        this.service = service;
        this.employees = employees;
        this.orgUnits = orgUnits;
    }

    private record Sheet(UUID orgUnitId, YearMonth month) {}

    private record Row(ImportRowReader reader, PayrollInput.Content input) {}

    @Override
    public String kind() {
        return "PAY_INPUT";
    }

    @Override
    public String displayName() {
        return "Số nhập của bảng lương";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize(AUTHORITY)
    public void authorize() {}

    @Override
    @PreAuthorize(AUTHORITY)
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        List<ImportRowReader> readers = rows.stream().map(ImportRowReader::new).toList();
        sheets(readers)
                .forEach((sheet, sheetRows) -> service.importProblems(
                                sheet.orgUnitId(), sheet.month(), inputs(sheetRows))
                        .forEach(problem -> sheetRows
                                .get(problem.index())
                                .reader()
                                .issue(
                                        COLUMN_OF_FIELD.getOrDefault(problem.field(), "employee_code"),
                                        problem.message())));
        List<ImportIssue> issues = new ArrayList<>();
        readers.forEach(reader -> issues.addAll(reader.issues()));
        return issues;
    }

    @Override
    @PreAuthorize(AUTHORITY)
    public void commit(List<ImportRecord> rows) {
        List<ImportRowReader> readers = rows.stream().map(ImportRowReader::new).toList();
        Map<Sheet, List<Row>> sheets = sheets(readers);
        if (!readers.stream().allMatch(ImportRowReader::ok)) {
            throw new IllegalStateException("Có dòng chưa qua kiểm tra");
        }
        sheets.forEach((sheet, sheetRows) -> service.importInputs(sheet.orgUnitId(), sheet.month(), inputs(sheetRows)));
    }

    private static List<PayrollInput.Content> inputs(List<Row> rows) {
        return rows.stream().map(Row::input).toList();
    }

    /** Dòng đọc được, gộp theo pháp nhân và tháng; dòng hỏng thì để lỗi ở bộ đọc của nó. */
    private Map<Sheet, List<Row>> sheets(List<ImportRowReader> readers) {
        CodeLookup<UUID> units = new CodeLookup<>("pháp nhân", orgUnits::idByCode);
        CodeLookup<UUID> people = new CodeLookup<>("nhân viên", employees::employeeIdByCode);
        Map<Sheet, List<Row>> sheets = new LinkedHashMap<>();
        for (ImportRowReader reader : readers) {
            UUID unit = lookup(units, reader, "legal_entity_code");
            LocalDate month = reader.date("pay_month", true);
            UUID employee = lookup(people, reader, "employee_code");
            String component = reader.text("component_code", 40);
            BigDecimal amount = reader.decimal("amount", true, 0, "phải là số tiền nguyên đồng");
            String note = reader.optionalText("note", 500);
            if (reader.ok()
                    && unit != null
                    && month != null
                    && employee != null
                    && component != null
                    && amount != null) {
                sheets.computeIfAbsent(new Sheet(unit, YearMonth.from(month)), key -> new ArrayList<>())
                        .add(new Row(
                                reader,
                                new PayrollInput.Content(employee, component.toUpperCase(Locale.ROOT), amount, note)));
            }
        }
        return sheets;
    }

    private static @Nullable UUID lookup(CodeLookup<UUID> codes, ImportRowReader row, String column) {
        String code = row.text(column, 50);
        return code == null ? null : codes.find(code, row, column);
    }
}
