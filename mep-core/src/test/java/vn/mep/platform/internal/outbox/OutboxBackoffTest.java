package vn.mep.platform.internal.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Giãn cách thử lại của outbox: {@code min(10s × 2^(n−1), 1h)} (ADR 0017), không tràn số với n lớn. */
class OutboxBackoffTest {

    private final OutboxBackoff backoff = new OutboxBackoff(Duration.ofSeconds(10), Duration.ofHours(1));

    @Test
    void doublesFromTheInitialDelay() {
        assertThat(backoff.delayForAttempt(1)).isEqualTo(Duration.ofSeconds(10));
        assertThat(backoff.delayForAttempt(2)).isEqualTo(Duration.ofSeconds(20));
        assertThat(backoff.delayForAttempt(3)).isEqualTo(Duration.ofSeconds(40));
    }

    @Test
    void isCappedAtTheMaximum() {
        // Lần 9 là 10s × 2^8 = 2560s, còn dưới trần; lần 10 là 5120s nên bị kẹp về 3600s.
        assertThat(backoff.delayForAttempt(9)).isEqualTo(Duration.ofSeconds(2560));
        assertThat(backoff.delayForAttempt(10)).isEqualTo(Duration.ofSeconds(3600));
        assertThat(backoff.delayForAttempt(11)).isEqualTo(Duration.ofSeconds(3600));
    }

    @Test
    void neverOverflowsForHugeAttemptNumbers() {
        assertThat(backoff.delayForAttempt(100)).isEqualTo(Duration.ofHours(1));
        assertThat(backoff.delayForAttempt(Integer.MAX_VALUE)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void initialDelayAboveTheMaximumIsCapped() {
        OutboxBackoff odd = new OutboxBackoff(Duration.ofMinutes(5), Duration.ofMinutes(1));

        assertThat(odd.delayForAttempt(1)).isEqualTo(Duration.ofMinutes(1));
        assertThat(odd.delayForAttempt(7)).isEqualTo(Duration.ofMinutes(1));
    }

    @Test
    void attemptsStartAtOne() {
        assertThatThrownBy(() -> backoff.delayForAttempt(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> backoff.delayForAttempt(-3)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nonPositiveSettingsAreRejected() {
        assertThatThrownBy(() -> new OutboxBackoff(Duration.ZERO, Duration.ofHours(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OutboxBackoff(Duration.ofSeconds(10), Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
