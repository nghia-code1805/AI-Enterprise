package vn.mep.platform.internal.document;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepWorkerIntegrationTest;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;
import vn.mep.testsupport.sample.SampleVoucherService;

/** Việc {@code document-index-check} (ADR 0073): bổ sung chứng từ chưa có ở mục lục, sửa dòng sai, bỏ dòng thừa, không đụng dòng đúng. */
@MepWorkerIntegrationTest
class DocumentIndexJobIT {

    private static final UUID USER = UUID.randomUUID();

    @Autowired
    DocumentIndexJob job;

    @Autowired
    SampleVoucherService service;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    private UUID tenant = UUID.randomUUID();

    /** Chạy sau khi context đã migrate: khởi tạo ở trường thì hỏng khi lớp này chạy đầu tiên. */
    @BeforeEach
    void newTenant() {
        tenant = TenantFixtures.newTenant();
    }

    @Test
    void theJobRepairsWhatDriftedAndLeavesTheRestAlone() {
        UUID missing = pending();
        UUID wrong = pending();
        UUID newer = pending();
        UUID fine = pending();
        UUID orphan = UUID.randomUUID();
        sql("delete from plt.document_index where id = :id", missing);
        sql(
                "update plt.document_index set status = 'DRAFT', submitted_by = null, submitted_at = null where id = :id",
                wrong);
        // Dòng mới hơn lúc job đọc chứng từ: người dùng vừa sửa xong, job không được ghi đè bằng bản cũ.
        sql("update plt.document_index set summary = 'mới hơn', doc_version = 99 where id = :id", newer);
        sql("update plt.document_index set summary = 'không đụng' where id = :id", fine);
        sql(
                "insert into plt.document_index select '" + orphan
                        + "', tenant_id, document_type, org_unit_id, doc_date,"
                        + " doc_no, status, summary, party_kind, party_id, amount, separation_level, extra_levels,"
                        + " approval_flow_type, requires_configured_flow, submitted_by, submitted_at, doc_version, created_by,"
                        + " updated_at from plt.document_index where id = :id",
                fine);

        job.run();

        assertThat(value("status", missing)).isEqualTo("PENDING_APPROVAL");
        assertThat(value("submitted_by", missing)).isEqualTo(USER.toString());
        assertThat(value("status", wrong)).isEqualTo("PENDING_APPROVAL");
        assertThat(value("submitted_by", wrong)).isEqualTo(USER.toString());
        assertThat(value("summary", newer)).isEqualTo("mới hơn");
        assertThat(value("summary", fine)).isEqualTo("không đụng");
        assertThat(value("count(*)", orphan)).isEqualTo("0");
        assertThat(lastRun("status")).isEqualTo("SUCCEEDED");

        job.run();
        assertThat(lastRun("processed_count"))
                .as("chạy lại không còn gì để sửa")
                .isEqualTo("0");
    }

    /** Đã có lần chạy xong thì lúc khởi động không chạy nữa. */
    @Test
    void theStartupRunHappensOnlyUntilTheFirstSuccess() {
        job.run();
        String before = lastRun("id");
        job.runFirstTime();
        assertThat(lastRun("id")).isEqualTo(before);
    }

    private UUID pending() {
        return as(() -> {
            UUID id = service.create(
                            SampleVoucherService.ORG_UNIT,
                            LocalDate.of(2026, 3, 15),
                            "SV" + UUID.randomUUID().toString().substring(0, 8),
                            new BigDecimal("1000"))
                    .requireId();
            service.submit(id);
            return id;
        });
    }

    private void sql(String statement, UUID id) {
        Integer changed = as(
                () -> tx.execute(status -> jdbc.sql(statement).param("id", id).update()));
        assertThat(changed).isEqualTo(1);
    }

    private String value(String column, UUID id) {
        return as(() -> tx.execute(
                status -> jdbc.sql("select cast(" + column + " as text) from plt.document_index where id = :id")
                        .param("id", id)
                        .query(String.class)
                        .single()));
    }

    private String lastRun(String column) {
        return jdbc.sql("select cast(" + column + " as text) from plt.job_run where job_name = 'document-index-check'"
                        + " order by id desc limit 1")
                .query(String.class)
                .single();
    }

    private <T> T as(Supplier<T> action) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(TestPrincipals.user(tenant, USER, "tst.voucher:create"));
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, USER, action);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
