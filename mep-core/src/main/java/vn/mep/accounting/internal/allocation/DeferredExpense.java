package vn.mep.accounting.internal.allocation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.accounting.internal.asset.DepreciationSchedule;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Thẻ chi phí chờ phân bổ (TK 242), ánh xạ {@code acc.deferred_expense} (ADR 0039). Mã, tổng số tiền, số tháng, tháng bắt đầu và tài
 * khoản 242 không đổi sau khi tạo (bút toán tham chiếu chúng). Tên, bộ phận chịu chi phí và tài khoản chi phí đổi được ({@link
 * #reassign}, chỉ ảnh hưởng các lần phân bổ sau); số đã phân bổ đổi qua {@link #addAllocation} / {@link #removeAllocation} khi
 * chứng từ phân bổ ghi sổ hoặc bị đảo.
 */
@Entity
@Table(schema = "acc", name = "deferred_expense")
@AuditTrail
public class DeferredExpense extends TenantEntity {

    /** Chứng từ của module khác sinh ra thẻ (phiếu xuất kho dùng chung). */
    record Source(String docType, UUID docId) {}

    /** Nội dung thẻ khi tạo; {@code allocationStart} là ngày bất kỳ trong tháng phân bổ đầu tiên. */
    record Content(
            String code,
            String name,
            UUID orgUnitId,
            String deferredAccount,
            String expenseAccount,
            BigDecimal totalAmount,
            BigDecimal allocatedAmount,
            int periods,
            LocalDate allocationStart,
            @Nullable UUID recognitionId,
            @Nullable Source source) {

        Content {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
            Objects.requireNonNull(deferredAccount, "deferredAccount");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(totalAmount, "totalAmount");
            Objects.requireNonNull(allocatedAmount, "allocatedAmount");
            Objects.requireNonNull(allocationStart, "allocationStart");
        }
    }

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    @Column(name = "deferred_account", nullable = false, updatable = false, length = 20)
    private String deferredAccount;

    @Column(name = "expense_account", nullable = false, length = 20)
    private String expenseAccount;

    @Column(name = "total_amount", nullable = false, updatable = false, precision = 19, scale = 0)
    private BigDecimal totalAmount;

    @Column(name = "allocated_amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal allocatedAmount;

    @Column(name = "periods", nullable = false, updatable = false)
    private int periods;

    @Column(name = "allocation_start", nullable = false, updatable = false)
    private LocalDate allocationStart;

    @Column(name = "recognition_id", updatable = false)
    private @Nullable UUID recognitionId;

    @Column(name = "source_doc_type", updatable = false, length = 30)
    private @Nullable String sourceDocType;

    @Column(name = "source_doc_id", updatable = false)
    private @Nullable UUID sourceDocId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DeferredExpenseStatus status = DeferredExpenseStatus.ACTIVE;

    @Column(name = "ended_on")
    private @Nullable LocalDate endedOn;

    /** Chứng từ ghi giảm đang có hiệu lực. */
    @Column(name = "disposal_id")
    private @Nullable UUID disposalId;

    @Column(name = "cancelled_on")
    private @Nullable LocalDate cancelledOn;

    /** Phiếu đảo đã hủy thẻ. */
    @Column(name = "cancel_doc_id")
    private @Nullable UUID cancelDocId;

    /** Dành cho JPA. */
    protected DeferredExpense() {
        this.code = "";
        this.name = "";
        this.orgUnitId = new UUID(0, 0);
        this.deferredAccount = "";
        this.expenseAccount = "";
        this.totalAmount = BigDecimal.ZERO;
        this.allocatedAmount = BigDecimal.ZERO;
        this.allocationStart = LocalDate.EPOCH;
    }

    DeferredExpense(Content content) {
        this.code = content.code();
        this.name = content.name();
        this.orgUnitId = content.orgUnitId();
        this.deferredAccount = content.deferredAccount();
        this.expenseAccount = content.expenseAccount();
        this.totalAmount = Amounts.vnd(content.totalAmount());
        this.allocatedAmount = Amounts.vnd(content.allocatedAmount());
        this.periods = content.periods();
        this.allocationStart = YearMonth.from(content.allocationStart()).atDay(1);
        this.recognitionId = content.recognitionId();
        Source source = content.source();
        this.sourceDocType = source == null ? null : source.docType();
        this.sourceDocId = source == null ? null : source.docId();
    }

    /** Đổi tên, bộ phận chịu chi phí và tài khoản chi phí; chỉ ảnh hưởng các chứng từ phân bổ lập sau. */
    void reassign(String newName, UUID newOrgUnitId, String newExpenseAccount) {
        this.name = Objects.requireNonNull(newName, "name");
        this.orgUnitId = Objects.requireNonNull(newOrgUnitId, "orgUnitId");
        this.expenseAccount = Objects.requireNonNull(newExpenseAccount, "expenseAccount");
    }

    /** Cộng số đã phân bổ; không vượt tổng số tiền. */
    void addAllocation(BigDecimal amount) {
        BigDecimal updated = allocatedAmount.add(amount);
        if (updated.compareTo(totalAmount) > 0) {
            throw new IllegalStateException("Số đã phân bổ của thẻ " + code + " vượt tổng số tiền.");
        }
        this.allocatedAmount = updated;
    }

    /** Trừ số đã phân bổ khi đảo chứng từ phân bổ; không xuống dưới 0. */
    void removeAllocation(BigDecimal amount) {
        BigDecimal updated = allocatedAmount.subtract(amount);
        if (updated.signum() < 0) {
            throw new IllegalStateException("Số đã phân bổ của thẻ " + code + " âm sau khi đảo.");
        }
        this.allocatedAmount = updated;
    }

    /** Kết thúc sớm: phần chưa phân bổ đã vào chi phí một lần, thẻ ra khỏi bảng phân bổ (ADR 0070). */
    void end(LocalDate on, UUID docId) {
        if (status != DeferredExpenseStatus.ACTIVE) {
            throw new IllegalStateException("Thẻ " + code + " không còn phân bổ, không kết thúc được.");
        }
        this.status = DeferredExpenseStatus.ENDED;
        this.endedOn = on;
        this.disposalId = docId;
    }

    /** Có phân bổ đã ghi sổ mà chưa đảo. */
    boolean isAllocated() {
        return allocatedAmount.signum() > 0;
    }

    /** Hủy thẻ vì chứng từ ghi nhận bị đảo; người gọi đã kiểm thẻ chưa phân bổ. */
    void cancel(LocalDate on, UUID docId) {
        if (status != DeferredExpenseStatus.ACTIVE || isAllocated()) {
            throw new IllegalStateException("Thẻ " + code + " không còn dùng hoặc đã phân bổ, không hủy được.");
        }
        this.status = DeferredExpenseStatus.CANCELLED;
        this.cancelledOn = on;
        this.cancelDocId = docId;
    }

    /** Đảo chứng từ ghi giảm {@code docId}: thẻ phân bổ tiếp phần còn lại. */
    void restore(UUID docId) {
        if (status != DeferredExpenseStatus.ENDED || !docId.equals(disposalId)) {
            throw new IllegalStateException("Thẻ " + code + " không do chứng từ " + docId + " kết thúc.");
        }
        this.status = DeferredExpenseStatus.ACTIVE;
        this.endedOn = null;
        this.disposalId = null;
    }

    /** Số phân bổ của tháng {@code period} theo lịch, trừ phần đã ghi sổ (cùng công thức với khấu hao đường thẳng). */
    BigDecimal allocationFor(YearMonth period) {
        return DepreciationSchedule.amountFor(totalAmount, allocatedAmount, periods, allocationStart, period);
    }

    public DeferredExpenseStatus getStatus() {
        return status;
    }

    public @Nullable LocalDate getEndedOn() {
        return endedOn;
    }

    public @Nullable UUID getDisposalId() {
        return disposalId;
    }

    public @Nullable LocalDate getCancelledOn() {
        return cancelledOn;
    }

    public @Nullable UUID getCancelDocId() {
        return cancelDocId;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public String getDeferredAccount() {
        return deferredAccount;
    }

    public String getExpenseAccount() {
        return expenseAccount;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public BigDecimal getAllocatedAmount() {
        return allocatedAmount;
    }

    /** Số còn lại chưa phân bổ. */
    public BigDecimal getRemainingAmount() {
        return totalAmount.subtract(allocatedAmount);
    }

    public int getPeriods() {
        return periods;
    }

    public LocalDate getAllocationStart() {
        return allocationStart;
    }

    public @Nullable UUID getRecognitionId() {
        return recognitionId;
    }

    /** Loại chứng từ của module khác sinh ra thẻ (phiếu xuất dùng chung), nếu có. */
    public @Nullable String getSourceDocType() {
        return sourceDocType;
    }

    public @Nullable UUID getSourceDocId() {
        return sourceDocId;
    }
}
