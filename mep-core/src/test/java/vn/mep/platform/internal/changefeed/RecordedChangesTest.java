package vn.mep.platform.internal.changefeed;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Tập "đã báo trong transaction" của change feed: gộp trùng, và theo savepoint (rollback về savepoint quên cái ghi sau nó, nhớ
 * cái ghi trước nó). Savepoint hôm nay không tới được qua {@code JpaTransactionManager}, nên test gọi đúng các hàm callback mà
 * Spring sẽ gọi khi có savepoint.
 */
class RecordedChangesTest {

    private static final UUID TENANT = UUID.fromString("0193a000-0000-7000-8000-00000000000a");
    private static final String TOPIC = "tst.sample_voucher";

    private final UUID kept = UUID.randomUUID();
    private final UUID undone = UUID.randomUUID();
    private final RecordedChanges recorded = new RecordedChanges();

    @Test
    void sameKeyIsReportedOnlyOnce() {
        assertThat(recorded.firstTime(TENANT, TOPIC, kept)).isTrue();
        assertThat(recorded.firstTime(TENANT, TOPIC, kept)).isFalse();
        assertThat(recorded.firstTime(TENANT, "tst.sample_order", kept))
                .as("khác topic")
                .isTrue();
        assertThat(recorded.firstTime(UUID.randomUUID(), TOPIC, kept))
                .as("khác tenant")
                .isTrue();
    }

    @Test
    void rollbackToSavepointForgetsWhatWasRecordedAfterIt() {
        Object savepoint = new Object();
        recorded.firstTime(TENANT, TOPIC, kept);
        recorded.savepoint(savepoint);
        assertThat(recorded.firstTime(TENANT, TOPIC, undone)).isTrue();
        assertThat(recorded.firstTime(TENANT, TOPIC, kept)).isFalse();

        recorded.savepointRollback(savepoint);

        assertThat(recorded.firstTime(TENANT, TOPIC, undone))
                .as("dòng đã mất theo savepoint: phải ghi lại")
                .isTrue();
        assertThat(recorded.firstTime(TENANT, TOPIC, kept))
                .as("ghi trước savepoint: vẫn nhớ")
                .isFalse();
    }

    @Test
    void rollbackToTheSameSavepointTwiceRestoresTheSameSnapshot() {
        Object savepoint = new Object();
        recorded.savepoint(savepoint);
        recorded.firstTime(TENANT, TOPIC, undone);
        recorded.savepointRollback(savepoint);
        recorded.firstTime(TENANT, TOPIC, undone);

        recorded.savepointRollback(savepoint);

        assertThat(recorded.firstTime(TENANT, TOPIC, undone)).isTrue();
    }

    @Test
    void rollbackToUnknownSavepointForgetsEverythingRatherThanLoseAChange() {
        recorded.firstTime(TENANT, TOPIC, kept);

        recorded.savepointRollback(new Object());

        assertThat(recorded.firstTime(TENANT, TOPIC, kept))
                .as("ghi thừa một dòng còn hơn mất thay đổi")
                .isTrue();
    }
}
