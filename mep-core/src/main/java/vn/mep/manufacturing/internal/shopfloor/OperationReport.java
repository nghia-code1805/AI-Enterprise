package vn.mep.manufacturing.internal.shopfloor;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Phiếu báo công đoạn, ánh xạ {@code mfg.operation_report} (ADR 0054): chứng từ {@value #DOCUMENT_TYPE}, số {@code PBCD-<năm>-<6 chữ số>}, lưu
 * {@code R10}, tách nhiệm {@code FULL}. Đơn vị của phiếu là phân xưởng, ngày chứng từ là ngày làm. Duyệt đủ cấp là ghi sổ; sai thì phiếu
 * đảo ({@link #reversalOf}), không sửa được.
 */
@Entity
@Table(schema = "mfg", name = "operation_report")
@AuditTrail
public class OperationReport extends DocumentEntity {

    /** Mã loại chứng từ (khóa của bộ cấp số và luồng duyệt). */
    public static final String DOCUMENT_TYPE = "OPERATION_REPORT";

    @Column(name = "shift", nullable = false, length = 20)
    private String shift;

    @Column(name = "note")
    private @Nullable String note;

    @OneToMany(mappedBy = "operationReport", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<OperationReportLine> lines = new ArrayList<>();

    /** Phần đầu của phiếu. */
    record Header(
            UUID orgUnitId,
            LocalDate docDate,
            String shift,
            @Nullable String note) {}

    /** Dành cho JPA. */
    protected OperationReport() {
        this.shift = "";
    }

    OperationReport(Header header, List<OperationReportLine.Content> lines) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.shift = header.shift();
        this.note = header.note();
        replaceLines(lines);
    }

    /** Phiếu đảo nháp mang đúng dòng của {@code original}. Người gọi đã kiểm phiếu gốc. */
    static OperationReport reversalOf(OperationReport original, LocalDate docDate, String note) {
        OperationReport reversal = new OperationReport(
                new Header(original.getOrgUnitId(), docDate, original.shift, note),
                original.sortedLines().stream()
                        .map(OperationReportLine::content)
                        .toList());
        reversal.reverseOf(original.requireId());
        return reversal;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "PBCD";
    }

    @Override
    public String permissionBase() {
        return "manufacturing.operation-report";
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
        content.put("shift", shift);
        content.put("note", note);
        content.put("reversalOfId", getReversalOfId());
        content.put(
                "lines",
                sortedLines().stream().map(OperationReportLine::contentForHash).toList());
        return content;
    }

    public String getShift() {
        return shift;
    }

    public @Nullable String getNote() {
        return note;
    }

    public boolean isReversal() {
        return getReversalOfId() != null;
    }

    /** Dòng theo số dòng (chỉ đọc). */
    public List<OperationReportLine> sortedLines() {
        List<OperationReportLine> sorted = new ArrayList<>(lines);
        sorted.sort(Comparator.comparingInt(OperationReportLine::getLineNo));
        return Collections.unmodifiableList(sorted);
    }

    /** Sửa phiếu nháp: thay phần đầu và cả bộ dòng. */
    void change(Header header, List<OperationReportLine.Content> newLines) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.shift = header.shift();
        this.note = header.note();
        replaceLines(newLines);
    }

    /** Dòng số {@code i} đã có thì sửa tại chỗ, thiếu thì thêm, thừa thì xóa: không vừa xóa vừa thêm cùng số dòng trong một lần. */
    private void replaceLines(List<OperationReportLine.Content> newLines) {
        List<OperationReportLine> current = sortedLines();
        for (int i = 0; i < newLines.size(); i++) {
            if (i < current.size()) {
                current.get(i).change(newLines.get(i));
            } else {
                lines.add(new OperationReportLine(this, i + 1, newLines.get(i)));
            }
        }
        for (int i = newLines.size(); i < current.size(); i++) {
            lines.remove(current.get(i));
        }
    }
}
