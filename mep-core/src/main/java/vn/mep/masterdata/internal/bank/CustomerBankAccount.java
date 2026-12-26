package vn.mep.masterdata.internal.bank;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.masterdata.internal.MasterStatus;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Tài khoản ngân hàng của khách hàng, ánh xạ {@code md.customer_bank_account} (ADR 0036). Không xóa, ngừng dùng bằng {@code status}.
 * {@link #getDetailsChangedAt()} chỉ đổi khi ngân hàng, số tài khoản hoặc chủ tài khoản đổi (ADR 0069).
 */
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

    /** Trống với tài khoản có từ trước khi có cột này. */
    @Column(name = "details_changed_at")
    private @Nullable Instant detailsChangedAt;

    /** Dành cho JPA. */
    protected CustomerBankAccount() {
        this.customerId = new UUID(0L, 0L);
        this.bankName = "";
        this.accountNo = "";
        this.accountHolder = "";
        this.status = MasterStatus.ACTIVE;
    }

    public CustomerBankAccount(UUID customerId, String bankName, String accountNo, String accountHolder, Instant now) {
        this.customerId = Objects.requireNonNull(customerId, "customerId");
        this.bankName = Objects.requireNonNull(bankName, "bankName");
        this.accountNo = Objects.requireNonNull(accountNo, "accountNo");
        this.accountHolder = Objects.requireNonNull(accountHolder, "accountHolder");
        this.status = MasterStatus.ACTIVE;
        this.detailsChangedAt = Objects.requireNonNull(now, "now");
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

    /** Tài khoản có từ trước khi theo dõi lúc đổi thì lấy lần sửa gần nhất. */
    public @Nullable Instant getDetailsChangedAt() {
        return detailsChangedAt != null ? detailsChangedAt : getUpdatedAt();
    }

    /** Đổi thông tin; chỉ khi có trường thật sự khác mới đặt lại lúc đổi. */
    void changeDetails(String newBankName, String newAccountNo, String newAccountHolder, Instant now) {
        // Ghi lại mốc cũ trước: lần ghi này sẽ đổi updated_at, kể cả khi chỉ ngừng dùng.
        this.detailsChangedAt = getDetailsChangedAt();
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
