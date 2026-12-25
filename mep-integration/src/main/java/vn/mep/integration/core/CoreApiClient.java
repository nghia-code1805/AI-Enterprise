package vn.mep.integration.core;

import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import vn.mep.contracts.integration.IntegrationResultRequest;
import vn.mep.contracts.integration.TimePunchBatch;
import vn.mep.contracts.integration.TimePunchReceipt;
import vn.mep.contracts.security.MeResponse;

/**
 * Client REST của gateway gọi sang core-api. Mỗi request tự mang token client credentials của client
 * {@code mep-integration} (xem {@link CoreApiClientConfiguration}); lõi nhận ra đây là client dịch vụ chứ không phải
 * người dùng nên không có tenant, và quyền của nó (ví dụ {@code integration.callback:write}) do lõi cấp.
 * <p>
 * Lõi trả lỗi 4xx/5xx thì phương thức ném {@link org.springframework.web.client.RestClientResponseException} (401 khi
 * token sai hoặc thiếu audience {@code mep-core}, 403 khi thiếu quyền). Không lấy được token (Keycloak không trả lời trong
 * timeout, từ chối client, trả phản hồi hỏng) thì ném {@link org.springframework.security.oauth2.core.OAuth2AuthorizationException}
 * (mã {@code invalid_token_response} khi lỗi mạng hoặc timeout) trước cả khi gọi lõi. Lõi không với tới được
 * hoặc không trả lời trong timeout ({@code spring.http.clients.*}) thì ném
 * {@link org.springframework.web.client.ResourceAccessException}. Việc thử lại có giãn cách là của nơi gọi.
 */
public class CoreApiClient {

    private final RestClient restClient;

    /** @param restClient đã có base URL của lõi và interceptor đính token (xem {@link CoreApiClientConfiguration}) */
    public CoreApiClient(RestClient restClient) {
        this.restClient = restClient;
    }

    /**
     * Hỏi lõi "tôi là ai": {@code GET /api/me}. Với client dịch vụ là {@code kind = SERVICE} cùng các quyền được cấp.
     * Dùng để kiểm tra đường token và quyền của gateway còn thông.
     */
    public MeResponse me() {
        MeResponse me = restClient.get().uri("/api/me").retrieve().body(MeResponse.class);
        if (me == null) {
            throw new IllegalStateException("Lõi trả về thân rỗng cho GET /api/me");
        }
        return me;
    }

    /**
     * Báo kết quả của một việc tích hợp về lõi (ADR 0049). Mỗi việc một kết quả ở lõi nên gọi lại an toàn; trả về bình thường khi lõi đã
     * nhận (kể cả đã nhận từ lần trước).
     */
    public void sendIntegrationResult(UUID jobId, IntegrationResultRequest result) {
        restClient
                .post()
                .uri("/api/integration/jobs/{id}/result", jobId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(result)
                .retrieve()
                .toBodilessEntity();
    }

    /** Chuyển lượt quẹt của một máy chấm công. Trả về nghĩa là lõi đã ghi xong; gửi lại an toàn (ADR 0062). */
    public TimePunchReceipt sendTimePunches(TimePunchBatch batch) {
        TimePunchReceipt receipt = restClient
                .post()
                .uri("/api/integration/time-punches")
                .contentType(MediaType.APPLICATION_JSON)
                .body(batch)
                .retrieve()
                .body(TimePunchReceipt.class);
        if (receipt == null) {
            throw new IllegalStateException("Lõi trả về thân rỗng khi nhận lượt quẹt");
        }
        return receipt;
    }
}
