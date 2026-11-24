package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.USER_A;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.audit.AuditOrigin;
import vn.mep.platform.internal.json.PlatformJson;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.internal.security.SystemActor;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.sample.SampleAudited;
import vn.mep.testsupport.sample.SampleAuditedRepository;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentRepository;
import vn.mep.testsupport.security.WithMepUser;

/**
 * Nhật ký thay đổi {@code plt.audit_log} (mục 9, ADR 0017) trên PostgreSQL thật qua {@link SampleAudited}: một dòng cho mỗi
 * lần thêm, sửa, xóa, ghi trong cùng transaction với thay đổi và trước khi commit, đúng một lần; rollback thì không có dòng;
 * ghi dòng nhật ký lỗi thì commit thất bại; và bảng chỉ thêm (ứng dụng không sửa xóa được, chủ bảng cũng không).
 * <p>
 * Mọi IT dùng chung một database nên mỗi test dùng tenant ngẫu nhiên của riêng mình và chỉ đọc dòng nhật ký theo
 * {@code entity_id} của chính nó, không khẳng định số dòng toàn bảng.
 */
@MepIntegrationTest
class AuditLogIT {

    private static final Instant START = Instant.parse("2026-01-15T01:00:00Z");

    @Autowired
    SampleAuditedRepository repository;

    @Autowired
    SampleDocumentRepository documents;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Autowired
    PlatformJson json;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    @Test
    void insertRecordsNewValues() {
        clock.setInstant(START);
        UUID tenant = UUID.randomUUID();
        String name = uniqueName();

        SampleAudited saved = inTenant(tenant, () -> repository.save(new SampleAudited(name, new BigDecimal("100"))));

        List<AuditRow> rows = auditRows(tenant, saved.requireId());
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.action()).isEqualTo("INSERT");
            assertThat(row.entityType()).isEqualTo("tst.sample_audited");
            assertThat(row.tenantId()).isEqualTo(tenant);
            assertThat(row.occurredAt()).isEqualTo(START);
            assertThat(row.changes())
                    .doesNotContainKeys("tenantId", "version", "createdAt", "createdBy", "updatedAt", "updatedBy")
                    .containsEntry("name", Map.of("new", name))
                    .containsEntry("amount", Map.of("new", "100"))
                    .containsEntry("active", Map.of("new", true))
                    .containsEntry("validFrom", Collections.singletonMap("new", null));
        });
    }

    @Test
    void updatingADetachedEntityRecordsOldAndNewValues() {
        UUID tenant = UUID.randomUUID();
        UUID id = inTenant(tenant, () -> repository.save(new SampleAudited(uniqueName(), new BigDecimal("100"))))
                .requireId();
        // Nạp rồi đóng transaction: thực thể tách rời, sửa ngoài phiên, rồi lưu ở transaction mới (merge).
        SampleAudited detached = inTenant(tenant, () -> repository.findById(id).orElseThrow());
        detached.changeAmount(new BigDecimal("250"));

        inTenant(tenant, () -> repository.save(detached));

        List<AuditRow> rows = auditRows(tenant, id);
        assertThat(rows).extracting(AuditRow::action).containsExactly("INSERT", "UPDATE");
        assertThat(rows.get(1).changes()).containsOnlyKeys("amount");
        assertThat(rows.get(1).changes()).containsEntry("amount", Map.of("old", "100", "new", "250"));
    }

    @Test
    void updateRecordsOnlyTheChangedProperties() {
        UUID tenant = UUID.randomUUID();
        UUID id = inTenant(tenant, () -> repository.save(new SampleAudited(uniqueName(), new BigDecimal("100"))))
                .requireId();

        inTenant(
                tenant,
                () -> tx.execute(status -> {
                    SampleAudited entity = repository.findById(id).orElseThrow();
                    entity.deactivate();
                    entity.validFrom(LocalDate.of(2026, 3, 1));
                    return null;
                }));

        AuditRow update = auditRows(tenant, id).get(1);
        assertThat(update.action()).isEqualTo("UPDATE");
        assertThat(update.changes()).containsOnlyKeys("active", "validFrom");
        assertThat(update.changes()).containsEntry("active", Map.of("old", true, "new", false));
        assertThat(update.changes()).containsEntry("validFrom", oldAndNew(null, "2026-03-01"));
    }

    @Test
    void updateOfOnlyExcludedPropertiesWritesNoAuditRow() {
        UUID tenant = UUID.randomUUID();
        UUID id = inTenant(tenant, () -> repository.save(new SampleAudited(uniqueName(), new BigDecimal("100"))))
                .requireId();
        long versionBefore = versionOf(tenant, id);

        // Chỉ đổi updatedAt (thuộc tính bị bỏ khỏi nhật ký): Hibernate vẫn chạy câu update và tăng version.
        inTenant(
                tenant,
                () -> tx.execute(status -> {
                    SampleAudited entity = repository.findById(id).orElseThrow();
                    ReflectionTestUtils.setField(entity, "updatedAt", Instant.parse("2020-01-01T00:00:00Z"));
                    return null;
                }));

        assertThat(versionOf(tenant, id)).isGreaterThan(versionBefore);
        assertThat(auditRows(tenant, id)).extracting(AuditRow::action).containsExactly("INSERT");
    }

    @Test
    void deleteRecordsOldValues() {
        UUID tenant = UUID.randomUUID();
        String name = uniqueName();
        UUID id = inTenant(tenant, () -> repository.save(new SampleAudited(name, new BigDecimal("100"))))
                .requireId();

        inTenant(tenant, () -> {
            repository.deleteById(id);
            return null;
        });

        List<AuditRow> rows = auditRows(tenant, id);
        assertThat(rows).extracting(AuditRow::action).containsExactly("INSERT", "DELETE");
        assertThat(rows.get(1).changes())
                .doesNotContainKeys("tenantId", "version", "createdAt", "createdBy", "updatedAt", "updatedBy")
                .containsEntry("name", Map.of("old", name))
                .containsEntry("amount", Map.of("old", "100"))
                .containsEntry("active", Map.of("old", true));
    }

    @Test
    @WithMepUser
    void actorSourceAndTraceAreRecorded() {
        clock.setInstant(START);
        UUID tenant = UUID.randomUUID();
        String traceId = "0123456789abcdef0123456789abcdef";
        MDC.put(TraceIds.MDC_KEY, traceId);
        SampleAudited saved;
        try {
            saved = AuditOrigin.callWith(
                    new AuditOrigin("HTTP PUT /api/x", "10.0.0.1"),
                    () -> inTenant(tenant, () -> repository.save(new SampleAudited(uniqueName(), BigDecimal.TEN))));
        } finally {
            MDC.remove(TraceIds.MDC_KEY);
        }

        assertThat(auditRows(tenant, saved.requireId())).singleElement().satisfies(row -> {
            assertThat(row.actorId()).isEqualTo(USER_A);
            assertThat(row.actorKind()).isEqualTo("USER");
            assertThat(row.source()).isEqualTo("HTTP PUT /api/x");
            assertThat(row.clientIp()).isEqualTo("10.0.0.1");
            assertThat(row.traceId()).isEqualTo(traceId);
            assertThat(row.occurredAt()).isEqualTo(START);
        });
    }

    @Test
    void sourceClientIpAndTraceAreEmptyOutsideAnyRequestOrJob() {
        UUID tenant = UUID.randomUUID();

        SampleAudited saved = inTenant(tenant, () -> repository.save(new SampleAudited(uniqueName(), BigDecimal.TEN)));

        assertThat(auditRows(tenant, saved.requireId())).singleElement().satisfies(row -> {
            assertThat(row.source()).isNull();
            assertThat(row.clientIp()).isNull();
            assertThat(row.traceId()).isNull();
        });
    }

    @Test
    void actorKindFollowsThePrincipal() {
        UUID tenant = UUID.randomUUID();

        UUID bySystem = saveUnderPrincipal(tenant, new MepAuthenticationToken(new SystemActor("job:x", Set.of())));
        UUID byService =
                saveUnderPrincipal(tenant, new MepAuthenticationToken(new ServiceClient("mep-integration", Set.of())));

        assertThat(auditRows(tenant, bySystem)).singleElement().satisfies(row -> {
            assertThat(row.actorKind()).isEqualTo("SYSTEM");
            assertThat(row.actorId()).isEqualTo(TenantContext.SYSTEM_USER_ID);
        });
        assertThat(auditRows(tenant, byService)).singleElement().satisfies(row -> {
            assertThat(row.actorKind()).isEqualTo("SERVICE");
            assertThat(row.actorId()).isEqualTo(TenantContext.SYSTEM_USER_ID);
        });
    }

    @Test
    void withoutPrincipalTheKindComesFromTheTenantContextUser() {
        UUID tenant = UUID.randomUUID();

        UUID byUser = TenantContext.callAs(
                tenant,
                USER_A,
                () -> repository
                        .save(new SampleAudited(uniqueName(), BigDecimal.ONE))
                        .requireId());
        UUID bySystem = TenantContext.callAs(
                tenant,
                TenantContext.SYSTEM_USER_ID,
                () -> repository
                        .save(new SampleAudited(uniqueName(), BigDecimal.ONE))
                        .requireId());

        assertThat(auditRows(tenant, byUser)).singleElement().satisfies(row -> {
            assertThat(row.actorKind()).isEqualTo("USER");
            assertThat(row.actorId()).isEqualTo(USER_A);
        });
        assertThat(auditRows(tenant, bySystem)).singleElement().satisfies(row -> {
            assertThat(row.actorKind()).isEqualTo("SYSTEM");
            assertThat(row.actorId()).isEqualTo(TenantContext.SYSTEM_USER_ID);
        });
    }

    @Test
    void rollbackLeavesNoAuditRow() {
        UUID tenant = UUID.randomUUID();
        String name = uniqueName();

        UUID id = inTenant(
                tenant,
                () -> tx.execute(status -> {
                    // saveAndFlush: sự kiện Hibernate đã chạy và dòng nhật ký đã chờ ghi; rollback thì phải bỏ hết.
                    UUID saved = repository
                            .saveAndFlush(new SampleAudited(name, BigDecimal.TEN))
                            .requireId();
                    status.setRollbackOnly();
                    return saved;
                }));

        assertThat(auditRows(tenant, id)).isEmpty();
        assertThat(countByName(tenant, name)).isZero();
    }

    @Test
    void eachChangeIsWrittenExactlyOnceAcrossSeveralFlushes() {
        UUID tenant = UUID.randomUUID();

        UUID id = inTenant(
                tenant,
                () -> tx.execute(status -> {
                    SampleAudited entity =
                            repository.saveAndFlush(new SampleAudited(uniqueName(), new BigDecimal("100")));
                    entity.changeAmount(new BigDecimal("150"));
                    repository.flush();
                    entity.changeAmount(new BigDecimal("200")); // flush ở commit
                    return entity.requireId();
                }));

        List<AuditRow> rows = auditRows(tenant, id);
        assertThat(rows).extracting(AuditRow::action).containsExactly("INSERT", "UPDATE", "UPDATE");
        assertThat(rows.get(1).changes()).containsEntry("amount", Map.of("old", "100", "new", "150"));
        assertThat(rows.get(2).changes()).containsEntry("amount", Map.of("old", "150", "new", "200"));
    }

    @Test
    void auditWriteFailureFailsTheCommit() {
        UUID tenant = UUID.randomUUID();
        String name = uniqueName();

        // Địa chỉ IP sai làm câu insert vào plt.audit_log lỗi (22P02): thay đổi không được commit mà thiếu dấu vết.
        Throwable thrown = catchThrowable(() -> AuditOrigin.callWith(
                new AuditOrigin("HTTP POST /api/x", "không-phải-địa-chỉ-ip"),
                () -> inTenant(tenant, () -> repository.save(new SampleAudited(name, BigDecimal.TEN)))));

        assertThat(thrown).isNotNull();
        assertThat(SqlStates.of(thrown)).isEqualTo("22P02");
        assertThat(countByName(tenant, name)).isZero();
    }

    @Test
    void rolledBackTransactionDoesNotLeakPendingRowsIntoTheNextTransactionOfTheSameSession() {
        UUID tenant = UUID.randomUUID();
        EntityManager em = entityManagerFactory.createEntityManager();
        SampleAudited first = new SampleAudited(uniqueName(), BigDecimal.ONE);
        SampleAudited second = new SampleAudited(uniqueName(), BigDecimal.TEN);
        try {
            TenantContext.runAs(tenant, USER_A, () -> {
                em.getTransaction().begin();
                setTenantOf(em, tenant);
                em.persist(first);
                em.flush();
                em.getTransaction().rollback();
                em.clear();

                em.getTransaction().begin();
                setTenantOf(em, tenant);
                em.persist(second);
                em.getTransaction().commit();
            });
        } finally {
            em.close();
        }

        assertThat(auditRows(tenant, first.requireId())).isEmpty();
        assertThat(auditRows(tenant, second.requireId()))
                .extracting(AuditRow::action)
                .containsExactly("INSERT");
    }

    @Test
    void nonAuditedEntityIsNotLogged() {
        UUID tenant = UUID.randomUUID();

        SampleDocument saved =
                inTenant(tenant, () -> documents.save(new SampleDocument("D-" + shortId(), new BigDecimal("1000"))));

        assertThat(auditRows(tenant, saved.requireId())).isEmpty();
    }

    @Test
    void appCannotUpdateOrDeleteAuditRows() {
        UUID tenant = UUID.randomUUID();
        UUID id = inTenant(tenant, () -> repository.save(new SampleAudited(uniqueName(), BigDecimal.TEN)))
                .requireId();

        Throwable updateThrown = catchThrowable(() -> inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("update plt.audit_log set action = 'DELETE' where entity_id = :id")
                        .param("id", id)
                        .update())));
        Throwable deleteThrown = catchThrowable(() -> inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("delete from plt.audit_log where entity_id = :id")
                        .param("id", id)
                        .update())));

        assertThat(SqlStates.of(updateThrown)).isEqualTo("42501");
        assertThat(SqlStates.of(deleteThrown)).isEqualTo("42501");
        assertThat(auditRows(tenant, id)).extracting(AuditRow::action).containsExactly("INSERT");
    }

    @Test
    void ownerCannotUpdateOrDeleteAuditRows() {
        UUID tenant = UUID.randomUUID();
        UUID id = inTenant(tenant, () -> repository.save(new SampleAudited(uniqueName(), BigDecimal.TEN)))
                .requireId();

        // Chủ bảng có quyền sửa xóa nhưng trigger plt.append_only() chặn (MEP03).
        assertThat(ownerSqlState(tenant, "update plt.audit_log set action = 'DELETE' where entity_id = '" + id + "'"))
                .isEqualTo("MEP03");
        assertThat(ownerSqlState(tenant, "delete from plt.audit_log where entity_id = '" + id + "'"))
                .isEqualTo("MEP03");
        assertThat(auditRows(tenant, id)).extracting(AuditRow::action).containsExactly("INSERT");
    }

    /** {@code truncate} không đi qua trigger từng dòng và chủ bảng có quyền này, nên cần trigger riêng "before truncate". */
    @Test
    void ownerCannotTruncateAuditLog() {
        assertThat(ownerSqlState(UUID.randomUUID(), "truncate plt.audit_log")).isEqualTo("MEP03");
    }

    // ---- hỗ trợ ----

    /** Chạy dưới tenant ngẫu nhiên của test, người dùng là {@code USER_A}. */
    private static <T> T inTenant(UUID tenant, Supplier<T> action) {
        return TenantContext.callAs(tenant, USER_A, action);
    }

    /** Lưu một bản ghi dưới {@code principal} cho trước (không qua {@code @WithMepUser}), rồi trả lại security context rỗng. */
    private UUID saveUnderPrincipal(UUID tenant, MepAuthenticationToken principal) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(principal);
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(
                    tenant,
                    TenantContext.SYSTEM_USER_ID,
                    () -> repository
                            .save(new SampleAudited(uniqueName(), BigDecimal.ONE))
                            .requireId());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private List<AuditRow> auditRows(UUID tenant, UUID entityId) {
        return inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("""
                                select tenant_id, actor_id, actor_kind, source, host(client_ip) as client_ip,
                                       trace_id, entity_type, action, changes::text as changes, occurred_at
                                from plt.audit_log where entity_id = :entityId order by id
                                """)
                        .param("entityId", entityId)
                        .query((rs, rowNum) -> new AuditRow(
                                rs.getObject("tenant_id", UUID.class),
                                rs.getObject("actor_id", UUID.class),
                                rs.getString("actor_kind"),
                                rs.getString("source"),
                                rs.getString("client_ip"),
                                rs.getString("trace_id"),
                                rs.getString("entity_type"),
                                rs.getString("action"),
                                readChanges(rs.getString("changes")),
                                rs.getObject("occurred_at", OffsetDateTime.class)
                                        .toInstant()))
                        .list()));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readChanges(String changesJson) {
        return json.read(changesJson, Map.class);
    }

    private long versionOf(UUID tenant, UUID id) {
        return inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("select version from tst.sample_audited where id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()));
    }

    private long countByName(UUID tenant, String name) {
        return inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("select count(*) from tst.sample_audited where name = :name")
                        .param("name", name)
                        .query(Long.class)
                        .single()));
    }

    /** Đặt {@code app.tenant_id} cho transaction của một {@code EntityManager} tự quản lý (không qua Spring). */
    private static void setTenantOf(EntityManager em, UUID tenant) {
        em.unwrap(Session.class).doWork(connection -> {
            try (PreparedStatement statement =
                    connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                statement.setString(1, tenant.toString());
                statement.execute();
            }
        });
    }

    /** SQLState khi chạy {@code sql} bằng {@code mep_owner} dưới {@code tenant}; {@code null} nếu không lỗi. Luôn rollback. */
    private static @Nullable String ownerSqlState(UUID tenant, String sql) {
        return MepPostgres.jdbcAs(MepPostgres.OWNER).execute((ConnectionCallback<@Nullable String>) connection -> {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement setTenant =
                        connection.prepareStatement("select set_config('app.tenant_id', ?, true)")) {
                    setTenant.setString(1, tenant.toString());
                    setTenant.execute();
                }
                try (Statement statement = connection.createStatement()) {
                    statement.execute(sql);
                    return null;
                }
            } catch (SQLException e) {
                return e.getSQLState();
            } finally {
                connection.rollback();
            }
        });
    }

    private static Map<String, @Nullable Object> oldAndNew(@Nullable Object oldValue, @Nullable Object newValue) {
        Map<String, @Nullable Object> map = new LinkedHashMap<>();
        map.put("old", oldValue);
        map.put("new", newValue);
        return map;
    }

    private static String uniqueName() {
        return "AUD-" + shortId();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private record AuditRow(
            UUID tenantId,
            UUID actorId,
            String actorKind,
            @Nullable String source,
            @Nullable String clientIp,
            @Nullable String traceId,
            String entityType,
            String action,
            Map<String, Object> changes,
            Instant occurredAt) {}
}
