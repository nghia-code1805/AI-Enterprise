package vn.mep.platform.internal.outbox;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Nạp {@link OutboxProperties} cho tiến trình worker, nơi duy nhất dùng chúng (ADR 0017). */
@Configuration(proxyBeanMethods = false)
@Profile("worker")
@EnableConfigurationProperties(OutboxProperties.class)
class OutboxConfiguration {}
