package vn.mep.platform.internal;

import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.internal.outbox.OutboxStore;

/**
 * Cài đặt {@link PlatformApi}. Phần việc nằm ở các gói con của {@code internal}: hiện {@code publish} ủy quyền cho
 * {@link OutboxStore#append}, nơi giữ ràng buộc "phải có transaction đang mở" ({@code Propagation.MANDATORY}).
 */
@Component
class DefaultPlatformApi implements PlatformApi {

    private final OutboxStore outboxStore;

    DefaultPlatformApi(OutboxStore outboxStore) {
        this.outboxStore = outboxStore;
    }

    @Override
    public UUID publish(String eventType, String aggregateType, UUID aggregateId, Object payload) {
        return outboxStore.append(eventType, aggregateType, aggregateId, payload);
    }
}
