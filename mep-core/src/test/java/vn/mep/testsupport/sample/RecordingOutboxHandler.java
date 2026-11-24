package vn.mep.testsupport.sample;

import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.MDC;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.OutboxHandler;
import vn.mep.platform.OutboxMessage;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.TenantContext;

/**
 * Nền chung của các handler outbox mẫu: ghi lại hoàn cảnh chạy vào {@link OutboxProbe} rồi làm lỗi nếu test đã đặt công
 * tắc. Mỗi handler mẫu chỉ phản ứng với loại sự kiện {@code tst.Outbox…Happened} của riêng nó, nên không chạm vào sự kiện
 * của test khác dùng chung database.
 */
abstract class RecordingOutboxHandler implements OutboxHandler<OutboxProbePayload> {

    private final OutboxProbe probe;
    private final String name;
    private final String eventType;
    private final Set<String> permissions;

    RecordingOutboxHandler(OutboxProbe probe, String name, String eventType, Set<String> permissions) {
        this.probe = probe;
        this.name = name;
        this.eventType = eventType;
        this.permissions = permissions;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String eventType() {
        return eventType;
    }

    @Override
    public Class<OutboxProbePayload> payloadType() {
        return OutboxProbePayload.class;
    }

    @Override
    public Set<String> permissions() {
        return permissions;
    }

    @Override
    public void handle(OutboxMessage message, OutboxProbePayload payload) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Set<String> authorities = authentication == null
                ? Set.of()
                : authentication.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .collect(Collectors.toUnmodifiableSet());
        probe.record(new OutboxProbe.Call(
                name,
                message.eventId(),
                TenantContext.currentTenantId().orElse(null),
                TenantContext.currentUserId().orElse(null),
                authorities,
                authentication == null ? null : authentication.getName(),
                MDC.get(TraceIds.MDC_KEY),
                TransactionSynchronizationManager.isActualTransactionActive(),
                payload));
        doWork(message);
        if (probe.consumeFailure(name)) {
            throw new IllegalStateException("handler " + name + " lỗi có chủ ý");
        }
    }

    /** Phần việc thêm của handler (mặc định không có); chạy trước khi công tắc lỗi được xét. */
    void doWork(OutboxMessage message) {}
}
