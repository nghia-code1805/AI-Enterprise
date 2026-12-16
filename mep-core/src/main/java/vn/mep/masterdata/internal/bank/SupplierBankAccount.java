package vn.mep.masterdata.internal.bank;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Tài khoản ngân hàng của nhà cung cấp, ánh xạ {@code md.supplier_bank_account} (ADR 0036). Không xóa, ngừng dùng bằng
 * {@code status}. {@link #getDetailsChangedAt()} chỉ đổi khi ngân hàng, số tài khoản hoặc chủ tài khoản đổi.
 */
@Entity
@Table(schema = "md", name = "supplier_bank_account")
@AuditTrail
public class SupplierBankAccount extends TenantEntity {

    @Column(name = "supplier_id", nullable = false, updatable = false)
    private UUID supplierId;

    @Column(name = "bank_name", nullable = false, length = 200)
    private String bankName;

    @Column(name = "account_no", nullable = false, length = 50)
    private String accountNo;

    @Column(name = "account_holder", nullable = false, length = 200)
    private String accountHolder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    @Column(name = "details_changed_at", nullable = false)
    private Instant detailsChangedAt;

    /** Dành cho JPA. */
    protected SupplierBankAccount() {
        this.supplierId = new UUID(0L, 0L);
        this.bankName = "";
        this.accountNo = "";
        this.accountHolder = "";
        this.status = MasterStatus.ACTIVE;
        this.detailsChangedAt = Instant.EPOCH;
    }

    public SupplierBankAccount(UUID supplierId, String bankName, String accountNo, String accountHolder, Instant now) {
        this.supplierId = Objects.requireNonNull(supplierId, "supplierId");
        this.bankName = Objects.requireNonNull(bankName, "bankName");
        this.accountNo = Objects.requireNonNull(accountNo, "accountNo");
        this.accountHolder = Objects.requireNonNull(accountHolder, "accountHolder");
        this.status = MasterStatus.ACTIVE;
        this.detailsChangedAt = Objects.requireNonNull(now, "now");
    }

    public UUID getSupplierId() {
        return supplierId;
    }

    public String getBankName() {
        return bankName;
    }

    public String getAccountNo() {
        return accountNo;
    }

    public String getAccountHolder() {
        return accountHolder;
    }

    public MasterStatus getStatus() {
        return status;
    }

    public Instant getDetailsChangedAt() {
        return detailsChangedAt;
    }

    /** Đổi thông tin; chỉ khi có trường thật sự khác mới đặt lại {@code detailsChangedAt}. */
    void changeDetails(String newBankName, String newAccountNo, String newAccountHolder, Instant now) {
        if (!bankName.equals(newBankName)
                || !accountNo.equals(newAccountNo)
                || !accountHolder.equals(newAccountHolder)) {
            this.bankName = newBankName;
            this.accountNo = newAccountNo;
            this.accountHolder = newAccountHolder;
            this.detailsChangedAt = now;
        }
    }

    void changeStatus(MasterStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
