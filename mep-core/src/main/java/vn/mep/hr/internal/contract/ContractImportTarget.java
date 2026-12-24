package vn.mep.hr.internal.contract;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.EmployeeInfo;
import vn.mep.hr.HrApi;
import vn.mep.hr.internal.ImportCells;
import vn.mep.hr.internal.contract.ContractComponent.Allowance;
import vn.mep.hr.internal.contract.ContractService.ContractInput;
import vn.mep.hr.internal.paycomponent.PayComponents;
import vn.mep.masterdata.LegalEntityInfo;
import vn.mep.masterdata.MasterDataApi;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportRowReader.SeenKeys;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Mẫu nhập hợp đồng (thiết kế GĐ 4 mục 10): mỗi dòng một hợp đồng mới ở trạng thái nháp; pháp nhân là pháp nhân của đơn vị nhân viên. Người
 * nhập là người lập, nên người khác phải duyệt ({@code POST /api/contracts/approve-batch}).
 */
@Component
class ContractImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("employee_code", true, "Mã nhân viên", "NV-001"),
            new ImportColumn("doc_date", false, "Ngày ký; trống thì lấy ngày hiệu lực", "2027-01-01"),
            new ImportColumn("contract_type", true, ImportCells.names(ContractType.class), "INDEFINITE"),
            new ImportColumn("effective_from", true, "Ngày hiệu lực", "2027-01-01"),
            new ImportColumn("end_date", false, "Ngày kết thúc; bắt buộc với FIXED_TERM, PROBATION", ""),
            new ImportColumn("wage_type", true, ImportCells.names(WageType.class), "TIME"),
            new ImportColumn("wage", true, "Lương tháng theo hợp đồng, số VND nguyên", "10400000"),
            new ImportColumn("tax_method", true, ImportCells.names(TaxMethod.class), "PROGRESSIVE"),
            new ImportColumn("social_insurance", true, "Đóng BHXH: Y hoặc N", "Y"),
            new ImportColumn("health_insurance", true, "Đóng BHYT: Y hoặc N", "Y"),
            new ImportColumn("unemployment_insurance", true, "Đóng BHTN: Y hoặc N", "Y"),
            new ImportColumn(
                    "allowances", false, "Phụ cấp cố định: mã khoản lương=số tiền, cách nhau bằng dấu chấm phẩy", ""));

    private static final int MAX_ALLOWANCES = 50;

    private static final Pattern ALLOWANCE = Pattern.compile("([A-Za-z][A-Za-z0-9_]*)\\s*=\\s*([1-9][0-9]{0,14})");

    private static final Map<String, String> COLUMN_OF_FIELD = Map.of(
            "allowances", "allowances",
            "effectiveFrom", "effective_from",
            "endDate", "end_date",
            "taxMethod", "tax_method");

    private final ContractService service;
    private final HrApi employees;
    private final MasterDataApi masterData;
    private final PayComponents payComponents;

    ContractImportTarget(
            ContractService service, HrApi employees, MasterDataApi masterData, PayComponents payComponents) {
        this.service = service;
        this.employees = employees;
        this.masterData = masterData;
        this.payComponents = payComponents;
    }

    @Override
    public String kind() {
        return "CONTRACT";
    }

    @Override
    public String displayName() {
        return "Hợp đồng lao động";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.contract:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('hr.contract:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        CodeLookup<UUID> codes = codes();
        SeenKeys seen = new SeenKeys();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader row = new ImportRowReader(record);
            ContractInput input = parse(row, codes);
            if (input != null) {
                Integer same =
                        seen.record(input.employeeId() + "|" + input.terms().effectiveFrom(), row.rowNo());
                if (same != null) {
                    row.issue("effective_from", "trùng nhân viên và ngày hiệu lực với dòng " + same);
                }
                for (FieldViolation violation : service.violations(input)) {
                    String field = violation.field().replaceFirst("\\[.*", "");
                    row.issue(COLUMN_OF_FIELD.getOrDefault(field, "employee_code"), violation.message());
                }
            }
            issues.addAll(row.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.contract:create')")
    public void commit(List<ImportRecord> rows) {
        CodeLookup<UUID> codes = codes();
        for (ImportRecord record : rows) {
            ContractInput input = parse(new ImportRowReader(record), codes);
            if (input == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(input);
        }
    }

    private CodeLookup<UUID> codes() {
        return new CodeLookup<>("nhân viên", employees::employeeIdByCode);
    }

    private @Nullable ContractInput parse(ImportRowReader row, CodeLookup<UUID> codes) {
        String code = row.text("employee_code", 50);
        LocalDate docDate = row.date("doc_date", false);
        ContractType type = ImportCells.choice(row, "contract_type", ContractType.class, true);
        LocalDate effectiveFrom = row.date("effective_from", true);
        LocalDate endDate = row.date("end_date", false);
        WageType wageType = ImportCells.choice(row, "wage_type", WageType.class, true);
        BigDecimal wage = row.vnd("wage", true);
        TaxMethod taxMethod = ImportCells.choice(row, "tax_method", TaxMethod.class, true);
        Boolean social = ImportCells.yesNo(row, "social_insurance");
        Boolean health = ImportCells.yesNo(row, "health_insurance");
        Boolean unemployment = ImportCells.yesNo(row, "unemployment_insurance");
        List<Allowance> allowances = allowances(row);
        if (wage != null && wage.signum() == 0) {
            row.issue("wage", "phải lớn hơn 0");
        }
        UUID employeeId = code == null ? null : codes.find(code, row, "employee_code");
        UUID legalEntity = employeeId == null
                ? null
                : employees
                        .employee(employeeId)
                        .map(EmployeeInfo::orgUnitId)
                        .flatMap(masterData::legalEntityOf)
                        .map(LegalEntityInfo::orgUnitId)
                        .orElse(null);
        if (!row.ok()
                || employeeId == null
                || legalEntity == null
                || type == null
                || effectiveFrom == null
                || wageType == null
                || wage == null
                || taxMethod == null
                || social == null
                || health == null
                || unemployment == null) {
            return null;
        }
        return new ContractInput(
                legalEntity,
                docDate == null ? effectiveFrom : docDate,
                employeeId,
                null,
                new Contract.Terms(
                        type, effectiveFrom, endDate, wageType, wage, taxMethod, social, health, unemployment),
                allowances);
    }

    private List<Allowance> allowances(ImportRowReader row) {
        String text = row.optionalText("allowances", 1000);
        if (text == null) {
            return List.of();
        }
        String[] parts = text.split(";", -1);
        List<Allowance> allowances = new ArrayList<>();
        for (String part : parts) {
            Matcher matcher = ALLOWANCE.matcher(part.strip());
            UUID componentId = matcher.matches()
                    ? payComponents
                            .idByCode(matcher.group(1).toUpperCase(Locale.ROOT))
                            .orElse(null)
                    : null;
            if (componentId == null || parts.length > MAX_ALLOWANCES) {
                row.issue(
                        "allowances",
                        "mỗi khoản viết MÃ=số tiền nguyên lớn hơn 0, mã là khoản lương đã khai, tối đa "
                                + MAX_ALLOWANCES + " khoản");
                return List.of();
            }
            allowances.add(new Allowance(componentId, new BigDecimal(matcher.group(2))));
        }
        return allowances;
    }
}
