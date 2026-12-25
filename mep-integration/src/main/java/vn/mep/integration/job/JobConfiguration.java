package vn.mep.integration.job;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Đồng hồ theo giờ Việt Nam và lịch của các bên làm việc. */
@Configuration(proxyBeanMethods = false)
class JobConfiguration {

    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Ho_Chi_Minh"));
    }

    /** Test đặt {@code mep.jobs.scheduling.enabled=false} rồi gọi thẳng {@code run()} của từng bên làm việc. */
    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ConditionalOnProperty(name = "mep.jobs.scheduling.enabled", havingValue = "true", matchIfMissing = true)
    static class Scheduling {}
}
