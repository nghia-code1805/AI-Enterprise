package vn.mep.hr.internal.payout;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.hr.PayMethod;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.RetentionClass;

/**
 * Tạm ứng lương, ánh xạ {@code hr.salary_advance} (ADR 0059): chứng từ dừng ở "Đã duyệt". Tiền ra bằng phiếu chi loại {@code SALARY_ADVANCE};
 * bảng lương tự trừ khoản đã chi. {@code paymentId}, {@code paidOn} chỉ {@link SalaryPayables} ghi, {@code returnedOn} chỉ
 * {@link PaymentReversals} ghi.
 */
@Entity
@Table(schema = "hr", name = "salary_advance")
@AuditTrail
public class SalaryAdvance extends DocumentEntity {

    public static final String DOCUMENT_TYPE = "SALARY_ADVANCE";

    /** @param orgUnitId pháp nhân */
    public record Header(
            UUID orgUnitId,
            LocalDate docDate,
            PayMethod method,
            @Nullable String note) {}

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false)
    private PayMethod method = PayMethod.BANK;

    @Column(name = "note")
    private @Nullable String note;

    @Column(name = "payment_id", insertable = false, updatable = false)
    private @Nullable UUID paymentId;

    @Column(name = "paid_on", insertable = false, updatable = false)
    private @Nullable LocalDate paidOn;

    @Column(name = "returned_on", insertable = false, updatable = false)
    private @Nullable LocalDate returnedOn;

    @Column(name = "cancelled_on")
    private @Nullable LocalDate cancelledOn;

    @Column(name = "cancelled_by")
    private @Nullable UUID cancelledBy;

    @Column(name = "cancel_reason", length = 500)
    private @Nullable String cancelReason;

    @OneToMany(mappedBy = "advance", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<SalaryAdvanceLine> lines = new ArrayList<>();

    /** Dành cho JPA. */
    protected SalaryAdvance() {}

    SalaryAdvance(Header header) {
        super(header.orgUnitId(), header.docDate(), RetentionClass.R10);
        this.method = header.method();
        this.note = header.note();
    }

    void change(Header header) {
        requireDraft();
        changeOrgUnit(header.orgUnitId());
        changeDocDate(header.docDate());
        this.method = header.method();
        this.note = header.note();
    }

    /** Thay cả bộ dòng: người đã có thì sửa tại chỗ. */
    void replaceLines(List<SalaryAdvanceLine.Content> contents) {
        requireDraft();
        Map<UUID, SalaryAdvanceLine> old = new HashMap<>();
        lines.forEach(line -> old.put(line.content().employeeId(), line));
        for (SalaryAdvanceLine.Content content : contents) {
            SalaryAdvanceLine line = old.remove(content.employeeId());
            if (line == null) {
                lines.add(new SalaryAdvanceLine(this, content));
            } else {
                line.change(content);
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
        return "TUL";
    }

    @Override
    public String permissionBase() {
        return "hr.salary-advance";
    }

    @Override
    public @Nullable String documentSummary() {
        return note;
    }

    /** Tiền lương: không lên danh sách chung (TK-213). */
    @Override
    public boolean confidentialAmount() {
        return true;
    }

    @Override
    public BigDecimal approvalAmount() {
        return total();
    }

    @Override
    public Object contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("docNo", getDocNo());
        content.put("docDate", getDocDate());
        content.put("orgUnitId", getOrgUnitId());
        content.put("method", method);
        content.put("note", note);
        content.put(
                "lines", sortedLines().stream().map(SalaryAdvanceLine::content).toList());
        return content;
    }

    public PayMethod getMethod() {
        return method;
    }

    public @Nullable String getNote() {
        return note;
    }

    /** Phiếu chi đang giữ hoặc đã trả khoản này. */
    public @Nullable UUID getPaymentId() {
        return paymentId;
    }

    public @Nullable LocalDate getPaidOn() {
        return paidOn;
    }

    /** Ngày phiếu chi bị đảo: tiền đã quay lại, bảng lương không trừ khoản này. */
    public @Nullable LocalDate getReturnedOn() {
        return returnedOn;
    }

    /** Ngày hủy tạm ứng đã duyệt mà chưa chi; số chứng từ giữ lại. */
    public @Nullable LocalDate getCancelledOn() {
        return cancelledOn;
    }

    public @Nullable UUID getCancelledBy() {
        return cancelledBy;
    }

    public @Nullable String getCancelReason() {
        return cancelReason;
    }

    void cancel(LocalDate on, UUID by, String reason) {
        this.cancelledOn = on;
        this.cancelledBy = by;
        this.cancelReason = reason;
    }

    public BigDecimal total() {
        return lines.stream().map(line -> line.content().amount()).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Dòng theo id nhân viên (chỉ đọc). */
    public List<SalaryAdvanceLine> sortedLines() {
        return lines.stream()
                .sorted(Comparator.comparing(line -> line.content().employeeId().toString()))
                .toList();
    }
}
