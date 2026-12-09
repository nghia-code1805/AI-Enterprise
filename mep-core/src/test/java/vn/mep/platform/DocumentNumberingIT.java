package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.EntityType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.document.DocumentNumberAllocator;
import vn.mep.platform.kernel.BusinessException;
import vn.mep.platform.kernel.DocumentEntity;
import vn.mep.platform.kernel.DocumentErrorCode;
import vn.mep.testsupport.Concurrency;
import vn.mep.testsupport.Concurrency.Outcome;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;

/**
 * Bộ cấp số chứng từ thật ({@code plt.doc_sequence}, mục 9.4 và 12.2) trên PostgreSQL thật: số dạng
 * {@code <mã>-<năm>-<6 chữ số>}, liên tục và không hở, tách dãy theo tenant, loại và năm của ngày chứng từ, rollback trả lại số,
 * hai lần duyệt đồng thời nhận hai số khác nhau. Mỗi test dùng tenant ngẫu nhiên của riêng nó nên bộ đếm luôn bắt đầu từ 1.
 */
@MepIntegrationTest
class DocumentNumberingIT {

    private static final String TYPE = "SAMPLE_VOUCHER";
    private static final LocalDate DATE_2026 = LocalDate.of(2026, 3, 15);
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    DocumentNumberAllocator allocator;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    @Test
    void numbersAreSequentialAndFormattedWithPrefixYearAndSixDigits() {
        UUID tenant = TenantFixtures.newTenant();

        assertThat(allocate(tenant, TYPE, "PXK", DATE_2026)).isEqualTo("PXK-2026-000001");
        assertThat(allocate(tenant, TYPE, "PXK", DATE_2026)).isEqualTo("PXK-2026-000002");
        assertThat(allocate(tenant, TYPE, "PXK", DATE_2026)).isEqualTo("PXK-2026-000003");
    }

    @Test
    void yearComesFromTheDocumentDateAndEachYearHasItsOwnSequence() {
        UUID tenant = TenantFixtures.newTenant();

        assertThat(allocate(tenant, TYPE, "SV", LocalDate.of(2026, 12, 31))).isEqualTo("SV-2026-000001");
        assertThat(allocate(tenant, TYPE, "SV", LocalDate.of(2027, 1, 1))).isEqualTo("SV-2027-000001");
        // Chứng từ lập năm cũ nhưng duyệt sau 31/12 vẫn nối tiếp dãy của năm cũ.
        assertThat(allocate(tenant, TYPE, "SV", LocalDate.of(2026, 12, 30))).isEqualTo("SV-2026-000002");
    }

    @Test
    void eachDocumentTypeHasItsOwnSequence() {
        UUID tenant = TenantFixtures.newTenant();

        assertThat(allocate(tenant, "TYPE_ONE", "AA", DATE_2026)).isEqualTo("AA-2026-000001");
        assertThat(allocate(tenant, "TYPE_TWO", "BB", DATE_2026)).isEqualTo("BB-2026-000001");
        assertThat(allocate(tenant, "TYPE_ONE", "AA", DATE_2026)).isEqualTo("AA-2026-000002");
    }

    @Test
    void tenantsDoNotShareSequencesNorSeeEachOthersCounters() {
        UUID first = TenantFixtures.newTenant();
        UUID second = TenantFixtures.newTenant();

        assertThat(allocate(first, TYPE, "SV", DATE_2026)).isEqualTo("SV-2026-000001");
        assertThat(allocate(first, TYPE, "SV", DATE_2026)).isEqualTo("SV-2026-000002");
        assertThat(allocate(second, TYPE, "SV", DATE_2026)).isEqualTo("SV-2026-000001");

        // RLS: tenant này không đọc được dòng bộ đếm của tenant kia, kể cả bằng truy vấn viết tay.
        long visible = TenantFixtures.asTenant(
                first,
                () -> tx.execute(status -> jdbc.sql("select count(*) from plt.doc_sequence where tenant_id = :other")
                        .param("other", second)
                        .query(Long.class)
                        .single()));
        assertThat(visible).isZero();

        // Ghi chéo tenant cũng bị chặn: allocate nhận tenantId qua tham số, tách rời TenantContext của phiên.
        Throwable insertForOther = catchThrowable(() -> allocate(first, second, TYPE, "SV", DATE_2026));
        assertThat(SqlStates.of(insertForOther)).isEqualTo("42501");
        int updated = TenantFixtures.asTenant(
                first,
                () -> tx.execute(
                        status -> jdbc.sql("update plt.doc_sequence set last_value = 99 where tenant_id = :other")
                                .param("other", second)
                                .update()));
        assertThat(updated).isZero();
        assertThat(lastValue(second)).isEqualTo(1L);
    }

    @Test
    void rollbackGivesTheNumberBackSoTheSequenceHasNoGap() {
        UUID tenant = TenantFixtures.newTenant();
        assertThat(allocate(tenant, TYPE, "SV", DATE_2026)).isEqualTo("SV-2026-000001");

        Throwable thrown = catchThrowable(() -> inTenant(
                tenant,
                () -> tx.execute(status -> {
                    assertThat(allocator.allocate(tenant, TYPE, "SV", DATE_2026))
                            .isEqualTo("SV-2026-000002");
                    throw new IllegalStateException("duyệt lỗi sau khi đã cấp số");
                })));
        assertThat(thrown).isInstanceOf(IllegalStateException.class);

        // Số 000002 chưa dùng ở đâu cả, nên lần duyệt kế tiếp nhận lại đúng số đó.
        assertThat(allocate(tenant, TYPE, "SV", DATE_2026)).isEqualTo("SV-2026-000002");
    }

    @Test
    void concurrentApprovalsGetDistinctConsecutiveNumbers() {
        UUID tenant = TenantFixtures.newTenant();
        int parties = 8;

        // Tenant mới chưa có dòng bộ đếm: cả tám luồng cùng chen vào lần insert đầu tiên (on conflict).
        List<Outcome<String>> outcomes =
                Concurrency.runTogether(parties, TIMEOUT, () -> allocate(tenant, TYPE, "SV", DATE_2026));

        assertThat(outcomes).allMatch(Outcome::isSuccess);
        assertThat(outcomes)
                .extracting(Outcome::value)
                .containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, parties)
                        .mapToObj(n -> String.format("SV-2026-%06d", n))
                        .toList());
    }

    @Test
    void sequenceGrowsPastSixDigitsInsteadOfWrapping() {
        UUID tenant = TenantFixtures.newTenant();
        assertThat(allocate(tenant, TYPE, "SV", DATE_2026)).isEqualTo("SV-2026-000001");
        setLastValue(tenant, 999_999L);

        assertThat(allocate(tenant, TYPE, "SV", DATE_2026)).isEqualTo("SV-2026-1000000");
    }

    @Test
    void numberIsAcceptedUpToThirtyCharactersAndRefusedAtThirtyOne() {
        UUID tenant = TenantFixtures.newTenant();
        String longestPrefix = "ABCDEFGHIJKLMN"; // 14 ký tự + "-2026-" (6) + chữ số
        assertThat(allocate(tenant, TYPE, longestPrefix, DATE_2026)).isEqualTo(longestPrefix + "-2026-000001");

        // Số kế tiếp có 10 chữ số: đúng 30 ký tự, vừa cột doc_no.
        setLastValue(tenant, 999_999_999L);
        assertThat(allocate(tenant, TYPE, longestPrefix, DATE_2026)).isEqualTo(longestPrefix + "-2026-1000000000");

        // Số kế tiếp có 11 chữ số: 31 ký tự, bị từ chối và bộ đếm không đổi.
        setLastValue(tenant, 9_999_999_999L);
        Throwable thrown = catchThrowable(() -> allocate(tenant, TYPE, longestPrefix, DATE_2026));

        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        business ->
                                assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.NUMBERING_UNAVAILABLE));
        assertThat(lastValue(tenant)).isEqualTo(9_999_999_999L);
    }

    @Test
    void documentDateOutsideTheSupportedYearRangeIsRefusedWithoutCreatingACounter() {
        UUID tenant = TenantFixtures.newTenant();

        Throwable thrown = catchThrowable(() -> allocate(tenant, TYPE, "SV", LocalDate.of(1899, 12, 31)));

        assertThat(thrown)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        business ->
                                assertThat(business.errorCode()).isEqualTo(DocumentErrorCode.NUMBERING_UNAVAILABLE));
        assertThat(counterRows(tenant)).isZero();
    }

    @Test
    void everyDocumentEntityDeclaresAWellFormedAndUniqueTypeAndNumberPrefix() throws ReflectiveOperationException {
        // Hai loại dùng chung mã đứng đầu sẽ cấp hai số in ra giống hệt nhau trong một tenant (bộ đếm tách theo loại).
        Map<String, String> prefixOwner = new HashMap<>();
        Map<String, String> typeOwner = new HashMap<>();
        for (EntityType<?> entity : entityManagerFactory.getMetamodel().getEntities()) {
            Class<?> type = entity.getJavaType();
            if (!DocumentEntity.class.isAssignableFrom(type) || Modifier.isAbstract(type.getModifiers())) {
                continue;
            }
            Constructor<?> constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            DocumentEntity instance = (DocumentEntity) constructor.newInstance();
            assertThat(instance.documentType()).as(type.getSimpleName()).matches(DocumentEntity.DOCUMENT_TYPE_FORMAT);
            assertThat(instance.numberPrefix()).as(type.getSimpleName()).matches(DocumentEntity.NUMBER_PREFIX_FORMAT);
            assertThat(typeOwner.put(instance.documentType(), type.getSimpleName()))
                    .as("mã loại %s dùng ở hai lớp", instance.documentType())
                    .isNull();
            assertThat(prefixOwner.put(instance.numberPrefix(), type.getSimpleName()))
                    .as("mã đứng đầu số %s dùng ở hai lớp", instance.numberPrefix())
                    .isNull();
        }
        assertThat(prefixOwner).as("phải tìm thấy ít nhất chứng từ mẫu").isNotEmpty();
    }

    @Test
    void malformedPrefixIsAProgrammingErrorAndCreatesNoCounter() {
        UUID tenant = TenantFixtures.newTenant();

        assertThat(catchThrowable(() -> allocate(tenant, TYPE, "sv", DATE_2026)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Mã loại đứng đầu số chứng từ");
        assertThat(catchThrowable(() -> allocate(tenant, TYPE, "ABCDEFGHIJKLMNO", DATE_2026)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(catchThrowable(() -> allocate(tenant, TYPE, "", DATE_2026)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(counterRows(tenant)).isZero();
    }

    @Test
    void allocatingOutsideATransactionIsRefused() {
        UUID tenant = TenantFixtures.newTenant();

        Throwable thrown =
                catchThrowable(() -> inTenant(tenant, () -> allocator.allocate(tenant, TYPE, "SV", DATE_2026)));

        assertThat(thrown).isInstanceOf(IllegalStateException.class).hasMessageContaining("transaction");
    }

    @Test
    void applicationRoleCannotDeleteOrTruncateCountersSoNumbersCannotRestart() {
        UUID tenant = TenantFixtures.newTenant();
        allocate(tenant, TYPE, "SV", DATE_2026);

        Throwable delete = catchThrowable(() -> inTenant(
                tenant,
                () -> tx.execute(
                        status -> jdbc.sql("delete from plt.doc_sequence").update())));
        Throwable truncate = catchThrowable(() -> inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("truncate plt.doc_sequence").update())));

        assertThat(SqlStates.of(delete)).isEqualTo("42501");
        assertThat(SqlStates.of(truncate)).isEqualTo("42501");
        assertThat(counterRows(tenant)).isEqualTo(1);
    }

    // ---- công cụ ----

    /** Cấp một số trong transaction riêng dưới tenant (như lần duyệt thật: tenant đặt trước khi transaction bắt đầu). */
    private String allocate(UUID tenant, String documentType, String prefix, LocalDate docDate) {
        return inTenant(tenant, () -> tx.execute(status -> allocator.allocate(tenant, documentType, prefix, docDate)));
    }

    /** Phiên chạy dưới {@code session} nhưng xin số cho {@code forTenant}: chỉ để thử ghi chéo tenant. */
    private String allocate(UUID session, UUID forTenant, String documentType, String prefix, LocalDate docDate) {
        return inTenant(
                session, () -> tx.execute(status -> allocator.allocate(forTenant, documentType, prefix, docDate)));
    }

    private static <T> T inTenant(UUID tenant, Supplier<T> action) {
        return TenantFixtures.asTenant(tenant, action);
    }

    private void setLastValue(UUID tenant, long value) {
        inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("update plt.doc_sequence set last_value = :value")
                        .param("value", value)
                        .update()));
    }

    private long lastValue(UUID tenant) {
        return inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("select max(last_value) from plt.doc_sequence")
                        .query(Long.class)
                        .single()));
    }

    private long counterRows(UUID tenant) {
        return inTenant(
                tenant,
                () -> tx.execute(status -> jdbc.sql("select count(*) from plt.doc_sequence")
                        .query(Long.class)
                        .single()));
    }
}
