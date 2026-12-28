package vn.mep.platform.internal.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.AuditTrail;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Yêu cầu tạo, khóa hoặc mở lại tài khoản của tenant, ánh xạ {@code plt.account_request} (ADR 0024). Dòng được <b>thêm</b> bằng JPA
 * dưới phạm vi tenant của người gửi; trạng thái đổi bằng hàm {@code SECURITY DEFINER} ({@link AccountRequestRegistry}), nên mọi
 * cột trừ {@code provisioned_at} là {@code updatable = false}: JPA chỉ ghi lại được việc đã tạo hồ sơ.
 */
@Entity
@Table(schema = "plt", name = "account_request")
@AuditTrail
public class AccountRequest extends TenantEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "request_type", nullable = false, updatable = false)
    private AccountRequestType requestType;

    @Column(name = "username", updatable = false, length = 100)
    private @Nullable String username;

    @Column(name = "email", updatable = false, length = 254)
    private @Nullable String email;

    @Column(name = "display_name", updatable = false, length = 200)
    private @Nullable String displayName;

    @Column(name = "user_id", updatable = false)
    private @Nullable UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, updatable = false)
    private AccountRequestStatus status;

    @Column(name = "claimed_by", updatable = false, length = 100)
    private @Nullable String claimedBy;

    @Column(name = "claimed_at", updatable = false)
    private @Nullable Instant claimedAt;

    @Column(name = "keycloak_sub", updatable = false)
    private @Nullable UUID keycloakSub;

    @Column(name = "completed_at", updatable = false)
    private @Nullable Instant completedAt;

    @Column(name = "reject_reason", updatable = false)
    private @Nullable String rejectReason;

    @Column(name = "provisioned_at")
    private @Nullable Instant provisionedAt;

    /** Dành cho JPA. */
    protected AccountRequest() {
        this.requestType = AccountRequestType.CREATE_USER;
        this.status = AccountRequestStatus.PENDING;
    }

    private AccountRequest(
            AccountRequestType requestType,
            @Nullable String username,
            @Nullable String email,
            @Nullable String displayName,
            @Nullable UUID userId) {
        this.requestType = requestType;
        this.username = username;
        this.email = email;
        this.displayName = displayName;
        this.userId = userId;
        this.status = AccountRequestStatus.PENDING;
    }

    /** Yêu cầu tạo tài khoản mới. */
    public static AccountRequest createUser(String username, String email, String displayName) {
        return new AccountRequest(
                AccountRequestType.CREATE_USER,
                Objects.requireNonNull(username, "username"),
                Objects.requireNonNull(email, "email"),
                Objects.requireNonNull(displayName, "displayName"),
                null);
    }

    /** Yêu cầu khóa tài khoản của hồ sơ {@code userId}. */
    public static AccountRequest disableUser(UUID userId) {
        return new AccountRequest(AccountRequestType.DISABLE_USER, null, null, null, Objects.requireNonNull(userId));
    }

    /** Yêu cầu mở lại tài khoản của hồ sơ {@code userId}. */
    public static AccountRequest enableUser(UUID userId) {
        return new AccountRequest(AccountRequestType.ENABLE_USER, null, null, null, Objects.requireNonNull(userId));
    }

    public AccountRequestType getRequestType() {
        return requestType;
    }

    public @Nullable String getUsername() {
        return username;
    }

    public @Nullable String getEmail() {
        return email;
    }

    public @Nullable String getDisplayName() {
        return displayName;
    }

    public @Nullable UUID getUserId() {
        return userId;
    }

    public AccountRequestStatus getStatus() {
        return status;
    }

    public @Nullable String getClaimedBy() {
        return claimedBy;
    }

    public @Nullable Instant getCompletedAt() {
        return completedAt;
    }

    /** {@code sub} của tài khoản Keycloak đã tạo: thành id của hồ sơ. */
    public @Nullable UUID getKeycloakSub() {
        return keycloakSub;
    }

    public @Nullable String getRejectReason() {
        return rejectReason;
    }

    public @Nullable Instant getProvisionedAt() {
        return provisionedAt;
    }

    /** Đánh dấu job đã tạo xong hồ sơ. */
    void markProvisioned(Instant at) {
        this.provisionedAt = Objects.requireNonNull(at, "at");
    }
}
