package vn.mep.integration.timeclock;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import vn.mep.contracts.integration.TimePunchBatch;
import vn.mep.contracts.integration.TimePunchBatch.DevicePunch;
import vn.mep.integration.core.CoreApiClient;

/**
 * Máy chấm công gửi lượt quẹt ({@code POST /api/timeclock/punches}, ADR 0062). Chuyển ngay về lõi và chỉ trả 200 khi lõi đã ghi xong, nên
 * gateway không phải giữ dữ liệu cá nhân nào: chưa được 200 thì máy giữ lượt và gửi lại.
 * <p>
 * Đường này mở ra ngoài mạng nội bộ. Mọi phản hồi dựng thẳng ở đây, không mang lại nội dung nhận được; log chỉ có loại lỗi.
 */
@RestController
class TimePunchController {

    static final String KEY_HEADER = "X-Device-Key";
    static final int MAX_BYTES = 256 * 1024;

    private static final Logger log = LoggerFactory.getLogger(TimePunchController.class);
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final String RETRY_SECONDS = "30";

    private final CoreApiClient core;

    TimePunchController(CoreApiClient core) {
        this.core = core;
    }

    /** Lỗi trả cho máy. */
    record DeviceError(String error) {}

    @PostMapping("/api/timeclock/punches")
    ResponseEntity<?> receive(
            @RequestHeader(name = KEY_HEADER, required = false) @Nullable String key, HttpServletRequest request)
            throws IOException {
        if (key == null || !KEY.matcher(key).matches()) {
            return invalidKey();
        }
        if (request.getContentLengthLong() > MAX_BYTES) {
            return tooLarge();
        }
        byte[] content = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (content.length > MAX_BYTES) {
            return tooLarge();
        }
        List<DevicePunch> punches;
        try {
            punches = PunchBody.parse(content);
        } catch (PunchBody.InvalidBodyException e) {
            return error(HttpStatus.BAD_REQUEST, String.valueOf(e.getMessage()));
        }
        try {
            return ResponseEntity.ok(core.sendTimePunches(new TimePunchBatch(sha256(key), punches)));
        } catch (RestClientResponseException e) {
            // Lõi chỉ trả 422 ở đường này khi khóa không ứng với máy đang dùng nào.
            if (e.getStatusCode().isSameCodeAs(HttpStatus.UNPROCESSABLE_CONTENT)) {
                return invalidKey();
            }
            return unavailable("lõi trả " + e.getStatusCode().value());
        } catch (RestClientException | OAuth2AuthorizationException e) {
            return unavailable(e.getClass().getSimpleName());
        }
    }

    private static ResponseEntity<DeviceError> invalidKey() {
        return error(HttpStatus.UNAUTHORIZED, "Khóa máy ở header " + KEY_HEADER + " thiếu, sai hoặc đã thay.");
    }

    private static ResponseEntity<DeviceError> tooLarge() {
        return error(HttpStatus.CONTENT_TOO_LARGE, "Mỗi lần gửi tối đa 256 KiB.");
    }

    private static ResponseEntity<DeviceError> unavailable(String cause) {
        log.warn("Chưa chuyển được lượt quẹt về lõi: {}", cause);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_SECONDS)
                .body(new DeviceError("Chưa ghi được, giữ lượt quẹt và gửi lại sau."));
    }

    private static ResponseEntity<DeviceError> error(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(new DeviceError(message));
    }

    private static String sha256(String key) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM không có SHA-256", e);
        }
    }
}
