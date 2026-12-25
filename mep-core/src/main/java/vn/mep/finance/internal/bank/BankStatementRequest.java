package vn.mep.finance.internal.bank;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.TenantEntity;

/** Yêu cầu lấy sao kê từ ngân hàng, ánh xạ {@code fin.bank_statement_request}. */
@Entity
@Table(schema = "fin", name = "bank_statement_request")
public class BankStatementRequest extends TenantEntity {

    private static final int ERROR_MAX_LENGTH = 500;

    @Column(name = "cash_account_id", nullable = false, updatable = false)
    private UUID cashAccountId;

    @Column(name = "period_from", nullable = false, updatable = false)
    private LocalDate periodFrom;

    @Column(name = "period_to", nullable = false, updatable = false)
    private LocalDate periodTo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private BankStatementRequestStatus status = BankStatementRequestStatus.PENDING;

    @Column(name = "statement_id")
    private @Nullable UUID statementId;

    @Column(name = "error", length = ERROR_MAX_LENGTH)
    private @Nullable String error;

    /** Dành cho JPA. */
    protected BankStatementRequest() {
        this.cashAccountId = new UUID(0L, 0L);
        this.periodFrom = LocalDate.EPOCH;
        this.periodTo = LocalDate.EPOCH;
    }

    BankStatementRequest(UUID cashAccountId, LocalDate periodFrom, LocalDate periodTo) {
        this.cashAccountId = Objects.requireNonNull(cashAccountId, "cashAccountId");
        this.periodFrom = Objects.requireNonNull(periodFrom, "periodFrom");
        this.periodTo = Objects.requireNonNull(periodTo, "periodTo");
    }

    /** Xong: {@code statementId} trống khi khoảng ngày không có giao dịch nào. */
    void done(@Nullable UUID statementId) {
        this.status = BankStatementRequestStatus.DONE;
        this.statementId = statementId;
        this.error = null;
    }

    void failed(String reason) {
        this.status = BankStatementRequestStatus.FAILED;
        this.error = reason.length() <= ERROR_MAX_LENGTH ? reason : reason.substring(0, ERROR_MAX_LENGTH);
    }

    public UUID getCashAccountId() {
        return cashAccountId;
    }

    public LocalDate getPeriodFrom() {
        return periodFrom;
    }

    public LocalDate getPeriodTo() {
        return periodTo;
    }

    public BankStatementRequestStatus getStatus() {
        return status;
    }

    public @Nullable UUID getStatementId() {
        return statementId;
    }

    public @Nullable String getError() {
        return error;
    }
}
