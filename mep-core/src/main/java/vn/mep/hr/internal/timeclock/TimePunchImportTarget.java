package vn.mep.hr.internal.timeclock;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import vn.mep.hr.internal.timeclock.PunchLedger.FilePunch;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.ImportColumn;
import vn.mep.platform.kernel.ImportIssue;
import vn.mep.platform.kernel.ImportRecord;
import vn.mep.platform.kernel.ImportRowReader;
import vn.mep.platform.kernel.ImportRowReader.CodeLookup;
import vn.mep.platform.kernel.ImportTarget;

/**
 * Mẫu nhập lượt quẹt chép từ máy chấm công. Lượt đã có thì bỏ qua, nên hai tệp chồng ngày nhau nạp được. Thẻ chưa gán cho ai vẫn nhận.
 */
@Component
class TimePunchImportTarget implements ImportTarget {

    /** Xưởng 200 người quẹt bốn lượt mỗi ngày có chừng này lượt một tháng. */
    static final int MAX_ROWS = 20_000;

    private static final BigDecimal SECONDS_IN_DAY = BigDecimal.valueOf(24 * 60 * 60);

    private static final List<ImportColumn> COLUMNS = List.of(
            new ImportColumn("clock_code", true, "Mã máy chấm công", "MCC1"),
            new ImportColumn("card_no", true, "Mã thẻ, giữ số 0 ở đầu (cột để dạng văn bản)", "0001"),
            new ImportColumn("punch_date", true, "Ngày quẹt, dạng yyyy-mm-dd", "2027-01-04"),
            new ImportColumn("punch_time", true, "Giờ quẹt, dạng HH:mm hoặc HH:mm:ss", "07:55"));

    private final TimePunchService service;
    private final TimeClockRepository clocks;
    private final Clock clock;

    TimePunchImportTarget(TimePunchService service, TimeClockRepository clocks, Clock clock) {
        this.service = service;
        this.clocks = clocks;
        this.clock = clock;
    }

    @Override
    public String kind() {
        return "TIME_PUNCH";
    }

    @Override
    public String displayName() {
        return "Lượt quẹt thẻ";
    }

    @Override
    public List<ImportColumn> columns() {
        return COLUMNS;
    }

    @Override
    public OptionalInt maxRows() {
        return OptionalInt.of(MAX_ROWS);
    }

    @Override
    @PreAuthorize("hasAuthority('hr.time-punch:create')")
    public void authorize() {}

    @Override
    @PreAuthorize("hasAuthority('hr.time-punch:create')")
    public List<ImportIssue> validate(List<ImportRecord> rows) {
        CodeLookup<UUID> codes = codes();
        Instant now = clock.instant();
        List<ImportIssue> issues = new ArrayList<>();
        for (ImportRecord record : rows) {
            ImportRowReader reader = new ImportRowReader(record);
            parse(reader, codes, now);
            issues.addAll(reader.issues());
        }
        return issues;
    }

    @Override
    @PreAuthorize("hasAuthority('hr.time-punch:create')")
    public void commit(List<ImportRecord> rows) {
        CodeLookup<UUID> codes = codes();
        Instant now = clock.instant();
        List<FilePunch> punches = new ArrayList<>(rows.size());
        for (ImportRecord record : rows) {
            FilePunch punch = parse(new ImportRowReader(record), codes, now);
            if (punch == null) {
                throw new IllegalStateException("Dòng " + record.rowNo() + " chưa qua kiểm tra");
            }
            punches.add(punch);
        }
        service.addFile(punches);
    }

    private CodeLookup<UUID> codes() {
        return new CodeLookup<>("máy chấm công đang dùng", this::activeClock);
    }

    private Optional<UUID> activeClock(String code) {
        return clocks.ofCode(code)
                .filter(found -> found.getStatus() == TimeClockStatus.ACTIVE)
                .map(TimeClock::requireId);
    }

    private @Nullable FilePunch parse(ImportRowReader reader, CodeLookup<UUID> codes, Instant now) {
        String clockCode = reader.text("clock_code", 50);
        String rawCard = reader.text("card_no", 50);
        LocalDate date = reader.date("punch_date", true);
        LocalTime time = time(reader);
        UUID clockId = clockCode == null ? null : codes.find(clockCode, reader, "clock_code");
        String cardNo = rawCard == null ? null : TimeCardService.normalized(rawCard);
        if (rawCard != null && cardNo == null) {
            reader.issue("card_no", "chỉ gồm chữ không dấu, số, dấu chấm, gạch ngang, gạch dưới");
        }
        if (clockId == null || cardNo == null || date == null || time == null) {
            return null;
        }
        Instant at = date.atTime(time).atZone(clock.getZone()).toInstant();
        String problem = PunchTimes.problem(at, now);
        if (problem != null) {
            reader.issue("punch_date", problem);
            return null;
        }
        return new FilePunch(clockId, cardNo, at);
    }

    /** Giờ dạng chữ, hoặc phần của ngày (0,33 là 08:00) khi ô Excel để dạng giờ. */
    private static @Nullable LocalTime time(ImportRowReader reader) {
        String value = reader.text("punch_time", 20);
        if (value == null) {
            return null;
        }
        try {
            if (value.matches("0(\\.\\d+)?")) {
                // Phần của ngày đổi ra giây là số nguyên, chỉ lệch vì Excel lưu số lẻ.
                int seconds = Amounts.vnd(new BigDecimal(value).multiply(SECONDS_IN_DAY))
                        .intValueExact();
                return LocalTime.ofSecondOfDay(Math.min(seconds, 24 * 60 * 60 - 1));
            }
            return LocalTime.parse(value.indexOf(':') == 1 ? "0" + value : value)
                    .truncatedTo(ChronoUnit.SECONDS);
        } catch (DateTimeParseException e) {
            reader.issue("punch_time", "phải là giờ dạng HH:mm hoặc HH:mm:ss");
            return null;
        }
    }
}
