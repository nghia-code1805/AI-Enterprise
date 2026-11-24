package vn.mep.platform.kernel;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** {@link Ids}: id v7 cho dòng ghi ngoài JPA (ADR 0010). Unit test thuần. */
class IdsTest {

    private static final int COUNT = 10_000;

    @Test
    void idsAreVersion7WithIetfVariant() {
        UUID id = Ids.newId();

        assertThat(id.version()).isEqualTo(7);
        assertThat(id.variant()).isEqualTo(2);
    }

    @Test
    void idsAreUnique() {
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < COUNT; i++) {
            seen.add(Ids.newId());
        }

        assertThat(seen).hasSize(COUNT);
    }

    /**
     * Trong một tiến trình, id sinh sau lớn hơn id sinh trước kể cả khi cả vạn id rơi vào vài mili giây (bộ sinh giữ bộ
     * đếm trong cùng một mili giây). So theo byte không dấu: {@code UUID.compareTo} so có dấu nên không phản ánh thứ tự
     * mà PostgreSQL dùng cho kiểu {@code uuid}.
     */
    @Test
    void idsIncreaseStrictlyWithinOneProcess() {
        byte[] previous = bytes(Ids.newId());
        for (int i = 0; i < COUNT; i++) {
            byte[] current = bytes(Ids.newId());
            assertThat(Arrays.compareUnsigned(current, previous))
                    .as("id thứ %d phải lớn hơn id trước nó", i)
                    .isPositive();
            previous = current;
        }
    }

    @Test
    void leadingBitsHoldTheCurrentTimeInMilliseconds() {
        long before = Instant.now().toEpochMilli();
        UUID id = Ids.newId();
        long after = Instant.now().toEpochMilli();

        long embeddedMillis = id.getMostSignificantBits() >>> 16;

        // Dung sai một giây phòng đồng hồ bước nhảy; bộ đếm trong cùng mili giây có thể đẩy sang mili giây kế tiếp.
        assertThat(embeddedMillis).isBetween(before - 1000, after + 1000);
    }

    private static byte[] bytes(UUID id) {
        return ByteBuffer.allocate(16)
                .putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits())
                .array();
    }
}
