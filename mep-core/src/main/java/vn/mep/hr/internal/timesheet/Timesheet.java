package vn.mep.hr.internal.timesheet;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.internal.calendar.DayType;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Bảng công, ánh xạ {@code hr.timesheet}: chứng từ {@value #DOCUMENT_TYPE}, số {@code BCC-<năm>-<6 chữ số>}, lưu {@code R10}, tách nhiệm
 * {@code FULL}. Duyệt đủ cấp là ghi sổ, không bút toán; sai thì phiếu đảo ({@link #reversalOf}).
 */
@Entity
@Table(schema = "hr", name = "timesheet")
@AuditTrail
public class Timesheet extends DocumentEntity {

    public static final String DOCUMENT_TYPE = "TIMESHEET";

    /** Phần đầu của bảng công. */
    public record Header(
            UUID orgUnitId,
            YearMonth month,
            LocalDate docDate,
            @Nullable String note) {}

    @Column(name = "work_month", nullable = false)
    private LocalDate workMonth = LocalDate.EPOCH;

    @Column(name = "note")
    private @Nullable String note;

    @OneToMany(mappedBy = "timesheet", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<TimesheetLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected Timesheet() {}

    Timesheet(Header header) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.workMonth = header.month().atDay(1);
        this.note = header.note();
    }

    /** Phiếu đảo nháp mang đúng dòng của {@code original}. */
    static Timesheet reversalOf(Timesheet original, LocalDate docDate, String note) {
        Timesheet reversal = new Timesheet(new Header(original.getOrgUnitId(), original.getMonth(), docDate, note));
        for (TimesheetLine line : original.sortedLines()) {
            reversal.lines.add(new TimesheetLine(reversal, line.content(), line.getDayType()));
        }
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    void change(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.workMonth = header.month().atDay(1);
        this.note = header.note();
    }

    /** Thay cả bộ dòng: dòng cùng người, cùng ngày sửa tại chỗ, để nhật ký chỉ ghi dòng thật sự đổi. */
    void replaceLines(List<TimesheetLine.Content> contents, Function<LocalDate, DayType> dayTypes) {
        requireDraft();
        Map<TimesheetLine.Key, TimesheetLine> old = new HashMap<>();
        lines.forEach(line -> old.put(line.key(), line));
        for (TimesheetLine.Content content : contents) {
            DayType dayType = dayTypes.apply(content.workDate());
            TimesheetLine line = old.remove(content.key());
            if (line == null) {
                lines.add(new TimesheetLine(this, content, dayType));
            } else {
                line.change(content, dayType);
            }
        }
        lines.removeAll(old.values());
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "BCC";
    }

    @Override
    public String permissionBase() {
        return "hr.timesheet";
    }

    @Override
    public @Nullable String documentSummary() {
        return note;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("workMonth", workMonth);
        content.put("note", note);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(TimesheetLine::contentForHash).toList());
        return content;
    }

    public YearMonth getMonth() {
        return YearMonth.from(workMonth);
    }

    public @Nullable String getNote() {
        return note;
    }

    public boolean isReversal() {
        return getReversalOfId() != null;
    }

    /** Dòng theo nhân viên rồi theo ngày (chỉ đọc). */
    public List<TimesheetLine> sortedLines() {
        return lines.stream()
                .sorted(Comparator.comparing((TimesheetLine line) ->
                                line.content().employeeId().toString())
                        .thenComparing(line -> line.content().workDate()))
                .toList();
    }
}
