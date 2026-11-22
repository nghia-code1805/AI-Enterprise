package vn.mep.platform.internal.time;

import java.time.Clock;
import java.time.ZoneId;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Bean {@link Clock} của lõi. Code nghiệp vụ nhận {@code Clock} qua constructor thay vì gọi
 * {@code LocalDate.now()}: test cố định được thời điểm (ca chuyển giao tham số pháp lý, kỳ kế toán), và
 * {@code ArchitectureRulesTest} chặn mọi lời gọi {@code now()} không truyền {@code Clock}.
 */
@Configuration(proxyBeanMethods = false)
class TimeConfiguration {

    /** Múi giờ nghiệp vụ của MEP: giờ Việt Nam. */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Bean
    Clock clock() {
        return Clock.system(BUSINESS_ZONE);
    }
}
