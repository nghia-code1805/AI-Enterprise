package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.USER_B;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.sample.SampleAudited;
import vn.mep.testsupport.sample.SampleAuditedRepository;

/**
 * Chặn đổi {@code TenantContext} giữa một transaction (ADR 0011, ADR 0017). Transaction đặt {@code app.tenant_id} một lần lúc
 * bắt đầu, nên mở {@code TenantContext.runAs(B)} bên trong transaction của tenant A không đổi tenant của database: nếu code
 * vẫn chạy như thể đã đổi thì dữ liệu hai tenant lẫn vào nhau mà không có lỗi nào. Listener của Hibernate bắt chỗ đó: thực
 * thể của tenant này được nạp, thêm, sửa hoặc xóa khi {@code TenantContext} đã là tenant khác (hoặc không có tenant) thì ném
 * {@code IllegalStateException}.
 * <p>
 * Mọi IT dùng chung một database nên mỗi test dùng hai tenant ngẫu nhiên của riêng mình.
 */
@MepIntegrationTest
class TenantConsistencyIT {

    private static final String MESSAGE = "TenantContext đổi giữa transaction";

    @Autowired
    SampleAuditedRepository repository;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Test
    void switchingTenantInsideATransactionFailsOnLoad() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID id = saveAs(tenantA);

        // Transaction mở dưới A nên database vẫn thấy dòng của A; chỉ ngữ cảnh ứng dụng đã là B.
        Throwable thrown = catchThrowable(() -> inTenant(
                tenantA,
                () -> tx.execute(status -> TenantContext.callAs(tenantB, USER_B, () -> repository.findById(id)))));

        assertTenantSwitchFailure(thrown);
    }

    @Test
    void switchingTenantInsideATransactionFailsOnFlush() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        String name = "TC-" + shortId();

        // persist dưới A (gán tenant A), rồi flush khi ngữ cảnh đã là B: câu insert vẫn qua được RLS (database ở A) nên
        // chỉ listener chặn được.
        Throwable thrown = catchThrowable(() -> inTenant(
                tenantA,
                () -> tx.execute(status -> {
                    repository.save(new SampleAudited(name, BigDecimal.TEN));
                    TenantContext.runAs(tenantB, USER_B, repository::flush);
                    return null;
                })));

        assertTenantSwitchFailure(thrown);
        assertThat(countByName(tenantA, name)).isZero();
    }

    @Test
    void switchingTenantInsideATransactionFailsOnDelete() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID id = saveAs(tenantA);

        Throwable thrown = catchThrowable(() -> inTenant(
                tenantA,
                () -> tx.execute(status -> {
                    SampleAudited entity = repository.findById(id).orElseThrow();
                    TenantContext.runAs(tenantB, USER_B, () -> {
                        repository.delete(entity);
                        repository.flush();
                    });
                    return null;
                })));

        assertTenantSwitchFailure(thrown);
        assertThat(inTenant(tenantA, () -> repository.findById(id))).isPresent();
    }

    @Test
    void switchingTenantInsideATransactionFailsOnUpdate() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID id = saveAs(tenantA);

        Throwable thrown = catchThrowable(() -> inTenant(
                tenantA,
                () -> tx.execute(status -> {
                    SampleAudited entity = repository.findById(id).orElseThrow();
                    TenantContext.runAs(tenantB, USER_B, () -> {
                        entity.changeAmount(new BigDecimal("999"));
                        repository.flush();
                    });
                    return null;
                })));

        assertThat(causeChainOf(thrown))
                .anySatisfy(cause -> assertThat(cause).isInstanceOf(IllegalStateException.class));
        assertThat(inTenant(tenantA, () -> repository.findById(id).orElseThrow())
                        .getAmount())
                .isEqualByComparingTo("10");
    }

    @Test
    void loadingInsideATransactionWithoutAnyTenantContextFails() {
        UUID tenantA = UUID.randomUUID();
        UUID id = saveAs(tenantA);

        Throwable thrown = catchThrowable(() -> inTenant(
                tenantA, () -> tx.execute(status -> TenantContext.callWithoutTenant(() -> repository.findById(id)))));

        assertTenantSwitchFailure(thrown);
    }

    @Test
    void staysSilentWhenTheTenantContextMatchesTheEntityThroughoutTheTransaction() {
        UUID tenantA = UUID.randomUUID();
        String name = "TC-" + shortId();

        UUID id = inTenant(
                tenantA,
                () -> tx.execute(status -> {
                    SampleAudited saved = repository.saveAndFlush(new SampleAudited(name, BigDecimal.TEN));
                    SampleAudited loaded =
                            repository.findById(saved.requireId()).orElseThrow();
                    loaded.changeAmount(BigDecimal.ONE);
                    repository.flush();
                    // Lồng cùng tenant (như job gọi tiếp một service) không bị coi là đổi tenant.
                    TenantContext.runAs(tenantA, USER_A, () -> repository.delete(loaded));
                    repository.flush();
                    return saved.requireId();
                }));

        assertThat(inTenant(tenantA, () -> repository.findById(id))).isEmpty();
    }

    @Test
    void anotherTenantsRowsRemainInvisibleThroughRowLevelSecurity() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID id = saveAs(tenantA);

        // Transaction mở dưới B thật sự (không chỉ ngữ cảnh): RLS ẩn dòng của A, nên không có gì để nạp và không có
        // lỗi.
        assertThat(inTenant(tenantB, () -> repository.findById(id))).isEmpty();
    }

    // ---- hỗ trợ ----

    private UUID saveAs(UUID tenant) {
        return inTenant(
                tenant,
                () -> repository
                        .save(new SampleAudited("TC-" + shortId(), BigDecimal.TEN))
                        .requireId());
    }

    private static <T> T inTenant(UUID tenant, Supplier<T> action) {
        return TenantContext.callAs(tenant, USER_A, action);
    }

    private long countByName(UUID tenant, String name) {
        return inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("select count(*) from tst.sample_audited where name = :name")
                        .param("name", name)
                        .query(Long.class)
                        .single()));
    }

    private static void assertTenantSwitchFailure(Throwable thrown) {
        assertThat(thrown).isNotNull();
        assertThat(causeChainOf(thrown))
                .as("chuỗi nguyên nhân phải có IllegalStateException về việc đổi tenant giữa transaction")
                .anySatisfy(cause -> {
                    assertThat(cause).isInstanceOf(IllegalStateException.class);
                    assertThat(cause.getMessage()).contains(MESSAGE);
                });
    }

    private static List<Throwable> causeChainOf(Throwable thrown) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable cause = thrown; cause != null && !chain.contains(cause); cause = cause.getCause()) {
            chain.add(cause);
        }
        return chain;
    }

    private static String shortId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
