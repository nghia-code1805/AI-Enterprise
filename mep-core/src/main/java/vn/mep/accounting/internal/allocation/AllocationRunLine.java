package vn.mep.accounting.internal.allocation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.Amounts;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.DocumentLine;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Dòng của {@link AllocationRun}, ánh xạ {@code acc.allocation_run_line}: phân bổ của một thẻ chi phí chờ phân bổ trong tháng, số đã phân bổ
 * lũy kế của thẻ lúc tính (điều kiện để duyệt) và các tài khoản chép từ thẻ. Chỉ đổi qua {@link AllocationRun#replaceLines}.
 */
@Entity
@Table(schema = "acc", name = "allocation_run_line")
@AuditTrail
public class AllocationRunLine extends TenantEntity implements DocumentLine {

    /** Nội dung một dòng. */
    record Content(
            UUID deferredExpenseId,
            BigDecimal amount,
            BigDecimal allocatedBefore,
            String expenseAccount,
            String deferredAccount,
            UUID orgUnitId) {

        Content {
            Objects.requireNonNull(deferredExpenseId, "deferredExpenseId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(allocatedBefore, "allocatedBefore");
            Objects.requireNonNull(expenseAccount, "expenseAccount");
            Objects.requireNonNull(deferredAccount, "deferredAccount");
            Objects.requireNonNull(orgUnitId, "orgUnitId");
        }
    }

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "allocation_run_id", nullable = false, updatable = false)
    private AllocationRun allocationRun;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "deferred_expense_id", nullable = false)
    private UUID deferredExpenseId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 0)
    private BigDecimal amount;

    @Column(name = "allocated_before", nullable = false, precision = 19, scale = 0)
    private BigDecimal allocatedBefore;

    @Column(name = "expense_account", nullable = false, length = 20)
    private String expenseAccount;

    @Column(name = "deferred_account", nullable = false, length = 20)
    private String deferredAccount;

    @Column(name = "org_unit_id", nullable = false)
    private UUID orgUnitId;

    /** Dành cho JPA: Hibernate gán {@code allocationRun} từ cột {@code allocation_run_id} khi nạp. */
    protected AllocationRunLine() {
        this.deferredExpenseId = new UUID(0, 0);
        this.amount = BigDecimal.ZERO;
        this.allocatedBefore = BigDecimal.ZERO;
        this.expenseAccount = "";
        this.deferredAccount = "";
        this.orgUnitId = new UUID(0, 0);
    }

    AllocationRunLine(AllocationRun allocationRun, int lineNo, Content content) {
        this.allocationRun = Objects.requireNonNull(allocationRun, "allocationRun");
        this.lineNo = lineNo;
        this.deferredExpenseId = content.deferredExpenseId();
        this.amount = Amounts.vnd(content.amount());
        this.allocatedBefore = Amounts.vnd(content.allocatedBefore());
        this.expenseAccount = content.expenseAccount();
        this.deferredAccount = content.deferredAccount();
        this.orgUnitId = content.orgUnitId();
    }

    @Override
    public String documentType() {
        return AllocationRun.DOCUMENT_TYPE;
    }

    @Override
    public UUID documentId() {
        return allocationRun.requireId();
    }

    void change(Content content) {
        this.deferredExpenseId = content.deferredExpenseId();
        this.amount = Amounts.vnd(content.amount());
        this.allocatedBefore = Amounts.vnd(content.allocatedBefore());
        this.expenseAccount = content.expenseAccount();
        this.deferredAccount = content.deferredAccount();
        this.orgUnitId = content.orgUnitId();
    }

    Content content() {
        return new Content(deferredExpenseId, amount, allocatedBefore, expenseAccount, deferredAccount, orgUnitId);
    }

    public int getLineNo() {
        return lineNo;
    }

    public UUID getDeferredExpenseId() {
        return deferredExpenseId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public BigDecimal getAllocatedBefore() {
        return allocatedBefore;
    }

    public String getExpenseAccount() {
        return expenseAccount;
    }

    public String getDeferredAccount() {
        return deferredAccount;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    /** Nội dung của dòng trong mã băm của chứng từ. */
    Map<String, @Nullable Object> contentForHash() {
        Map<String, @Nullable Object> content = new LinkedHashMap<>();
        content.put("lineNo", lineNo);
        content.put("deferredExpenseId", deferredExpenseId);
        content.put("amount", amount);
        content.put("allocatedBefore", allocatedBefore);
        content.put("expenseAccount", expenseAccount);
        content.put("deferredAccount", deferredAccount);
        content.put("orgUnitId", orgUnitId);
        return content;
    }
}
