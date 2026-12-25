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
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportTarget;

/** Mẫu nhập thẻ chấm công của nhân viên; ghi qua {@link TimeCardService}. */
@Component
class TimeCardImportTarget implements ImportTarget {

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("card_no", true, "Mã thẻ, giữ số 0 ở đầu (cột để dạng văn bản)", "0001"),
            new ImportColumn("employee_code", true, "Mã nhân viên", "NV001"),
            new ImportColumn("valid_from", true, "Ngày bắt đầu dùng thẻ, dạng yyyy-mm-dd", "2027-01-01"),
            new ImportColumn("valid_to", false, "Ngày cuối dùng thẻ; trống là chưa đóng", ""));

    private static final Map<String, String> COLUMN_OF_FIELD = Map.of("cardNo", "card_no", "validTo", "valid_to");

    private final TimeCardService service;
    private final HrApi employees;

    TimeCardImportTarget(TimeCardService service, HrApi employees) {
        this.service = service;
        this.employees = employees;
    }

    private record Row(String cardNo, UUID employeeId, DatePeriod period) {}

    private record Codes(CodeLookup<UUID> employees) {}

    @Override
    public String kind() {
        return "TIME_CARD";
    }

    @Override
    public String displayName() {
        return "Thẻ chấm công";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.time-card:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('hr.time-card:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        Codes codes = codes();
        Map<String, List<DatePeriod>> seen = new HashMap<>();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader reader = new ImportRowReader(record);
            Row row = parse(reader, codes);
            if (row != null) {
                service.violations(row.cardNo(), row.employeeId(), row.period(), null)
                        .forEach(violation -> reader.issue(
                                COLUMN_OF_FIELD.getOrDefault(violation.field(), "employee_code"), violation.message()));
                List<DatePeriod> earlier = seen.computeIfAbsent(row.cardNo(), key -> new ArrayList<>());
                if (earlier.stream().anyMatch(row.period()::overlaps)) {
                    reader.issue("card_no", "giao ngày với một dòng trước đó của tệp");
                }
                earlier.add(row.period());
            }
            issues.addAll(reader.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.time-card:create')")
    public void commit(List<ImportRecord> rows) {
        Codes codes = codes();
        for (ImportRecord record : rows) {
            Row row = parse(new ImportRowReader(record), codes);
            if (row == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            service.create(
                    row.cardNo(),
                    row.employeeId(),
                    row.period().from(),
                    row.period().to());
        }
    }

    private Codes codes() {
        return new Codes(new CodeLookup<>("nhân viên", employees::employeeIdByCode));
    }

    private static @Nullable Row parse(ImportRowReader reader, Codes codes) {
        String rawCard = reader.text("card_no", 50);
        String code = reader.text("employee_code", 50);
        LocalDate from = reader.date("valid_from", true);
        LocalDate to = reader.date("valid_to", false);
        UUID employeeId = code == null ? null : codes.employees().find(code, reader, "employee_code");
        String cardNo = rawCard == null ? null : TimeCardService.normalized(rawCard);
        if (rawCard != null && cardNo == null) {
            reader.issue("card_no", "chỉ gồm chữ không dấu, số, dấu chấm, gạch ngang, gạch dưới");
        }
        if (!reader.ok() || cardNo == null || employeeId == null || from == null) {
            return null;
        }
        return new Row(cardNo, employeeId, new DatePeriod(from, to));
    }
}
