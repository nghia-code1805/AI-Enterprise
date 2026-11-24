package vn.mep.testsupport.sample;

import java.util.Set;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.mep.platform.OutboxMessage;

/**
 * Handler mẫu của loại {@code tst.OutboxSwallowHappened}: tự ghi một dòng {@code tst.sample_log}, rồi gọi
 * {@link RollbackProbeService#writeThenFail} (một service {@code @Transactional} ném lỗi) và <b>nuốt</b> lỗi đó, nên thân
 * handler trả về bình thường dù transaction của worker đã bị đánh dấu rollback-only. Worker không được coi cặp này là xong:
 * phải ghi một lần thất bại, không có dòng {@code outbox_handled} và không dòng nào của handler còn lại. Dòng ghi mang
 * {@code message} dạng {@code "handler:<eventId>"} và {@code "service:<eventId>"}.
 */
@TestComponent
public class OutboxSwallowHandler extends RecordingOutboxHandler {

    public static final String NAME = "outbox-swallow";
    public static final String EVENT_TYPE = "tst.OutboxSwallowHappened";

    private final JdbcClient jdbc;
    private final RollbackProbeService service;

    OutboxSwallowHandler(OutboxProbe probe, JdbcClient jdbc, RollbackProbeService service) {
        super(probe, NAME, EVENT_TYPE, Set.of());
        this.jdbc = jdbc;
        this.service = service;
    }

    @Override
    void doWork(OutboxMessage message) {
        RollbackProbeService.insertLog(jdbc, message.tenantId(), "handler:" + message.eventId());
        try {
            service.writeThenFail(message.tenantId(), "service:" + message.eventId());
        } catch (IllegalStateException swallowed) {
            // Cố ý nuốt: transaction của worker đã rollback-only, handler không biết.
        }
    }
}
