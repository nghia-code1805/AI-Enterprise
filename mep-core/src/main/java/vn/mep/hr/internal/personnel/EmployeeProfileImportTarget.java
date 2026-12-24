package vn.mep.hr.internal.personnel;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.internal.ImportCells;
import vn.mep.hr.internal.personnel.Employee.Employment;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Mẫu nhập hồ sơ của nhân viên <b>đã có</b> (thiết kế GĐ 4 mục 10): ngày vào làm, nhóm chi phí, dữ liệu cá nhân, tài khoản nhận lương. Ô trống
 * là giữ nguyên giá trị đang có. Cần đủ ba quyền ghi, vì một dòng ghi vào cả ba nơi.
 */
@Component
class EmployeeProfileImportTarget implements ImportTarget {

    private static final String AUTHORITIES =
            "hasAllAuthorities('hr.employee:update', 'hr.employee-private:update', 'hr.employee-bank-account:update')";

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("code", true, "Mã nhân viên đã có", "NV-001"),
            new ImportColumn("hire_date", false, "Ngày vào làm", "2020-03-01"),
            new ImportColumn("cost_group", false, ImportCells.names(CostGroup.class), "DIRECT_LABOR"),
            new ImportColumn("birth_date", false, "Ngày sinh", "1990-05-20"),
            new ImportColumn("id_no", false, "Số căn cước hoặc hộ chiếu", "001090000001"),
            new ImportColumn("id_issued_on", false, "Ngày cấp", "2021-06-01"),
            new ImportColumn("id_issued_at", false, "Nơi cấp", "Bộ Công an"),
            new ImportColumn("tax_code", false, "Mã số thuế cá nhân", "8123456789"),
            new ImportColumn("social_insurance_no", false, "Số bảo hiểm xã hội, 10–12 chữ số", "0123456789"),
            new ImportColumn("address", false, "Địa chỉ", "Số 1, phường A"),
            new ImportColumn("phone", false, "Điện thoại", "0900000001"),
            new ImportColumn("bank_name", false, "Ngân hàng; ba cột tài khoản khai cùng nhau", "Vietcombank"),
            new ImportColumn("account_no", false, "Số tài khoản nhận lương", "0011001234567"),
            new ImportColumn("account_holder", false, "Tên chủ tài khoản", "NGUYEN VAN A"));

    private final EmployeeRepository employees;
    private final EmployeeService service;
    private final EmployeePrivateService privates;
    private final EmployeeBankAccountService accounts;
    private final Clock clock;

    EmployeeProfileImportTarget(
            EmployeeRepository employees,
            EmployeeService service,
            EmployeePrivateService privates,
            EmployeeBankAccountService accounts,
            Clock clock) {
        this.employees = employees;
        this.service = service;
        this.privates = privates;
        this.accounts = accounts;
        this.clock = clock;
    }

    private record Row(
            Employee employee,
            @Nullable LocalDate hireDate,
            @Nullable CostGroup costGroup,
            EmployeePrivate.Content personal,
            EmployeeBankAccount.@Nullable Details account) {}

    @Override
    public String kind() {
        return "EMPLOYEE_PROFILE";
    }

    @Override
    public String displayName() {
        return "Hồ sơ nhân viên";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize(AUTHORITIES)
    public void authorize() {}

    @Override
    @PreAuthorize(AUTHORITIES)
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        CodeLookup<Employee> codes = codes();
        SeenKeys seen = new SeenKeys();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            Row parsed = parse(row, codes);
            if (parsed != null) {
                Integer same = seen.record(parsed.employee().getCode(), row.rowNo());
                if (same != null) {
                    row.issue("code", "trùng mã với dòng " + same);
                }
                LocalDate leaveDate = parsed.employee().getLeaveDate();
                if (parsed.hireDate() != null && leaveDate != null && leaveDate.isBefore(parsed.hireDate())) {
                    row.issue("hire_date", "sau ngày nghỉ việc đã ghi của nhân viên");
                }
            }
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize(AUTHORITIES)
    public void commit(List<ImportRecord> rows) {
        CodeLookup<Employee> codes = codes();
        for (ImportRecord record : rows) {
            Row parsed = parse(new ImportRowReader(record), codes);
            if (parsed == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            Employee employee = parsed.employee();
            if (parsed.hireDate() != null || parsed.costGroup() != null) {
                service.update(
                        employee.requireId(),
                        Objects.requireNonNull(employee.getVersion(), "version"),
                        employee.getFullName(),
                        employee.getOrgUnitId(),
                        employee.getStatus(),
                        new Employment(
                                parsed.hireDate() == null ? employee.getHireDate() : parsed.hireDate(),
                                employee.getLeaveDate(),
                                parsed.costGroup() == null ? employee.getCostGroup() : parsed.costGroup()));
            }
            if (!parsed.personal().equals(EMPTY)) {
                privates.merge(employee.requireId(), parsed.personal());
            }
            if (parsed.account() != null) {
                accounts.put(employee.requireId(), parsed.account());
            }
        }
    }

    private static final EmployeePrivate.Content EMPTY =
            new EmployeePrivate.Content(null, null, null, null, null, null, null, null);

    private CodeLookup<Employee> codes() {
        return new CodeLookup<>("nhân viên", employees::ofCode);
    }

    private @Nullable Row parse(ImportRowReader row, CodeLookup<Employee> codes) {
        String code = row.text("code", 50);
        LocalDate hireDate = row.date("hire_date", false);
        CostGroup costGroup = ImportCells.choice(row, "cost_group", CostGroup.class, false);
        LocalDate birthDate = row.date("birth_date", false);
        if (birthDate != null && !birthDate.isBefore(LocalDate.now(clock))) {
            row.issue("birth_date", "phải là ngày đã qua");
        }
        EmployeePrivate.Content personal = new EmployeePrivate.Content(
                birthDate,
                ImportCells.matching(
                        row,
                        "id_no",
                        30,
                        EmployeePrivateController.ID_NO_PATTERN,
                        "gồm 5–30 chữ không dấu, số, gạch ngang"),
                row.date("id_issued_on", false),
                row.optionalText("id_issued_at", 200),
                ImportCells.matching(
                        row,
                        "tax_code",
                        20,
                        EmployeePrivateController.TAX_CODE_PATTERN,
                        "phải là 10, 10-3 hoặc 12 chữ số"),
                ImportCells.matching(
                        row,
                        "social_insurance_no",
                        20,
                        EmployeePrivateController.SOCIAL_INSURANCE_PATTERN,
                        "phải là 10–12 chữ số"),
                row.optionalText("address", 500),
                row.optionalText("phone", 30));
        EmployeeBankAccount.Details account = account(row);
        Employee employee = code == null ? null : codes.find(code, row, "code");
        return !row.ok() || employee == null ? null : new Row(employee, hireDate, costGroup, personal, account);
    }

    private static EmployeeBankAccount.@Nullable Details account(ImportRowReader row) {
        String bankName = row.optionalText("bank_name", 200);
        String accountNo = ImportCells.matching(
                row,
                "account_no",
                50,
                EmployeeBankAccountController.ACCOUNT_NO_PATTERN,
                "gồm 4–50 chữ không dấu, số, gạch ngang");
        String holder = row.optionalText("account_holder", 200);
        if (bankName != null && accountNo != null && holder != null) {
            return new EmployeeBankAccount.Details(bankName, accountNo, holder);
        }
        if (row.ok() && Stream.of(bankName, accountNo, holder).anyMatch(Objects::nonNull)) {
            row.issue("account_no", "ngân hàng, số tài khoản và chủ tài khoản phải khai cùng nhau");
        }
        return null;
    }
}
