package vn.mep.platform.internal;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.LegalParamValue;
import vn.mep.platform.PlatformApi;
import vn.mep.platform.internal.changefeed.ChangeFeedStore;
import vn.mep.platform.internal.iam.AppUser;
import vn.mep.platform.internal.iam.AppUserRepository;
import vn.mep.platform.internal.iam.AppUserStatus;
import vn.mep.platform.internal.legalparam.LegalParamService;
import vn.mep.platform.internal.outbox.OutboxStore;
import vn.mep.platform.internal.tenant.TenantInfo;

/**
 * Cài đặt {@link PlatformApi}. Phần việc nằm ở các gói con của {@code internal}: {@code publish} ủy quyền cho
 * {@link OutboxStore#append} và {@code notifyChange} cho {@link ChangeFeedStore#append}, nơi giữ ràng buộc "phải có
 * transaction đang mở" ({@code Propagation.MANDATORY}).
 */
@Component
class DefaultPlatformApi implements PlatformApi {

    private final OutboxStore outboxStore;
    private final ChangeFeedStore changeFeedStore;
    private final LegalParamService legalParams;
    private final TenantInfo tenantInfo;
    private final AppUserRepository users;

    DefaultPlatformApi(
            OutboxStore outboxStore,
            ChangeFeedStore changeFeedStore,
            LegalParamService legalParams,
            TenantInfo tenantInfo,
            AppUserRepository users) {
        this.outboxStore = outboxStore;
        this.changeFeedStore = changeFeedStore;
        this.legalParams = legalParams;
        this.tenantInfo = tenantInfo;
        this.users = users;
    }

    @Override
    public UUID publish(String eventType, String aggregateType, UUID aggregateId, Object payload) {
        return outboxStore.append(eventType, aggregateType, aggregateId, payload);
    }

    @Override
    public void notifyChange(String topic, UUID entityId) {
        changeFeedStore.append(topic, entityId);
    }

    @Override
    public LegalParamValue legalParam(String key, @Nullable String region, LocalDate on) {
        return legalParams.lookup(key, region, on);
    }

    @Override
    public long unhandledEventCount(Map<String, String> handlerByEventType) {
        return outboxStore.unhandledCount(handlerByEventType);
    }

    @Override
    public @Nullable String tenantName() {
        return tenantInfo.currentName();
    }

    @Override
    public boolean userActive(UUID userId) {
        return users.existsByIdAndStatus(userId, AppUserStatus.ACTIVE);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> userNames(Set<UUID> userIds) {
        return users.findAllById(userIds).stream()
                .collect(Collectors.toMap(AppUser::requireId, AppUser::getDisplayName));
    }
}
