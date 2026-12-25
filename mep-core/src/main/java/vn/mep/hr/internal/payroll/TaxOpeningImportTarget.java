package vn.mep.hr.internal.payroll;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.HrApi;
import vn.mep.hr.internal.HrErrorCode;
import vn.mep.hr.internal.ImportCells;
import vn.mep.hr.internal.PayrollMonths;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Mẫu nhập thu nhập, thuế và giờ làm thêm lũy kế khi chuyển sang MEP giữa năm (thiết kế GĐ 4 mục 10): mỗi dòng một người một năm, thay số
 * đã nhập trước đó. Người đã có bảng lương được duyệt trong năm thì từ chối, vì bảng lương đó đã tính theo số cũ.
 */
@Component
class TaxOpeningImportTarget implements ImportTarget {

    private static final String AUTHORITY =
            "hasAuthority('hr.payroll:create') and hasAuthority('hr.payroll:update') and hasAuthority('hr.salary:read')";
    private static final int MAX_DEPENDENT_MONTHS = 999;

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("employee_code", true, "Mã nhân viên", "NV001"),
            new ImportColumn("tax_year", true, "Năm", "2027"),
            new ImportColumn(
                    "taxable_income",
                    true,
                    "Thu nhập chịu thuế đã trả trong năm, trước khi trừ bảo hiểm và giảm trừ",
                    "120000000"),
            new ImportColumn("employee_insurance", true, "Bảo hiểm người lao động đã đóng trong năm", "12600000"),
            new ImportColumn("tax_withheld", true, "Thuế đã khấu trừ trong năm", "720000"),
            new ImportColumn(
                    "dependent_months",
                    true,
                    "Tổng số tháng giảm trừ của mọi người phụ thuộc: 2 người, 6 tháng là 12",
                    "0"),
            new ImportColumn("overtime_hours", true, "Giờ làm thêm từ đầu năm", "0"));

    private final TaxOpeningRepository openings;
    private final PayrollMonths months;
    private final HrApi employees;
    private final PlatformApi platform;

    TaxOpeningImportTarget(TaxOpeningRepository openings, PayrollMonths months, HrApi employees, PlatformApi platform) {
        this.openings = openings;
        this.months = months;
        this.employees = employees;
        this.platform = platform;
    }

    private record Row(ImportRowReader reader, UUID employeeId, int year, TaxOpening.Content content) {}

    @Override
    public String kind() {
        return "TAX_OPENING";
    }

    @Override
    public String displayName() {
        return "Thu nhập và thuế lũy kế đầu kỳ";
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
        check(parse(readers));
        List<ImportIssue> issues = new ArrayList<>();
        readers.forEach(reader -> issues.addAll(reader.issues()));
        return issues;
    }

    /** @throws BusinessException {@code PAYROLL_CLOSED} khi có bảng lương được duyệt sau lần kiểm tệp */
    @Override
    @PreAuthorize(AUTHORITY)
    public void commit(List<ImportRecord> rows) {
        List<ImportRowReader> readers = rows.stream().map(ImportRowReader::new).toList();
        List<Row> parsed = parse(readers);
        if (!readers.stream().allMatch(ImportRowReader::ok)) {
            throw new IllegalStateException("Có dòng chưa qua kiểm tra");
        }
        // Khóa trước khi kiểm: lần duyệt bảng lương đang chạy xong rồi mới xét, lần sau thì đọc thấy số mới.
        years(parsed).forEach(months::lockYear);
        check(parsed);
        parsed.stream().filter(row -> !row.reader().ok()).findFirst().ifPresent(row -> {
            throw new BusinessException(
                    HrErrorCode.PAYROLL_CLOSED,
                    "Dòng " + row.reader().rowNo() + ": "
                            + row.reader().issues().getFirst().message() + ".");
        });
        for (Row row : parsed) {
            TaxOpening opening = openings.findByEmployeeIdAndTaxYear(row.employeeId(), row.year())
                    .orElseGet(() -> new TaxOpening(row.employeeId(), row.year()));
            opening.replace(row.content());
            platform.notifyChange(
                    "hr.tax_opening", openings.saveAndFlush(opening).requireId());
        }
    }

    private void check(List<Row> rows) {
        for (int year : years(rows)) {
            List<Row> ofYear = rows.stream().filter(row -> row.year() == year).toList();
            Set<UUID> paid = months.approvedInYear(
                    year, new HashSet<>(ofYear.stream().map(Row::employeeId).toList()));
            ofYear.stream()
                    .filter(row -> paid.contains(row.employeeId()))
                    .forEach(row -> row.reader()
                            .issue(
                                    "tax_year",
                                    "nhân viên đã có bảng lương được duyệt trong năm, không thay số đầu kỳ được"));
        }
    }

    private static Set<Integer> years(List<Row> rows) {
        return new TreeSet<>(rows.stream().map(Row::year).toList());
    }

    private List<Row> parse(List<ImportRowReader> readers) {
        CodeLookup<UUID> people = new CodeLookup<>("nhân viên", employees::employeeIdByCode);
        SeenKeys seen = new SeenKeys();
        List<Row> rows = new ArrayList<>();
        for (ImportRowReader reader : readers) {
            Row row = parse(reader, people);
            if (row != null) {
                Integer first = seen.record(row.employeeId() + "/" + row.year(), reader.rowNo());
                if (first != null) {
                    reader.issue("employee_code", "trùng nhân viên và năm với dòng " + first);
                }
                rows.add(row);
            }
        }
        return rows;
    }

    private static @Nullable Row parse(ImportRowReader reader, CodeLookup<UUID> people) {
        String code = reader.text("employee_code", 50);
        Integer year = ImportCells.year(reader, "tax_year");
        BigDecimal income = reader.vnd("taxable_income", true);
        BigDecimal insurance = reader.vnd("employee_insurance", true);
        BigDecimal tax = reader.vnd("tax_withheld", true);
        Integer dependentMonths = ImportCells.integer(reader, "dependent_months", 0, MAX_DEPENDENT_MONTHS);
        BigDecimal overtime = reader.decimal(
                "overtime_hours", true, 4, "phải là số không âm, tối đa bốn chữ số lẻ, dấu thập phân là dấu chấm");
        if (income != null && tax != null && tax.compareTo(income) > 0) {
            reader.issue("tax_withheld", "nhiều hơn thu nhập chịu thuế");
        }
        UUID employeeId = code == null ? null : people.find(code, reader, "employee_code");
        if (!reader.ok()
                || employeeId == null
                || year == null
                || income == null
                || insurance == null
                || tax == null
                || dependentMonths == null
                || overtime == null) {
            return null;
        }
        return new Row(
                reader, employeeId, year, new TaxOpening.Content(income, insurance, tax, dependentMonths, overtime));
    }
}
