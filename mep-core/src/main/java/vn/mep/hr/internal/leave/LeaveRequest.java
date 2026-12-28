package vn.mep.hr.internal.leave;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentParty;
import vn.mep.platform.kernel.RetentionClass;
import vn.mep.platform.kernel.SeparationLevel;

/**
 * Đơn nghỉ, ánh xạ {@code hr.leave_request}: chứng từ {@value #DOCUMENT_TYPE}, số {@code DNP-<năm>-<6 chữ số>}, lưu {@code R5}, tách
 * nhiệm {@code CREATOR}, dừng ở đã duyệt. Đơn đã duyệt mà thôi nghỉ thì lập đơn hủy ({@link #cancellationOf}), cũng phải duyệt.
 */
@Entity
@Table(schema = "hr", name = "leave_request")
@AuditTrail
public class LeaveRequest extends DocumentEntity {

    public static final String DOCUMENT_TYPE = "LEAVE_REQUEST";

    /** Nội dung đơn. */
    public record Content(
            UUID employeeId,
            LeaveType leaveType,
            LocalDate fromDate,
            LocalDate toDate,
            BigDecimal days,
            @Nullable String reason) {}

    @Column(name = "employee_id", nullable = false)
    private UUID employeeId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leave_type", nullable = false)
    private LeaveType leaveType = LeaveType.UNPAID;

    @Column(name = "from_date", nullable = false)
    private LocalDate fromDate = LocalDate.EPOCH;

    @Column(name = "to_date", nullable = false)
    private LocalDate toDate = LocalDate.EPOCH;

    @Column(name = "days", nullable = false, precision = 19, scale = 4)
    private BigDecimal days = BigDecimal.ZERO;

    @Column(name = "reason")
    private @Nullable String reason;

    /** Dành cho JPA. */
    protected LeaveRequest() {
        this.employeeId = new UUID(0L, 0L);
    }

    LeaveRequest(UUID orgUnitId, LocalDate docDate, Content content) {
        super(orgUnitId, docDate, RetentionClass.R5);
        this.employeeId = content.employeeId();
        set(content);
    }

    /** Đơn hủy nháp của đơn đã duyệt {@code original}. */
    static LeaveRequest cancellationOf(LeaveRequest original, LocalDate docDate, String reason) {
        Content old = original.content();
        LeaveRequest cancellation = new LeaveRequest(
                original.getOrgUnitId(),
                docDate,
                new Content(old.employeeId(), old.leaveType(), old.fromDate(), old.toDate(), old.days(), reason));
        cancellation.reverseOf(original.requireId());
        return cancellation;
    }

    void change(UUID orgUnitId, LocalDate docDate, Content content) {
        requireDraft();
        changeOrgUnit(orgUnitId);
        changeDocDate(docDate);
        set(content);
    }

    private void set(Content content) {
        this.employeeId = content.employeeId();
        this.leaveType = content.leaveType();
        this.fromDate = content.fromDate();
        this.toDate = content.toDate();
        this.days = Amounts.quantity(content.days());
        this.reason = content.reason();
    }

    public Content content() {
        return new Content(employeeId, leaveType, fromDate, toDate, days, reason);
    }

    public boolean isCancellation() {
        return getReversalOfId() != null;
    }

    @Override
    public String documentType() {
        return DOCUMENT_TYPE;
    }

    @Override
    public String numberPrefix() {
        return "DNP";
    }

    @Override
    public String permissionBase() {
        return "hr.leave";
    }

    @Override
    public @Nullable String documentSummary() {
        return reason;
    }

    @Override
    public DocumentParty documentParty() {
        return new DocumentParty(DocumentParty.EMPLOYEE, employeeId);
    }

    /** Đơn hủy nghỉ phép duyệt như đơn thường, không đòi hai lớp. */
    @Override
    public boolean approvalNeedsStepUp() {
        return false;
    }

    /** Đơn nghỉ không mang tiền, kho hay sổ sách: chỉ người lập không được duyệt (ADR 0022). */
    @Override
    public SeparationLevel separationLevel() {
        return SeparationLevel.CREATOR;
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("employeeId", employeeId);
        content.put("leaveType", leaveType);
        content.put("fromDate", fromDate);
        content.put("toDate", toDate);
        content.put("days", days);
        content.put("reason", reason);
        content.put("reversalOfId", getReversalOfId());
        return content;
    }
}
