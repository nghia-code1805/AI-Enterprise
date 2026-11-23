package vn.mep.platform.internal.web.idempotency;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Cấu hình của bộ lọc {@code Idempotency-Key} (khóa {@code mep.web.idempotency.*} trong {@code application.yml}, ADR
 * 0014).
 *
 * @param ttl            thời gian giữ phản hồi đã lưu của một khóa; quá hạn thì khóa được coi như chưa dùng
 * @param maxRequestSize body tối đa của một {@code POST} cần khóa; quá thì 413. Body được đọc hết vào bộ nhớ để tính dấu
 *                       vân tay, nên đây cũng là bộ nhớ tối đa một request chiếm, và phải nhỏ hơn cỡ mảng byte lớn nhất
 *                       của Java
 */
@ConfigurationProperties("mep.web.idempotency")
record IdempotencyProperties(Duration ttl, DataSize maxRequestSize) {

    /** Body đọc vào một mảng byte, cộng một byte để nhận ra vượt giới hạn: không vượt cỡ mảng lớn nhất của JVM. */
    private static final long MAX_BUFFERABLE_BYTES = Integer.MAX_VALUE - 8L;

    IdempotencyProperties {
        // Kiểm null tường minh: giá trị đến từ cấu hình ngoài, thiếu khóa thì phải báo đúng tên khóa.
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException(
                    "mep.web.idempotency.ttl phải được khai báo và lớn hơn 0 (nhận được: " + ttl + ")");
        }
        if (maxRequestSize == null
                || maxRequestSize.toBytes() <= 0
                || maxRequestSize.toBytes() > MAX_BUFFERABLE_BYTES) {
            throw new IllegalArgumentException("mep.web.idempotency.max-request-size phải được khai báo, lớn hơn 0 và"
                    + " không quá " + MAX_BUFFERABLE_BYTES + " byte (nhận được: " + maxRequestSize + ")");
        }
    }
}
