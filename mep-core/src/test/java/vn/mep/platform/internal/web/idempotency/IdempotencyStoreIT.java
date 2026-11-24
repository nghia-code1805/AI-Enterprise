package vn.mep.platform.internal.web.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static vn.mep.testsupport.TenantFixtures.TENANT_A;
import static vn.mep.testsupport.TenantFixtures.TENANT_B;
import static vn.mep.testsupport.TenantFixtures.USER_A;
import static vn.mep.testsupport.TenantFixtures.USER_B;
import static vn.mep.testsupport.TenantFixtures.asTenant;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.SqlStates;

/**
 * Kho lưu {@code Idempotency-Key} ({@link IdempotencyStore}) trên PostgreSQL thật: ánh xạ {@code plt.idempotency_record}
 * (kể cả {@code bytea} và các cột có thể null), cách ly theo tenant (RLS) và theo người dùng, chỉ mục duy nhất, và khóa
 * advisory theo {@code (tenant, người dùng, khóa)} giữ tới hết transaction.
 * <p>
 * Mọi IT dùng chung một database và {@code TenantContext} gắn với luồng: mỗi test tự sinh khóa riêng, mỗi luồng tự mở
 * phạm vi tenant và transaction của mình.
 * <p>
 * {@link #lockWaitBeyondLockTimeoutFails()} chờ trọn {@code mep.db.lock-timeout} (5 giây) nên chậm khoảng 5 giây; đó
 * là chủ ý, vì {@code lock_timeout} do transaction đặt nên không rút ngắn được mà không dựng thêm một application
 * context.
 */
@MepIntegrationTest
class IdempotencyStoreIT {

    private static final Instant EXPIRES_AT = Instant.parse("2026-11-24T10:15:30.123456Z");

    /**
     * Mốc dọn của các test {@code purge…}: sớm hơn mọi hạn mà test khác ghi (đều từ năm 2026), để chỉ bản ghi của test
     * dọn mới đủ điều kiện dù mọi IT dùng chung một database.
     */
    private static final Instant PURGE_NOW = Instant.parse("2001-01-01T00:00:00Z");

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    IdempotencyStore store;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcClient jdbc;

    @Value("${mep.db.lock-timeout}")
    Duration lockTimeout;

    @Test
    void savedRecordIsFoundByUserAndKey() {
        String key = uniqueKey();
        byte[] body = allByteValues();
        IdempotencyRecord toSave = new IdempotencyRecord(
                USER_A,
                key,
                "a".repeat(64),
                "POST",
                "/api/sales-orders?dryRun=false",
                201,
                "application/json",
                "/api/sales-orders/42",
                "\"0\"",
                body,
                EXPIRES_AT);

        IdempotencyRecord saved = inTenant(TENANT_A, () -> store.save(toSave));

        assertThat(saved.requireId().version()).isEqualTo(7);
        Optional<IdempotencyRecord> found = inTenant(TENANT_A, () -> store.find(USER_A, key));
        assertThat(found).isPresent();
        IdempotencyRecord record = found.orElseThrow();
        assertThat(record.requireId()).isEqualTo(saved.requireId());
        assertThat(record.getTenantId()).isEqualTo(TENANT_A);
        assertThat(record.getUserId()).isEqualTo(USER_A);
        assertThat(record.getIdempotencyKey()).isEqualTo(key);
        assertThat(record.getRequestHash()).isEqualTo("a".repeat(64));
        assertThat(record.getRequestMethod()).isEqualTo("POST");
        assertThat(record.getRequestPath()).isEqualTo("/api/sales-orders?dryRun=false");
        assertThat(record.getResponseStatus()).isEqualTo(201);
        assertThat(record.getResponseContentType()).isEqualTo("application/json");
        assertThat(record.getResponseLocation()).isEqualTo("/api/sales-orders/42");
        assertThat(record.getResponseEtag()).isEqualTo("\"0\"");
        assertThat(record.getResponseBody()).containsExactly(body);
        assertThat(record.getExpiresAt()).isEqualTo(EXPIRES_AT);
        assertThat(record.getVersion()).isZero();
        assertThat(record.getCreatedBy()).isEqualTo(USER_A);
    }

    @Test
    void nullableResponseHeadersAndEmptyBodyRoundTrip() {
        String key = uniqueKey();
        inTenant(
                TENANT_A,
                () -> store.save(new IdempotencyRecord(
                        USER_A,
                        key,
                        "b".repeat(64),
                        "POST",
                        "/api/ping",
                        204,
                        null,
                        null,
                        null,
                        new byte[0],
                        EXPIRES_AT)));

        IdempotencyRecord record =
                inTenant(TENANT_A, () -> store.find(USER_A, key)).orElseThrow();

        assertThat(record.getResponseStatus()).isEqualTo(204);
        assertThat(record.getResponseContentType()).isNull();
        assertThat(record.getResponseLocation()).isNull();
        assertThat(record.getResponseEtag()).isNull();
        assertThat(record.getResponseBody()).isEmpty();
    }

    @Test
    void recordsAreIsolatedByTenant() {
        String key = uniqueKey();
        inTenant(TENANT_A, () -> store.save(newRecord(USER_A, key, "1")));

        Optional<IdempotencyRecord> seenByB = inTenant(TENANT_B, () -> store.find(USER_A, key));

        assertThat(seenByB).isEmpty();
        // Cùng người dùng và khóa ở tenant khác là một khóa khác: lưu được, và mỗi tenant chỉ thấy bản của mình.
        inTenant(TENANT_B, () -> store.save(newRecord(USER_A, key, "2")));
        assertThat(inTenant(TENANT_A, () -> store.find(USER_A, key))
                        .orElseThrow()
                        .getRequestHash())
                .isEqualTo(hash("1"));
        assertThat(inTenant(TENANT_B, () -> store.find(USER_A, key))
                        .orElseThrow()
                        .getRequestHash())
                .isEqualTo(hash("2"));
    }

    @Test
    void recordsAreScopedPerUser() {
        String key = uniqueKey();
        inTenant(TENANT_A, () -> store.save(newRecord(USER_A, key, "1")));

        Optional<IdempotencyRecord> seenByOtherUser = inTenant(TENANT_A, () -> store.find(USER_B, key));

        assertThat(seenByOtherUser).isEmpty();
        inTenant(TENANT_A, () -> store.save(newRecord(USER_B, key, "2")));
        assertThat(inTenant(TENANT_A, () -> store.find(USER_A, key))
                        .orElseThrow()
                        .getRequestHash())
                .isEqualTo(hash("1"));
        assertThat(inTenant(TENANT_A, () -> store.find(USER_B, key))
                        .orElseThrow()
                        .getRequestHash())
                .isEqualTo(hash("2"));
    }

    @Test
    void sameTenantUserAndKeyCannotBeStoredTwice() {
        String key = uniqueKey();
        inTenant(TENANT_A, () -> store.save(newRecord(USER_A, key, "1")));

        Throwable thrown = catchThrowable(() -> inTenant(TENANT_A, () -> store.save(newRecord(USER_A, key, "2"))));

        assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(countByKey(TENANT_A, key)).isEqualTo(1);
        assertThat(inTenant(TENANT_A, () -> store.find(USER_A, key))
                        .orElseThrow()
                        .getRequestHash())
                .isEqualTo(hash("1"));
    }

    @Test
    void deleteThenSaveSameKeyInOneTransactionWorks() {
        String key = uniqueKey();
        inTenant(TENANT_A, () -> store.save(newRecord(USER_A, key, "1")));

        // Hibernate mặc định chạy INSERT trước DELETE khi flush; không flush ngay sau xóa thì chỉ mục duy nhất vấp.
        inTenant(TENANT_A, () -> {
            IdempotencyRecord expired = store.find(USER_A, key).orElseThrow();
            store.delete(expired);
            store.save(newRecord(USER_A, key, "2"));
            return null;
        });

        assertThat(countByKey(TENANT_A, key)).isEqualTo(1);
        assertThat(inTenant(TENANT_A, () -> store.find(USER_A, key))
                        .orElseThrow()
                        .getRequestHash())
                .isEqualTo(hash("2"));
    }

    /**
     * Cuộc đua có thật khi có job dọn: bộ lọc nạp bản ghi quá hạn, job dọn xóa nó, rồi bộ lọc mới xóa. Xóa thực thể có
     * {@code @Version} khi đó là 0 dòng và ra {@code StaleObjectStateException} (409 cho một POST hợp lệ); xóa theo id
     * phải dung thứ dòng đã mất, và ghi bản ghi mới cùng khóa sau đó vẫn chạy.
     */
    @Test
    void deleteToleratesRecordAlreadyPurgedByTheJob() {
        UUID tenant = UUID.randomUUID();
        String key = uniqueKey();
        try {
            inTenant(tenant, () -> store.save(newRecord(USER_A, key, "1", PURGE_NOW.minusSeconds(10))));

            inTenant(tenant, () -> {
                IdempotencyRecord expired = store.find(USER_A, key).orElseThrow();
                assertThat(store.purgeExpired(PURGE_NOW, 100))
                        .as("job dọn xóa dòng trước")
                        .isEqualTo(1);

                store.delete(expired);
                store.save(newRecord(USER_A, key, "2"));
                return null;
            });

            assertThat(countByKey(tenant, key)).isEqualTo(1);
            assertThat(inTenant(tenant, () -> store.find(USER_A, key))
                            .orElseThrow()
                            .getRequestHash())
                    .isEqualTo(hash("2"));
        } finally {
            deleteByKeys(tenant, key);
        }
    }

    @Test
    void lockOnSameKeySerializesTransactions() throws Exception {
        String key = uniqueKey();
        String otherKey = uniqueKey();
        List<String> events = new java.util.concurrent.CopyOnWriteArrayList<>();
        CountDownLatch firstHoldsLock = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(3);
        try {
            Future<?> first = executor.submit(() -> inTenant(TENANT_A, () -> {
                store.lock(TENANT_A, USER_A, key);
                events.add("first-locked");
                firstHoldsLock.countDown();
                await(releaseFirst);
                events.add("first-releasing");
                return null;
            }));
            assertThat(firstHoldsLock.await(WAIT.toSeconds(), TimeUnit.SECONDS))
                    .as("luồng 1 phải lấy được khóa")
                    .isTrue();

            Future<?> second = executor.submit(() -> inTenant(TENANT_A, () -> {
                store.lock(TENANT_A, USER_A, key);
                events.add("second-locked");
                return null;
            }));
            awaitWaitingOnAdvisoryLock(key);

            // Khóa của khóa khác không bị chặn dù luồng 1 vẫn giữ khóa K.
            Future<?> third = executor.submit(() -> inTenant(TENANT_A, () -> {
                store.lock(TENANT_A, USER_A, otherKey);
                events.add("third-locked");
                return null;
            }));
            third.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            assertThat(second.isDone()).as("luồng 2 còn phải chờ luồng 1").isFalse();
            assertThat(events).containsExactly("first-locked", "third-locked");

            releaseFirst.countDown();
            first.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            second.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            assertThat(events).containsExactly("first-locked", "third-locked", "first-releasing", "second-locked");
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void lockWaitBeyondLockTimeoutFails() throws Exception {
        String key = uniqueKey();
        CountDownLatch firstHoldsLock = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = executor.submit(() -> inTenant(TENANT_A, () -> {
                store.lock(TENANT_A, USER_A, key);
                firstHoldsLock.countDown();
                await(releaseFirst);
                return null;
            }));
            assertThat(firstHoldsLock.await(WAIT.toSeconds(), TimeUnit.SECONDS))
                    .as("luồng 1 phải lấy được khóa")
                    .isTrue();

            long startedAt = System.nanoTime();
            Future<?> second = executor.submit(() -> inTenant(TENANT_A, () -> {
                store.lock(TENANT_A, USER_A, key);
                return null;
            }));
            Throwable thrown = catchThrowable(() -> second.get(WAIT.toSeconds(), TimeUnit.SECONDS));
            Duration waited = Duration.ofNanos(System.nanoTime() - startedAt);

            assertThat(thrown).isInstanceOf(ExecutionException.class);
            assertThat(thrown.getCause()).isInstanceOf(CannotAcquireLockException.class);
            assertThat(SqlStates.of(thrown.getCause()))
                    .as("nguyên nhân gốc là lock_not_available của PostgreSQL")
                    .isEqualTo("55P03");
            assertThat(waited)
                    .as("phải chờ trọn lock_timeout rồi mới lỗi")
                    .isGreaterThanOrEqualTo(lockTimeout.minusMillis(500));
            assertThat(first.isDone()).as("luồng 1 vẫn giữ khóa").isFalse();
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void lockOutsideTransactionIsRejected() {
        Throwable thrown = catchThrowable(() -> store.lock(TENANT_A, USER_A, uniqueKey()));

        assertThat(thrown).isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void findSaveAndDeleteOutsideTransactionAreRejected() {
        IdempotencyRecord record = newRecord(USER_A, uniqueKey(), "1");

        assertThat(catchThrowable(() -> asTenant(TENANT_A, () -> store.find(USER_A, "k"))))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(catchThrowable(() -> asTenant(TENANT_A, () -> store.save(record))))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(catchThrowable(() -> asTenant(TENANT_A, () -> {
                    store.delete(record);
                    return null;
                })))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /**
     * Dọn bản ghi quá hạn của mọi tenant mà không cần tenant: hai tenant, mỗi bên một bản quá hạn và một bản còn hạn.
     * Mốc {@link #PURGE_NOW} (năm 2001) nằm trước mọi hạn mà test khác ghi, nên chỉ bản ghi của test này đủ điều kiện dù
     * mọi IT dùng chung một database.
     */
    @Test
    void purgeDeletesExpiredRecordsOfEveryTenantOnly() {
        UUID tenantX = UUID.randomUUID();
        UUID tenantY = UUID.randomUUID();
        String expiredX = uniqueKey();
        String aliveX = uniqueKey();
        String expiredY = uniqueKey();
        String aliveY = uniqueKey();
        try {
            inTenant(tenantX, () -> store.save(newRecord(USER_A, expiredX, "1", PURGE_NOW.minusSeconds(60))));
            inTenant(tenantX, () -> store.save(newRecord(USER_A, aliveX, "2", PURGE_NOW.plusSeconds(60))));
            inTenant(tenantY, () -> store.save(newRecord(USER_B, expiredY, "3", PURGE_NOW.minusSeconds(1))));
            inTenant(tenantY, () -> store.save(newRecord(USER_B, aliveY, "4", PURGE_NOW.plusSeconds(1))));

            int purged = store.purgeExpired(PURGE_NOW, 100);

            assertThat(purged).isEqualTo(2);
            assertThat(countByKey(tenantX, expiredX)).isZero();
            assertThat(countByKey(tenantX, aliveX)).isEqualTo(1);
            assertThat(countByKey(tenantY, expiredY)).isZero();
            assertThat(countByKey(tenantY, aliveY)).isEqualTo(1);
            assertThat(store.purgeExpired(PURGE_NOW, 100))
                    .as("dọn lần hai không còn gì")
                    .isZero();
        } finally {
            deleteByKeys(tenantX, expiredX, aliveX);
            deleteByKeys(tenantY, expiredY, aliveY);
        }
    }

    /** Một lần dọn chỉ xóa tối đa {@code batchSize} bản ghi; gọi lại thì xóa phần còn lại. */
    @Test
    void batchSizeLimitsOnePurge() {
        UUID tenant = UUID.randomUUID();
        List<String> keys = List.of(uniqueKey(), uniqueKey(), uniqueKey());
        try {
            saveExpired(tenant, keys);

            assertThat(store.purgeExpired(PURGE_NOW, 2)).isEqualTo(2);
            assertThat(store.purgeExpired(PURGE_NOW, 2)).isEqualTo(1);
            assertThat(store.purgeExpired(PURGE_NOW, 2)).isZero();
        } finally {
            deleteByKeys(tenant, keys.toArray(String[]::new));
        }
    }

    /** Cỡ lô không dương thì vẫn dọn một bản ghi mỗi lần (hàm kẹp về 1), không dọn tất cả và không lỗi. */
    @Test
    void nonPositiveBatchSizePurgesOneRecordAtATime() {
        UUID tenant = UUID.randomUUID();
        List<String> keys = List.of(uniqueKey(), uniqueKey());
        try {
            saveExpired(tenant, keys);

            assertThat(store.purgeExpired(PURGE_NOW, 0)).isEqualTo(1);
            assertThat(store.purgeExpired(PURGE_NOW, -5)).isEqualTo(1);
            assertThat(store.purgeExpired(PURGE_NOW, 0)).isZero();
        } finally {
            deleteByKeys(tenant, keys.toArray(String[]::new));
        }
    }

    /**
     * Điều kiện quá hạn giống {@code IdempotencyFilter} (bản ghi bị coi là chưa có khi {@code !expiresAt.isAfter(now)}):
     * hạn đúng bằng mốc là đã quá hạn, hạn muộn hơn mốc một micro giây thì còn.
     */
    @Test
    void recordExpiringExactlyAtNowIsPurgedButOneMicrosecondLaterIsKept() {
        UUID tenant = UUID.randomUUID();
        String atNow = uniqueKey();
        String justAfter = uniqueKey();
        try {
            inTenant(tenant, () -> store.save(newRecord(USER_A, atNow, "1", PURGE_NOW)));
            inTenant(tenant, () -> store.save(newRecord(USER_A, justAfter, "2", PURGE_NOW.plusNanos(1_000))));

            assertThat(store.purgeExpired(PURGE_NOW, 100)).isEqualTo(1);

            assertThat(countByKey(tenant, atNow)).isZero();
            assertThat(countByKey(tenant, justAfter)).isEqualTo(1);
        } finally {
            deleteByKeys(tenant, atNow, justAfter);
        }
    }

    /** Lưu mỗi khóa một bản ghi đã quá hạn so với {@link #PURGE_NOW}, trong tenant {@code tenant}. */
    private void saveExpired(UUID tenant, List<String> keys) {
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            String seed = String.valueOf(i);
            inTenant(tenant, () -> store.save(newRecord(USER_A, key, seed, PURGE_NOW.minusSeconds(10))));
        }
    }

    /** Dọn bản ghi test để không để lại dòng quá hạn cho test khác dùng chung database. */
    private void deleteByKeys(UUID tenantId, String... keys) {
        inTenant(
                tenantId,
                () -> jdbc.sql("delete from plt.idempotency_record where idempotency_key in (:keys)")
                        .param("keys", List.of(keys))
                        .update());
    }

    /**
     * Chờ tới khi PostgreSQL báo có phiên đang chờ khóa advisory của {@code key} (tenant A, người dùng A): bằng chứng
     * xác định rằng luồng kia đã vào hàng chờ, thay cho việc ngủ một khoảng cố định rồi hy vọng.
     */
    private void awaitWaitingOnAdvisoryLock(String key) throws TimeoutException {
        String lockKey = TENANT_A + ":" + USER_A + ":" + key;
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Long waiting = jdbc.sql("""
                            select count(*) from pg_locks
                            where locktype = 'advisory' and not granted
                              and ((classid::bigint << 32) | objid::bigint) = hashtextextended(:k, 0)
                            """).param("k", lockKey).query(Long.class).single();
            if (waiting != null && waiting > 0) {
                return;
            }
            sleep(Duration.ofMillis(20));
        }
        throw new TimeoutException("Không thấy phiên nào chờ khóa advisory của " + lockKey);
    }

    private long countByKey(UUID tenantId, String key) {
        Long count = inTenant(
                tenantId,
                () -> jdbc.sql("select count(*) from plt.idempotency_record where idempotency_key = :key")
                        .param("key", key)
                        .query(Long.class)
                        .single());
        return count == null ? 0 : count;
    }

    private <T> T inTenant(UUID tenantId, java.util.function.Supplier<T> action) {
        return asTenant(tenantId, () -> tx.execute(status -> action.get()));
    }

    private static IdempotencyRecord newRecord(UUID userId, String key, String hashSeed) {
        return newRecord(userId, key, hashSeed, EXPIRES_AT);
    }

    private static IdempotencyRecord newRecord(UUID userId, String key, String hashSeed, Instant expiresAt) {
        return new IdempotencyRecord(
                userId,
                key,
                hash(hashSeed),
                "POST",
                "/api/probe",
                200,
                "application/json",
                null,
                null,
                "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                expiresAt);
    }

    /** Chuỗi 64 ký tự (độ dài của SHA-256 hex) khác nhau theo {@code seed}. */
    private static String hash(String seed) {
        return seed.repeat(64).substring(0, 64);
    }

    private static byte[] allByteValues() {
        byte[] bytes = new byte[256];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        return bytes;
    }

    private static String uniqueKey() {
        return "idem-" + UUID.randomUUID();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT.toSeconds(), TimeUnit.SECONDS)) {
                throw new IllegalStateException("Hết " + WAIT.toSeconds() + " giây mà test chưa thả khóa");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Bị ngắt khi chờ test thả khóa", e);
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Bị ngắt khi chờ", e);
        }
    }
}
