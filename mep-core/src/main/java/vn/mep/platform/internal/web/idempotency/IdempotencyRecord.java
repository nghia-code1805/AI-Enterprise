package vn.mep.platform.internal.web.idempotency;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Phản hồi 2xx đã lưu cho một khóa chống gửi trùng, ánh xạ {@code plt.idempotency_record}. Phạm vi khóa là
 * {@code (tenant, người dùng, khóa)}: tenant do {@link TenantEntity} gán từ {@code TenantContext}, người dùng và khóa
 * là hai field ở đây.
 * <p>
 * {@code requestHash} là dấu vân tay của request gốc; cùng khóa mà khác dấu vân tay là dùng sai khóa.
 * {@code expiresAt} đánh dấu hạn giữ: bản ghi quá hạn được coi như chưa có (job dọn làm ở M5).
 * <p>
 * {@code responseBody} ánh xạ {@code bytea} <b>không</b> dùng {@code @Lob}: trên PostgreSQL {@code @Lob} ánh xạ sang
 * {@code oid}. Mảng byte được sao chép khi nhận vào và khi trả ra nên bản ghi không đổi từ bên ngoài.
 */
@Entity
@Table(schema = "plt", name = "idempotency_record")
public class IdempotencyRecord extends TenantEntity {

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, updatable = false, length = 64)
    private String requestHash;

    @Column(name = "request_method", nullable = false, updatable = false, length = 10)
    private String requestMethod;

    @Column(name = "request_path", nullable = false, updatable = false)
    private String requestPath;

    @Column(name = "response_status", nullable = false, updatable = false)
    private int responseStatus;

    @Column(name = "response_content_type", updatable = false)
    private @Nullable String responseContentType;

    @Column(name = "response_location", updatable = false)
    private @Nullable String responseLocation;

    @Column(name = "response_etag", updatable = false)
    private @Nullable String responseEtag;

    @Column(name = "response_body", nullable = false, updatable = false)
    private byte[] responseBody;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    /** Dành cho JPA. */
    protected IdempotencyRecord() {
        this.userId = new UUID(0L, 0L);
        this.idempotencyKey = "";
        this.requestHash = "";
        this.requestMethod = "";
        this.requestPath = "";
        this.responseBody = new byte[0];
        this.expiresAt = Instant.EPOCH;
    }

    /**
     * Phản hồi cần lưu cho {@code (người dùng, khóa)} của tenant hiện tại (tenant gán lúc lưu).
     *
     * @param requestHash SHA-256 hex (64 ký tự) của request gốc
     * @param requestPath đường dẫn kèm query của request gốc
     * @param responseBody thân phản hồi; được sao chép, rỗng thì là mảng 0 byte
     * @param expiresAt hạn giữ bản ghi
     */
    public IdempotencyRecord(
            UUID userId,
            String idempotencyKey,
            String requestHash,
            String requestMethod,
            String requestPath,
            int responseStatus,
            @Nullable String responseContentType,
            @Nullable String responseLocation,
            @Nullable String responseEtag,
            byte[] responseBody,
            Instant expiresAt) {
        this.userId = Objects.requireNonNull(userId, "userId");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        this.requestHash = Objects.requireNonNull(requestHash, "requestHash");
        this.requestMethod = Objects.requireNonNull(requestMethod, "requestMethod");
        this.requestPath = Objects.requireNonNull(requestPath, "requestPath");
        this.responseStatus = responseStatus;
        this.responseContentType = responseContentType;
        this.responseLocation = responseLocation;
        this.responseEtag = responseEtag;
        this.responseBody = Arrays.copyOf(Objects.requireNonNull(responseBody, "responseBody"), responseBody.length);
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public UUID getUserId() {
        return userId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public String getRequestMethod() {
        return requestMethod;
    }

    public String getRequestPath() {
        return requestPath;
    }

    public int getResponseStatus() {
        return responseStatus;
    }

    public @Nullable String getResponseContentType() {
        return responseContentType;
    }

    public @Nullable String getResponseLocation() {
        return responseLocation;
    }

    public @Nullable String getResponseEtag() {
        return responseEtag;
    }

    /** Bản sao của thân phản hồi đã lưu; sửa bản sao không đổi bản ghi. */
    public byte[] getResponseBody() {
        return Arrays.copyOf(responseBody, responseBody.length);
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
