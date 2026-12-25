package vn.mep.platform.internal.integration;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.contracts.integration.IntegrationOutcome;
import vn.mep.contracts.integration.IntegrationResultRequest;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.security.Operators;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;
import vn.mep.platform.kernel.FieldViolation;
import vn.mep.platform.kernel.Ids;

/**
 * Nhận kết quả của một việc tích hợp từ gateway (ADR 0049, mục 4). Token của gateway không mang tenant: kết quả vào bảng qua hàm
 * {@code SECURITY DEFINER} {@code plt.accept_integration_result} tự tra tenant theo mã việc. Người gọi phải là client dịch vụ giữ
 * {@code integration.callback:write} (mã này không có trong {@code plt.permission}), kiểm thêm một lần trong thân. Mỗi việc một kết quả
 * nên gateway gửi lại an toàn, không cần {@code Idempotency-Key}.
 * <p>
 * Không {@code @Transactional}: đứng ngoài mọi tenant, một câu lệnh tự commit.
 */
@Service
public class IntegrationCallbackService {

    /** Cỡ tối đa của tệp kèm theo (XML hóa đơn): 2 MiB. */
    static final int MAX_DOCUMENT_BYTES = 2 * 1024 * 1024;

    private static final int MAX_BASE64_LENGTH = (MAX_DOCUMENT_BYTES + 2) / 3 * 4;

    private final JdbcClient jdbc;
    private final PlatformJson json;
    private final Clock clock;

    IntegrationCallbackService(JdbcClient jdbc, PlatformJson json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    /** @throws BusinessException {@code NOT_FOUND}, {@code VALIDATION}, {@code PAYLOAD_TOO_LARGE} */
    @PreAuthorize("hasAuthority('integration.callback:write')")
    public void accept(UUID jobId, IntegrationResultRequest result) {
        String client = Operators.requireOperator();
        byte @Nullable [] document = document(result);
        boolean succeeded = result.outcome() == IntegrationOutcome.SUCCEEDED;
        Object data = data(result);
        if (succeeded == (data == null)) {
            throw invalid("outcome", "Thành công thì phải kèm số liệu, bị từ chối thì để trống.");
        }
        if (succeeded == (result.error() != null && !result.error().isBlank())) {
            throw invalid("error", "Bắt buộc khi bị từ chối, để trống khi thành công.");
        }
        UUID stored = jdbc.sql("""
                        select plt.accept_integration_result(:id, :job, :outcome, cast(:error as text),
                            cast(:data as jsonb), cast(:document as bytea), cast(:sha256 as text), :client, :now)
                        """)
                .param("id", Ids.newId())
                .param("job", jobId)
                .param("outcome", result.outcome().name())
                .param("error", truncate(result.error()))
                .param("data", data == null ? null : json.write(data))
                .param("document", document)
                .param("sha256", document == null ? null : sha256(document))
                .param("client", client)
                .param("now", Timestamp.from(clock.instant()))
                .query(UUID.class)
                .optional()
                .orElse(null);
        if (stored == null) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không tìm thấy việc tích hợp " + jobId);
        }
    }

    /** Số liệu của kết quả: đúng một loại. Loại có hợp với việc hay không do bên áp kết quả kiểm. */
    private static @Nullable Object data(IntegrationResultRequest result) {
        if (result.einvoice() != null && result.bankStatement() != null) {
            throw invalid("bankStatement", "Mỗi kết quả chỉ mang một loại số liệu.");
        }
        return result.einvoice() != null ? result.einvoice() : result.bankStatement();
    }

    private static byte @Nullable [] document(IntegrationResultRequest result) {
        String encoded = result.documentBase64();
        if (encoded == null) {
            return null;
        }
        if (encoded.length() > MAX_BASE64_LENGTH) {
            throw new BusinessException(CommonErrorCode.PAYLOAD_TOO_LARGE, "Tệp kèm theo tối đa 2 MiB.");
        }
        byte[] document;
        try {
            document = Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException e) {
            throw invalid("documentBase64", "Không phải base64 hợp lệ.");
        }
        String expected = result.documentSha256();
        if (expected == null || !sha256(document).equals(expected.toLowerCase(Locale.ROOT))) {
            throw invalid("documentSha256", "Không khớp SHA-256 của tệp nhận được.");
        }
        return document;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM không có SHA-256", e);
        }
    }

    private static @Nullable String truncate(@Nullable String error) {
        return error == null || error.length() <= IntegrationJobStore.ERROR_MAX_LENGTH
                ? error
                : error.substring(0, IntegrationJobStore.ERROR_MAX_LENGTH);
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(
                CommonErrorCode.VALIDATION,
                "Kết quả tích hợp không hợp lệ.",
                List.of(new FieldViolation(field, message)));
    }
}
