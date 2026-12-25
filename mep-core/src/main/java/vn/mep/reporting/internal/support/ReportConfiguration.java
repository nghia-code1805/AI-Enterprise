package vn.mep.reporting.internal.support;

import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import vn.mep.platform.kernel.ReportingQueries;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ReportCacheProperties.class)
class ReportConfiguration {

    @Bean
    ReportReader reportReader(ReportingQueries queries, ReportCacheProperties properties) {
        return new ReportReader(queries, properties, Ticker.systemTicker());
    }
}
