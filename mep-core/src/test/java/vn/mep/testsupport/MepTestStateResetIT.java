package vn.mep.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import net.ttddyy.dsproxy.QueryCountHolder;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * {@link MepTestStateReset} (gắn sẵn trong {@link MepIntegrationTest}) đưa {@link MutableClock} và {@link SqlCounter}
 * về trạng thái ban đầu trước mỗi test. Test thứ nhất cố ý để lại đồng hồ đã tiến và số đếm SQL khác 0; test thứ hai
 * chạy ngay sau đó (thứ tự cố định bằng {@code @Order}) phải thấy cả hai đã sạch.
 */
@MepIntegrationTest
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MepTestStateResetIT {

    /** Thời điểm khởi tạo của bean {@code MutableClock} ở {@link MepTestDatabaseConfiguration}. */
    private static final Instant INITIAL_INSTANT = Instant.parse("2026-01-15T01:00:00Z");

    @Autowired
    MutableClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    @Order(1)
    void firstTestLeavesClockAdvancedAndSqlCounted() {
        clock.advance(Duration.ofDays(30));
        jdbc.sql("select 1").query(Integer.class).single();

        assertThat(clock.instant()).isNotEqualTo(INITIAL_INSTANT);
        assertThat(QueryCountHolder.getGrandTotal().getTotal()).isPositive();
    }

    @Test
    @Order(2)
    void nextTestStartsWithInitialClockAndZeroSqlCount() {
        assertThat(clock.instant()).isEqualTo(INITIAL_INSTANT);
        SqlCounter.assertTotalCount(0);
    }
}
