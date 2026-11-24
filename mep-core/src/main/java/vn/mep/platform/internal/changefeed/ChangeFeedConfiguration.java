package vn.mep.platform.internal.changefeed;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Nạp {@link ChangeFeedProperties} cho cả hai profile: api đọc {@code max-changes} (trả về cho giao diện), worker đọc
 * {@code retention} (job dọn). Không gắn profile nên không khai hai lần.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ChangeFeedProperties.class)
class ChangeFeedConfiguration {}
