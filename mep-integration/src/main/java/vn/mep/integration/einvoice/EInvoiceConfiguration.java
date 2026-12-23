package vn.mep.integration.einvoice;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Đồng hồ theo giờ Việt Nam (ngày hóa đơn) và lịch của {@link EInvoiceWorker}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EInvoiceProperties.class)
class EInvoiceConfiguration {

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Ho_Chi_Minh"));
    }

    /** Test đặt {@code mep.einvoice.scheduling.enabled=false} rồi gọi thẳng {@link EInvoiceWorker#run()}. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "mep.einvoice.scheduling.enabled", havingValue = "true", matchIfMissing = true)
    static class Scheduling {}
}
