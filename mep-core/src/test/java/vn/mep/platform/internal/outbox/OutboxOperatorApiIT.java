package vn.mep.platform.internal.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.mep.testsupport.web.ApiRequests.postJson;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.TestPrincipals;

/**
 * Công cụ đặt lại sự kiện outbox {@code FAILED} của đội vận hành ({@code /api/operator/outbox-events}, ADR 0033, mục 4): liệt kê
 * sự kiện {@code FAILED} của mọi tenant (không lộ nội dung), đưa một sự kiện về {@code PENDING} với số lần thử 0; chỉ client dịch
 * vụ có {@code operator.outbox-event:*}, người dùng của tenant mang chuỗi quyền đó vẫn bị từ chối.
 */
@MepIntegrationTest
@AutoConfigureMockMvc
class OutboxOperatorApiIT {

    private static final Instant NOW = Instant.parse("2026-06-02T01:00:00Z");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    private UUID tenant = UUID.randomUUID();

    private UUID eventId = UUID.randomUUID();

    @AfterEach
    void deleteEvent() {
        TenantFixtures.asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("delete from plt.outbox_event where id = :id")
                        .param("id", eventId)
                        .update()));
    }

    @Test
    void anOperatorListsAndResetsAFailedEvent() throws Exception {
        clock.setInstant(NOW);
        tenant = TenantFixtures.newTenant();
        eventId = insertFailed(tenant);

        mvc.perform(get("/api/operator/outbox-events").param("limit", "500").with(operator()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].eventId", Matchers.hasItem(eventId.toString())))
                .andExpect(jsonPath("$[0].payload").doesNotExist());
        mvc.perform(get("/api/operator/outbox-events").param("limit", "501").with(operator()))
                .andExpect(status().isBadRequest());

        mvc.perform(postJson("/api/operator/outbox-events/" + eventId + "/retry", "{}")
                        .with(authentication(TestPrincipals.user(
                                tenant,
                                UUID.randomUUID(),
                                "operator.outbox-event:read",
                                "operator.outbox-event:update"))))
                .andExpect(status().isForbidden());

        mvc.perform(postJson("/api/operator/outbox-events/" + eventId + "/retry", "{}")
                        .with(operator()))
                .andExpect(status().isNoContent());
        Map<String, Object> row = TenantFixtures.asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql(
                                "select status, attempts, last_error, available_at from plt.outbox_event where id = :id")
                        .param("id", eventId)
                        .query()
                        .singleRow()));
        assertThat(Objects.requireNonNull(row).get("status")).isEqualTo("PENDING");
        assertThat(row.get("attempts")).isEqualTo(0);
        assertThat(row.get("last_error")).isNull();

        mvc.perform(postJson("/api/operator/outbox-events/" + eventId + "/retry", "{}")
                        .with(operator()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEP-API-NOT-FOUND"));
    }

    private UUID insertFailed(UUID tenant) {
        UUID id = Ids.newId();
        TenantFixtures.asTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("""
                        insert into plt.outbox_event (id, tenant_id, event_type, aggregate_type, aggregate_id, payload,
                            status, attempts, available_at, last_error, version, created_at, created_by, updated_at,
                            updated_by)
                        values (:id, :tenant, 'tst.OperatorRetryProbe', 'tst.sample_voucher', :aggregate,
                            cast('{"secret":"x"}' as jsonb), 'FAILED', 10, now(), 'IllegalStateException', 0, now(),
                            :user, now(), :user)
                        """)
                        .param("id", id)
                        .param("tenant", tenant)
                        .param("aggregate", UUID.randomUUID())
                        .param("user", TenantContext.SYSTEM_USER_ID)
                        .update()));
        return id;
    }

    private static RequestPostProcessor operator() {
        return authentication(new MepAuthenticationToken(
                new ServiceClient("mep-ops", Set.of("operator.outbox-event:read", "operator.outbox-event:update"))));
    }
}
