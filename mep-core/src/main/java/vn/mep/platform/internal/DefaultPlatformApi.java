package vn.mep.platform.internal;

import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.internal.changefeed.ChangeFeedStore;
import vn.mep.platform.internal.outbox.OutboxStore;

/**
 * Cài đặt {@link PlatformApi}. Phần việc nằm ở các gói con của {@code internal}: {@code publish} ủy quyền cho
 * {@link OutboxStore#append} và {@code notifyChange} cho {@link ChangeFeedStore#append}, nơi giữ ràng buộc "phải có
 * transaction đang mở" ({@code Propagation.MANDATORY}).
 */
@Component
class DefaultPlatformApi implements PlatformApi {

    private final OutboxStore outboxStore;
    private final ChangeFeedStore changeFeedStore;

    DefaultPlatformApi(OutboxStore outboxStore, ChangeFeedStore changeFeedStore) {
        this.outboxStore = outboxStore;
        this.changeFeedStore = changeFeedStore;
    }

    @Override
    public UUID publish(String eventType, String aggregateType, UUID aggregateId, Object payload) {
        return outboxStore.append(eventType, aggregateType, aggregateId, payload);
    }

    @Override
    public void notifyChange(String topic, UUID entityId) {
        changeFeedStore.append(topic, entityId);
    }
}
