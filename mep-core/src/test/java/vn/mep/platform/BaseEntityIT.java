package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.USER_B;
import static vn.mep.testsupport.TenantFixtures.asTenant;
import static vn.mep.testsupport.TenantFixtures.runAsTenant;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.sample.SampleDocument;
import vn.mep.testsupport.sample.SampleDocumentRepository;

/**
 * Thực thể nền ({@code BaseEntity}, {@code TenantEntity}) trên PostgreSQL thật qua {@link SampleDocument}: id UUID v7,
 * khóa lạc quan, cột nhật ký tạo/sửa lấy giờ từ {@code Clock} và người dùng từ {@code TenantContext}, và chặn lưu khi
 * không có tenant. Mọi test dùng chung một database nên mỗi test tự sinh mã riêng và tự đặt {@link MutableClock}.
 */
@MepIntegrationTest
class BaseEntityIT {

    private static final Instant START = Instant.parse("2026-01-15T01:00:00Z");

    @Autowired
    SampleDocumentRepository repository;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MutableClock clock;

    @Test
    void persistAssignsUuidV7IdAndAuditColumnsFromClockAndTenantContext() {
        clock.setInstant(START);

        SampleDocument saved =
                asTenant(TENANT_A, () -> repository.save(new SampleDocument(uniqueCode(), new BigDecimal("1000"))));

        UUID id = saved.requireId();
        assertThat(id.version()).isEqualTo(7);
        assertThat(saved.getVersion()).isZero();
        assertThat(saved.getCreatedAt()).isEqualTo(START);
        assertThat(saved.getCreatedBy()).isEqualTo(USER_A);
        assertThat(saved.getUpdatedAt()).isEqualTo(saved.getCreatedAt());
        assertThat(saved.getUpdatedBy()).isEqualTo(USER_A);
        assertThat(saved.getTenantId()).isEqualTo(TENANT_A);

        // Đọc lại từ database để chắc giá trị đã xuống cột, không chỉ nằm trong đối tượng.
        SampleDocument reloaded =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        assertThat(reloaded.getVersion()).isZero();
        assertThat(reloaded.getCreatedAt()).isEqualTo(START);
        assertThat(reloaded.getCreatedBy()).isEqualTo(USER_A);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(START);
        assertThat(reloaded.getTenantId()).isEqualTo(TENANT_A);
        assertThat(reloaded.getAmount()).isEqualByComparingTo("1000");
    }

    @Test
    void updateIncrementsVersionAndRefreshesModifiedAuditColumns() {
        clock.setInstant(START);
        UUID id = asTenant(TENANT_A, () -> repository.save(new SampleDocument(uniqueCode(), new BigDecimal("1000"))))
                .requireId();

        clock.advance(Duration.ofHours(1));
        runAsTenant(
                TENANT_A,
                () -> tx.executeWithoutResult(status -> {
                    SampleDocument document = repository.findById(id).orElseThrow();
                    document.rename(uniqueCode());
                }));

        SampleDocument reloaded =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        assertThat(reloaded.getVersion()).isEqualTo(1L);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(START.plus(Duration.ofHours(1)));
        assertThat(reloaded.getUpdatedBy()).isEqualTo(USER_A);
        assertThat(reloaded.getCreatedAt()).isEqualTo(START);
        assertThat(reloaded.getCreatedBy()).isEqualTo(USER_A);
    }

    @Test
    void updatedByChangesWhenAnotherUserUpdates() {
        clock.setInstant(START);
        UUID id = asTenant(TENANT_A, () -> repository.save(new SampleDocument(uniqueCode(), new BigDecimal("1000"))))
                .requireId();

        // Cùng tenant nhưng người dùng khác (USER_B) sửa, một giờ sau.
        clock.advance(Duration.ofHours(1));
        TenantContext.runAs(
                TENANT_A,
                USER_B,
                () -> tx.executeWithoutResult(status -> {
                    SampleDocument document = repository.findById(id).orElseThrow();
                    document.rename(uniqueCode());
                }));

        SampleDocument reloaded =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        assertThat(reloaded.getCreatedBy()).isEqualTo(USER_A);
        assertThat(reloaded.getCreatedAt()).isEqualTo(START);
        assertThat(reloaded.getUpdatedBy()).isEqualTo(USER_B);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(START.plus(Duration.ofHours(1)));
    }

    @Test
    void staleUpdateFailsWithOptimisticLock() {
        clock.setInstant(START);
        String originalCode = uniqueCode();
        SampleDocument stale =
                asTenant(TENANT_A, () -> repository.save(new SampleDocument(originalCode, new BigDecimal("1000"))));
        UUID id = stale.requireId();
        assertThat(stale.getVersion()).isZero();

        runAsTenant(
                TENANT_A,
                () -> tx.executeWithoutResult(status -> {
                    SampleDocument current = repository.findById(id).orElseThrow();
                    current.rename(uniqueCode());
                }));
        stale.rename(uniqueCode());

        Throwable thrown = catchThrowable(() -> asTenant(TENANT_A, () -> repository.save(stale)));

        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        SampleDocument reloaded =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        assertThat(reloaded.getVersion()).isEqualTo(1L);
        assertThat(reloaded.getCode()).isNotEqualTo(originalCode).isNotEqualTo(stale.getCode());
    }

    @Test
    void persistWithoutTenantContextFails() {
        String code = uniqueCode();

        Throwable thrown = catchThrowable(() -> repository.save(new SampleDocument(code, new BigDecimal("1000"))));

        assertThat(thrown).isNotNull();
        assertThat(causeChainOf(thrown))
                .as("chuỗi nguyên nhân phải có IllegalStateException về tenant")
                .anySatisfy(cause -> {
                    assertThat(cause).isInstanceOf(IllegalStateException.class);
                    assertThat(cause.getMessage()).contains("tenant");
                });
        assertThat(countByCode(TENANT_A, code)).isZero();
        assertThat(countByCode(TENANT_B, code)).isZero();
    }

    @Test
    void updateUnderAnotherTenantContextFailsAndKeepsRow() {
        clock.setInstant(START);
        String originalCode = uniqueCode();
        UUID id = asTenant(TENANT_A, () -> repository.save(new SampleDocument(originalCode, new BigDecimal("1000"))))
                .requireId();

        // Transaction mở dưới tenant A nhưng ngữ cảnh đổi sang B lúc flush: lớp chặn của TenantEntity phải bắt được.
        Throwable thrown = catchThrowable(() -> runAsTenant(
                TENANT_A,
                () -> tx.executeWithoutResult(status -> {
                    SampleDocument document = repository.findById(id).orElseThrow();
                    document.rename(uniqueCode());
                    runAsTenant(TENANT_B, repository::flush);
                })));

        assertThat(causeChainOf(thrown))
                .anySatisfy(cause -> assertThat(cause)
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("không được lưu chéo tenant"));
        SampleDocument reloaded =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        assertThat(reloaded.getCode()).isEqualTo(originalCode);
        assertThat(reloaded.getVersion()).isZero();
    }

    /**
     * {@code equals} so với proxy tách rời chưa nạp (lấy bằng {@code getReference}, transaction đã đóng) không được khởi
     * tạo proxy: khởi tạo sẽ ném {@code LazyInitializationException}. Chỉ chiều {@code entity.equals(proxy)} kiểm được:
     * {@code proxy.equals(...)} do Hibernate nạp thực thể trước khi mã của lớp nền chạy.
     */
    @Test
    void equalsAgainstDetachedUninitializedProxyDoesNotInitializeIt() {
        clock.setInstant(START);
        UUID id = asTenant(TENANT_A, () -> repository.save(new SampleDocument(uniqueCode(), new BigDecimal("1000"))))
                .requireId();
        UUID otherId = asTenant(
                        TENANT_A, () -> repository.save(new SampleDocument(uniqueCode(), new BigDecimal("2000"))))
                .requireId();
        SampleDocument proxy = asTenant(TENANT_A, () -> tx.execute(status -> repository.getReferenceById(id)));
        SampleDocument sameRow =
                asTenant(TENANT_A, () -> repository.findById(id).orElseThrow());
        SampleDocument otherRow =
                asTenant(TENANT_A, () -> repository.findById(otherId).orElseThrow());
        assertThat(Hibernate.isInitialized(proxy))
                .as("proxy phải chưa nạp, đã tách khỏi transaction")
                .isFalse();

        boolean sameId = sameRow.equals(proxy);
        boolean differentId = otherRow.equals(proxy);

        assertThat(sameId).isTrue();
        assertThat(differentId).isFalse();
        assertThat(Hibernate.isInitialized(proxy)).isFalse();
    }

    private long countByCode(UUID tenantId, String code) {
        return asTenant(
                tenantId,
                () -> tx.execute(status -> jdbc.sql("select count(*) from tst.sample_document where code = :code")
                        .param("code", code)
                        .query(Long.class)
                        .single()));
    }

    private static String uniqueCode() {
        return "D-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static List<Throwable> causeChainOf(Throwable thrown) {
        List<Throwable> chain = new ArrayList<>();
        for (Throwable cause = thrown; cause != null && !chain.contains(cause); cause = cause.getCause()) {
            chain.add(cause);
        }
        return chain;
    }
}
