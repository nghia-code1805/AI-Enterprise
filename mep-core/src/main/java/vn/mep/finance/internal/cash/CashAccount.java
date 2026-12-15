package vn.mep.finance.internal.cash;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Quỹ tiền mặt hoặc tài khoản ngân hàng của doanh nghiệp, ánh xạ {@code fin.cash_account} (ADR 0035). Mã, loại, số hiệu sổ cái
 * và đơn vị giữ quỹ không đổi sau khi tạo (đổi là mở quỹ mới): sổ quỹ từng quỹ phải khớp một tài khoản sổ cái suốt vòng đời.
 */
@Entity
@Table(schema = "fin", name = "cash_account")
@AuditTrail
public class CashAccount extends TenantEntity {

    @Column(name = "code", nullable = false, updatable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 200)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private CashKind kind;

    @Column(name = "ledger_account_code", nullable = false, updatable = false, length = 20)
    private String ledgerAccountCode;

    @Column(name = "org_unit_id", nullable = false, updatable = false)
    private UUID orgUnitId;

    @Column(name = "bank_name", length = 200)
    private @Nullable String bankName;

    @Column(name = "bank_account_no", length = 50)
    private @Nullable String bankAccountNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private CashAccountStatus status;

    /** Dành cho JPA. */
    protected CashAccount() {
        this.code = "";
        this.name = "";
        this.kind = CashKind.CASH;
        this.ledgerAccountCode = "";
        this.orgUnitId = new UUID(0L, 0L);
        this.status = CashAccountStatus.ACTIVE;
    }

    CashAccount(
            String code,
            String name,
            CashKind kind,
            String ledgerAccountCode,
            UUID orgUnitId,
            @Nullable String bankName,
            @Nullable String bankAccountNo) {
        this.code = Objects.requireNonNull(code, "code");
        this.name = Objects.requireNonNull(name, "name");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.ledgerAccountCode = Objects.requireNonNull(ledgerAccountCode, "ledgerAccountCode");
        this.orgUnitId = Objects.requireNonNull(orgUnitId, "orgUnitId");
        this.bankName = bankName;
        this.bankAccountNo = bankAccountNo;
        this.status = CashAccountStatus.ACTIVE;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public CashKind getKind() {
        return kind;
    }

    public String getLedgerAccountCode() {
        return ledgerAccountCode;
    }

    public UUID getOrgUnitId() {
        return orgUnitId;
    }

    public @Nullable String getBankName() {
        return bankName;
    }

    public @Nullable String getBankAccountNo() {
        return bankAccountNo;
    }

    public CashAccountStatus getStatus() {
        return status;
    }

    /** Sửa phần được đổi: tên, thông tin ngân hàng (chỉ quỹ loại {@code BANK}; người gọi đã kiểm) và trạng thái. */
    void update(
            String newName,
            @Nullable String newBankName,
            @Nullable String newBankAccountNo,
            CashAccountStatus newStatus) {
        this.name = Objects.requireNonNull(newName, "newName");
        this.bankName = newBankName;
        this.bankAccountNo = newBankAccountNo;
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
