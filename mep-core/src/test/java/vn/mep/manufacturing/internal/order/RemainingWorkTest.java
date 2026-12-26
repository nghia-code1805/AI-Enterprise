package vn.mep.manufacturing.internal.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Số còn phải làm theo số tính tay ở docs/phases/gd5/data/README.md mục 12.5. */
class RemainingWorkTest {

    @Test
    void theNextOperationCannotReceiveMoreThanTheOneBeforeWillDeliver() {
        assertThat(remaining(done(60, 3), done(50, 2))).containsExactly("40", "48");
        assertThat(remaining(done(0, 0), done(0, 0))).containsExactly("100", "100");
        assertThat(remaining(done(105, 0), done(105, 0))).as("làm dư").containsExactly("0", "0");
        assertThat(remaining()).isEmpty();
    }

    private static List<String> remaining(RemainingWork.Done... done) {
        return RemainingWork.of(BigDecimal.valueOf(100), List.of(done)).stream()
                .map(BigDecimal::toPlainString)
                .toList();
    }

    private static RemainingWork.Done done(int good, int rejected) {
        return new RemainingWork.Done(BigDecimal.valueOf(good), BigDecimal.valueOf(rejected));
    }
}
