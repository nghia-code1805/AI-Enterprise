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
                EXPIRES_AT);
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
