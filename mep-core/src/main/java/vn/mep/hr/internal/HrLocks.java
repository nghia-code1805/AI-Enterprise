package vn.mep.hr.internal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.mep.platform.kernel.TenantContext;

/** Khóa advisory của nhân sự theo (tenant, tài nguyên), nhả khi transaction kết thúc. */
@Component
public class HrLocks {

    private final JdbcClient jdbc;

    HrLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Khóa độc quyền {@code resource} trong tenant hiện tại; gọi trong transaction đang chạy. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(String resource) {
        acquire("pg_advisory_xact_lock", resource);
    }

    /** Khóa chia sẻ: nhiều người giữ cùng lúc, chờ người giữ độc quyền. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockShared(String resource) {
        acquire("pg_advisory_xact_lock_shared", resource);
    }

    private void acquire(String function, String resource) {
        jdbc.sql("select " + function + "(hashtext(:resource), hashtext(cast(:tenant as text)))")
                .param("resource", resource)
                .param("tenant", TenantContext.requireTenantId())
                .query(resultSet -> {});
    }
}
