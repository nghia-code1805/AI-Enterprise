package vn.mep.platform.internal.outbox;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import vn.mep.platform.internal.security.Operators;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.CommonErrorCode;

/**
 * Công cụ của bên vận hành cho sự kiện outbox {@code FAILED} (ADR 0033, mục 4): liệt kê sự kiện {@code FAILED} của mọi tenant và
 * đưa một sự kiện về {@code PENDING} sau khi đã sửa nguyên nhân. Quyền {@code operator.outbox-event:read|update} của client dịch
 * vụ, không nằm trong {@code plt.permission}; thân kiểm thêm principal là client dịch vụ ({@link Operators#requireOperator}).
 */
@Service
public class OutboxOperatorService {

    private static final Logger log = LoggerFactory.getLogger(OutboxOperatorService.class);

    private final OutboxStore store;
    private final Clock clock;

    OutboxOperatorService(OutboxStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Sự kiện {@code FAILED} mới nhất trước, tối đa {@code limit} (1..500). */
    @PreAuthorize("hasAuthority('operator.outbox-event:read')")
    public List<FailedEvent> listFailed(int limit) {
        Operators.requireOperator();
        return store.listFailed(limit);
    }

    /**
     * Đưa sự kiện {@code FAILED} về {@code PENDING}: worker chạy lại các handler chưa xử lý xong sự kiện đó (handler đã xong không
     * chạy lại).
     *
     * @throws BusinessException {@code MEP-API-NOT-FOUND} khi không có sự kiện đó hoặc nó không ở {@code FAILED}
     */
    @PreAuthorize("hasAuthority('operator.outbox-event:update')")
    public void retry(UUID eventId) {
        String actor = Operators.requireOperator();
        if (!store.retryFailed(eventId, clock.instant())) {
            throw new BusinessException(CommonErrorCode.NOT_FOUND, "Không có sự kiện FAILED với id " + eventId + ".");
        }
        // WARN: dấu vết bền duy nhất của người đặt lại (cột updated_by là người dùng hệ thống, client vận hành không có
        // uuid).
        log.warn("Outbox: client vận hành {} đưa sự kiện FAILED {} về PENDING", actor, eventId);
    }
}
