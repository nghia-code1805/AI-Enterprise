package vn.mep.reporting.internal.support;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Bộ nhớ giữ kết quả báo cáo của từng core-api (khóa {@code mep.reporting.cache.*}).
 *
 * @param ttl        thời gian giữ, tính từ lúc tính xong; cộng độ trễ của bản sao phải dưới 20 giây (mục 9.7)
 * @param maxEntries số kết quả giữ tối đa
 */
@ConfigurationProperties("mep.reporting.cache")
record ReportCacheProperties(
        @DefaultValue("15s") Duration ttl,
        @DefaultValue("500") int maxEntries) {}
