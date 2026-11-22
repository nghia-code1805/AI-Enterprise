package vn.mep.testsupport;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class MutableClockTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Test
    void advanceMovesInstant() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-15T01:00:00Z"), ZONE);

        clock.advance(Duration.ofHours(1));
        clock.advance(Duration.ofMinutes(30));

        assertThat(clock.instant()).isEqualTo(Instant.parse("2026-01-15T02:30:00Z"));
        assertThat(clock.millis())
                .isEqualTo(Instant.parse("2026-01-15T02:30:00Z").toEpochMilli());
    }

    @Test
    void setInstantOverridesInstant() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-15T01:00:00Z"), ZONE);

        clock.setInstant(Instant.parse("2027-03-01T00:00:00Z"));

        assertThat(clock.instant()).isEqualTo(Instant.parse("2027-03-01T00:00:00Z"));
    }

    @Test
    void zoneIsKept() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-15T01:00:00Z"), ZONE);

        assertThat(clock.getZone()).isEqualTo(ZONE);
        Clock utcView = clock.withZone(ZoneId.of("UTC"));
        assertThat(utcView.getZone()).isEqualTo(ZoneId.of("UTC"));
        // Đồng hồ đổi múi giờ vẫn dùng chung nguồn thời điểm.
        clock.advance(Duration.ofDays(1));
        assertThat(utcView.instant()).isEqualTo(clock.instant());
    }
}
