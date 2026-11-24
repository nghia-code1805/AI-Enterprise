package vn.mep.testsupport.sample;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.Ids;

/**
 * Service mẫu có {@code @Transactional} và ném lỗi sau khi đã ghi: dùng để dựng ca handler outbox <b>nuốt</b> lỗi của một
 * service như vậy. Service tham gia transaction của worker nên lỗi của nó đánh dấu transaction đó rollback-only; handler
 * nuốt lỗi rồi trả về bình thường cũng không làm transaction commit được. Nạp bằng {@code MepWorkerIntegrationTest}.
 */
@TestComponent
@Service
public class RollbackProbeService {

    private final JdbcClient jdbc;

    RollbackProbeService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Ghi một dòng {@code tst.sample_log} của {@code tenantId} rồi ném lỗi: dòng này phải biến mất cùng transaction. */
    @Transactional
    public void writeThenFail(UUID tenantId, String message) {
        insertLog(jdbc, tenantId, message);
        throw new IllegalStateException("service lỗi có chủ ý");
    }

    /** Ghi một dòng {@code tst.sample_log} trong transaction hiện tại (phải có tenant trong phiên để qua RLS). */
    static void insertLog(JdbcClient jdbc, UUID tenantId, String message) {
        jdbc.sql(
                        "insert into tst.sample_log (id, tenant_id, message, created_at) values (:id, :tenantId, :message, :at)")
                .param("id", Ids.newId())
                .param("tenantId", tenantId)
                .param("message", message)
                .param("at", OffsetDateTime.now(ZoneOffset.UTC))
                .update();
    }
}
