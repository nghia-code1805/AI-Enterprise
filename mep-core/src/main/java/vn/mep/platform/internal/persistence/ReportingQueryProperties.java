package vn.mep.platform.internal.persistence;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Giới hạn của một lần đọc báo cáo (khóa {@code mep.reporting.query.*}).
 *
 * @param statementTimeout thời gian tối đa của một câu lệnh; quá thì báo cáo trả 503
 * @param retryAfter       sau một lần không nối được, trong khoảng này mọi lần đọc bị từ chối ngay mà không thử nối, để bản sao hỏng
 *                         không giữ hết luồng xử lý request
 */
@ConfigurationProperties("mep.reporting.query")
record ReportingQueryProperties(
        @DefaultValue("15s") Duration statementTimeout,
        @DefaultValue("10s") Duration retryAfter) {

    ReportingQueryProperties {
        if (!statementTimeout.isPositive()) {
            throw new IllegalArgumentException("mep.reporting.query.statement-timeout phải lớn hơn 0");
        }
        if (retryAfter.isNegative()) {
            throw new IllegalArgumentException("mep.reporting.query.retry-after không được âm");
        }
    }
}
