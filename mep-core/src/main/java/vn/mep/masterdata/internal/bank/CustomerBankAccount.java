package vn.mep.masterdata.internal.bank;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/** Tài khoản ngân hàng của khách hàng, ánh xạ {@code md.customer_bank_account} (ADR 0036). Không xóa, ngừng dùng bằng {@code status}. */
@Entity
@Table(schema = "md", name = "customer_bank_account")
@AuditTrail
public class CustomerBankAccount extends TenantEntity {

    @Column(name = "customer_id", nullable = false, updatable = false)
    private UUID customerId;

    @Column(name = "bank_name", nullable = false, length = 200)
    private String bankName;

    @Column(name = "account_no", nullable = false, length = 50)
    private String accountNo;

    @Column(name = "account_holder", nullable = false, length = 200)
    private String accountHolder;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private MasterStatus status;

    /** Dành cho JPA. */
    protected CustomerBankAccount() {
        this.customerId = new UUID(0L, 0L);
        this.bankName = "";
        this.accountNo = "";
        this.accountHolder = "";
        this.status = MasterStatus.ACTIVE;
    }

    public CustomerBankAccount(UUID customerId, String bankName, String accountNo, String accountHolder) {
        this.customerId = Objects.requireNonNull(customerId, "customerId");
        this.bankName = Objects.requireNonNull(bankName, "bankName");
        this.accountNo = Objects.requireNonNull(accountNo, "accountNo");
        this.accountHolder = Objects.requireNonNull(accountHolder, "accountHolder");
        this.status = MasterStatus.ACTIVE;
    }

    public UUID getCustomerId() {
        return customerId;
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

    void changeDetails(String newBankName, String newAccountNo, String newAccountHolder) {
        this.bankName = newBankName;
        this.accountNo = newAccountNo;
        this.accountHolder = newAccountHolder;
    }

    void changeStatus(MasterStatus newStatus) {
        this.status = Objects.requireNonNull(newStatus, "newStatus");
    }
}
