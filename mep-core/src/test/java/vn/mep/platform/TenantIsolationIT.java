package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.TenantFixtures.runAsTenant;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentRepository;

/**
 * Cách ly tenant bằng Row-Level Security (ADR 0004) trên PostgreSQL thật: dùng SQL viết tay (không qua entity)
 * để chứng minh lớp chặn nằm ở database, không ở code ứng dụng. Mọi test dùng chung một database nên mỗi test
 * tự sinh id và mã riêng, chỉ đếm theo id của mình.
 */
@MepIntegrationTest
class TenantIsolationIT {

    /** Mã SQLState của lỗi vi phạm policy RLS khi ghi ({@code new row violates row-level security policy}). */
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    SampleDocumentRepository repository;

    @Test
    void tenantBCannotReadTenantARowsWithHandwrittenSql() {
        UUID id = UUID.randomUUID();
        runAsTenant(TENANT_A, () -> tx.executeWithoutResult(status -> insertDocument(id, TENANT_A)));

        long seenByB = asTenant(TENANT_B, () -> tx.execute(status -> countById(id)));
        long seenByA = asTenant(TENANT_A, () -> tx.execute(status -> countById(id)));

        assertThat(seenByB).isZero();
        assertThat(seenByA).isEqualTo(1);
    }

    @Test
    void tenantBCannotUpdateOrDeleteTenantARows() {
        UUID id = UUID.randomUUID();
        runAsTenant(TENANT_A, () -> tx.executeWithoutResult(status -> insertDocument(id, TENANT_A)));

        int updatedByB = asTenant(
                TENANT_B,
                () -> tx.execute(status -> jdbc.sql(
                                "update tst.sample_document set amount = 999, status = 'POSTED' where id = :id")
                        .param("id", id)
                        .update()));
        int deletedByB = asTenant(
                TENANT_B,
                () -> tx.execute(status -> jdbc.sql("delete from tst.sample_document where id = :id")
                        .param("id", id)
                        .update()));
        String statusSeenByA = asTenant(
                TENANT_A,
                () -> tx.execute(status -> jdbc.sql("select status from tst.sample_document where id = :id")
                        .param("id", id)
                        .query(String.class)
                        .single()));
        long amountSeenByA = asTenant(
                TENANT_A,
                () -> tx.execute(status -> jdbc.sql("select amount from tst.sample_document where id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()));

        assertThat(updatedByB).isZero();
        assertThat(deletedByB).isZero();
        assertThat(statusSeenByA).isEqualTo("DRAFT");
        assertThat(amountSeenByA).isEqualTo(1000L);
    }

    @Test
    void insertingRowForAnotherTenantIsRejected() {
        UUID id = UUID.randomUUID();

        Throwable thrown = catchThrowable(() ->
                runAsTenant(TENANT_B, () -> tx.executeWithoutResult(status -> insertDocument(id, TENANT_A))));

        assertThat(thrown).isNotNull();
        assertThat(sqlStateOf(thrown)).isEqualTo(INSUFFICIENT_PRIVILEGE);
        long leaked = asTenant(TENANT_A, () -> tx.execute(status -> countById(id)));
        assertThat(leaked).isZero();
    }

    @Test
    void transactionWithoutTenantSeesNoRowsInsteadOfFailing() {
        UUID id = UUID.randomUUID();
        runAsTenant(TENANT_A, () -> tx.executeWithoutResult(status -> insertDocument(id, TENANT_A)));

        // Cùng luồng với transaction của A vừa xong: biến phiên không được còn sót lại.
        Long visibleWithoutTenant = tx.execute(status -> jdbc.sql("select count(*) from tst.sample_document")
                .query(Long.class)
                .single());

        assertThat(visibleWithoutTenant).isZero();
    }

    @Test
    void queryOutsideTransactionSeesNoRows() {
        UUID id = UUID.randomUUID();
        runAsTenant(TENANT_A, () -> tx.executeWithoutResult(status -> insertDocument(id, TENANT_A)));

        long visible = jdbc.sql("select count(*) from tst.sample_document")
                .query(Long.class)
                .single();

        assertThat(visible).isZero();
    }

    @Test
    void tenantSettingDoesNotLeakToNextUseOfPooledConnection() {
        runAsTenant(TENANT_A, () -> tx.executeWithoutResult(status -> insertDocument(UUID.randomUUID(), TENANT_A)));

        for (int i = 0; i < 3; i++) {
            String setting = jdbc.sql("select coalesce(current_setting('app.tenant_id', true), '')")
                    .query(String.class)
                    .single();

            assertThat(setting).as("lần dùng lại connection thứ %d", i + 1).isEmpty();
        }
    }

    @Test
    void requiresNewTransactionAlsoCarriesTenant() {
        TransactionTemplate requiresNew = new TransactionTemplate(transactionManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        runAsTenant(
                TENANT_A,
                () -> tx.executeWithoutResult(outer -> {
                    int outerBackend = backendPid();
                    String outerTenant = currentTenantSetting();

                    requiresNew.executeWithoutResult(inner -> {
                        assertThat(backendPid())
                                .as("giao dịch lồng dùng connection khác")
                                .isNotEqualTo(outerBackend);
                        assertThat(currentTenantSetting()).isEqualTo(TENANT_A.toString());
                    });

                    assertThat(outerTenant).isEqualTo(TENANT_A.toString());
                    assertThat(currentTenantSetting()).isEqualTo(TENANT_A.toString());
                }));
    }

    @Test
    void tenantBCannotSeeTenantAEntitiesThroughJpa() {
        UUID id = asTenant(
                        TENANT_A, () -> repository.save(new SampleDocument("J-" + shortId(), new BigDecimal("1000"))))
                .requireId();

        Optional<SampleDocument> foundByB = asTenant(TENANT_B, () -> repository.findById(id));
        List<UUID> allSeenByB = asTenant(
                TENANT_B,
                () -> repository.findAll().stream()
                        .map(SampleDocument::requireId)
                        .toList());
        Optional<SampleDocument> foundByA = asTenant(TENANT_A, () -> repository.findById(id));

        assertThat(foundByB).isEmpty();
        assertThat(allSeenByB).doesNotContain(id);
        assertThat(foundByA).isPresent();
    }

    @Test
    void detachedEntityOfTenantACannotBeSavedInTenantB() {
        String originalCode = "J-" + shortId();
        UUID id = asTenant(TENANT_A, () -> repository.save(new SampleDocument(originalCode, new BigDecimal("1000"))))
                .requireId();
        SampleDocument detached =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        detached.rename("J-" + shortId());

        Throwable thrown = catchThrowable(() -> asTenant(TENANT_B, () -> repository.save(detached)));

        assertThat(thrown).isNotNull();
        long seenByB = asTenant(TENANT_B, () -> tx.execute(status -> countById(id)));
        SampleDocument seenByA =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        assertThat(seenByB).isZero();
        assertThat(seenByA.getCode()).isEqualTo(originalCode);
        assertThat(seenByA.getVersion()).isZero();
        assertThat(seenByA.getTenantId()).isEqualTo(TENANT_A);
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private void insertDocument(UUID id, UUID tenantId) {
        jdbc.sql("""
                        insert into tst.sample_document
                            (id, tenant_id, code, amount, status, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenantId, :code, 1000, 'DRAFT', 0, now(), :userId, now(), :userId)
                        """)
                .param("id", id)
                .param("tenantId", tenantId)
                .param("code", "T-" + id.toString().substring(0, 8))
                .param("userId", USER_A)
                .update();
    }

    private long countById(UUID id) {
        return jdbc.sql("select count(*) from tst.sample_document where id = :id")
                .param("id", id)
                .query(Long.class)
                .single();
    }

    private String currentTenantSetting() {
        return jdbc.sql("select current_setting('app.tenant_id')")
                .query(String.class)
                .single();
    }

    private int backendPid() {
        return jdbc.sql("select pg_backend_pid()").query(Integer.class).single();
    }

    /** SQLState của {@link SQLException} đầu tiên trong chuỗi nguyên nhân (Spring bọc lỗi JDBC thành DataAccessException). */
    private static String sqlStateOf(Throwable thrown) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        throw new AssertionError("Chuỗi nguyên nhân không có SQLException", thrown);
    }
}
