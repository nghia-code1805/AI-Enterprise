package vn.mep.platform.internal.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.event.spi.PostUpdateEvent;
import org.hibernate.persister.entity.EntityPersister;
import org.junit.jupiter.api.Test;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.testsupport.MutableClock;

/**
 * {@link AuditEventListener} với sự kiện giả: nhánh mà một IT khó dựng, khi Hibernate báo "đã sửa" mà không có trạng thái
 * cũ. Thà làm flush thất bại còn hơn ghi một dòng chỉ có {@code new}, lặng lẽ phá hợp đồng "chỉ thuộc tính đổi, kèm cũ và
 * mới".
 */
class AuditEventListenerTest {

    private static final String AUDITED = "tst.Audited";

    private final AuditEventListener listener = new AuditEventListener(
            new AuditWriter(),
            new MutableClock(Instant.parse("2026-01-15T01:00:00Z"), ZoneOffset.UTC),
            new PlatformJson(),
            Map.of(AUDITED, "tst.audited"),
            Map.of());

    @Test
    void updateWithoutOldStateFailsTheFlushInsteadOfWritingAnIncompleteRow() {
        UUID id = UUID.randomUUID();
        PostUpdateEvent event = updateEvent(AUDITED, id, null);

        assertThatThrownBy(() -> listener.onPostUpdate(event))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("không có trạng thái cũ")
                .hasMessageContaining("tst.audited")
                .hasMessageContaining(id.toString());
    }

    @Test
    void updateWithoutOldStateOfAnEntityThatIsNotAuditedIsIgnored() {
        PostUpdateEvent event = updateEvent("tst.NotAudited", UUID.randomUUID(), null);

        assertThatCode(() -> listener.onPostUpdate(event)).doesNotThrowAnyException();
        assertThat(event.getOldState()).isNull();
    }

    private static PostUpdateEvent updateEvent(
            String entityName, UUID id, Object @org.jspecify.annotations.Nullable [] oldState) {
        EntityPersister persister = mock(EntityPersister.class);
        when(persister.getEntityName()).thenReturn(entityName);
        SharedSessionContractImplementor session = mock(SharedSessionContractImplementor.class);
        return new PostUpdateEvent(
                new Object(), id, new Object[] {"giá trị"}, oldState, new int[] {0}, persister, session);
    }
}
