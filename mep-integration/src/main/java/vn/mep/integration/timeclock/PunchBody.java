package vn.mep.integration.timeclock;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;
import vn.mep.contracts.integration.TimePunchBatch;
import vn.mep.contracts.integration.TimePunchBatch.DevicePunch;

/**
 * Thân máy gửi: {@code {"punches":[{"cardNo":"0001","punchedAt":"2027-01-04T07:55:00+07:00"}]}}. Trường lạ là sai, để máy cấu hình nhầm
 * không đẩy được mẫu vân tay hay ảnh vào hệ thống.
 */
final class PunchBody {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            // Mã thẻ gửi dạng số đã mất số 0 ở đầu.
            .withCoercionConfig(
                    LogicalType.Textual,
                    config -> config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    private PunchBody() {}

    private record Body(@Nullable List<@Nullable Punch> punches) {}

    private record Punch(@Nullable String cardNo, @Nullable String punchedAt) {}

    /** Thân sai. Thông điệp trả cho máy nên không bao giờ mang nội dung nhận được, và không giữ lỗi gốc. */
    static final class InvalidBodyException extends Exception {

        private static final long serialVersionUID = 1L;

        InvalidBodyException(String message) {
            super(message);
        }
    }

    static List<DevicePunch> parse(byte[] content) throws InvalidBodyException {
        Body body;
        try {
            body = JSON.readValue(content, Body.class);
        } catch (JacksonException e) {
            throw new InvalidBodyException(
                    "Thân phải là JSON có đúng trường punches, mỗi lượt có đúng cardNo và punchedAt dạng chuỗi.");
        }
        if (body == null || body.punches() == null) {
            throw new InvalidBodyException("Thiếu punches.");
        }
        if (body.punches().size() > TimePunchBatch.MAX_PUNCHES) {
            throw new InvalidBodyException("Mỗi lần gửi tối đa " + TimePunchBatch.MAX_PUNCHES + " lượt.");
        }
        List<DevicePunch> punches = new ArrayList<>();
        for (Punch punch : body.punches()) {
            if (punch == null || punch.cardNo() == null || punch.punchedAt() == null) {
                throw new InvalidBodyException("Lượt " + (punches.size() + 1) + " thiếu cardNo hoặc punchedAt.");
            }
            punches.add(new DevicePunch(punch.cardNo(), time(punch.punchedAt(), punches.size() + 1)));
        }
        return punches;
    }

    private static Instant time(String value, int position) throws InvalidBodyException {
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeException e) {
            throw new InvalidBodyException(
                    "Lượt " + position + ": punchedAt phải có múi giờ, dạng 2027-01-04T07:55:00+07:00.");
        }
    }
}
