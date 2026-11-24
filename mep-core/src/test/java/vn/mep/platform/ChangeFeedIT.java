package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.entry;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.changefeed.ChangeFeedStore;
import vn.mep.platform.internal.changefeed.UpdatesResult;
import vn.mep.platform.internal.changefeed.UpdatesService;
import vn.mep.platform.internal.security.MepAuthenticationToken;
import vn.mep.platform.internal.security.ServiceClient;
import vn.mep.platform.kernel.CurrentUser;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;

/**
 * Change feed trên PostgreSQL thật (ADR 0007, ADR 0017): {@code PlatformApi.notifyChange} ghi cùng transaction với người gọi,
 * phiên bản {@code seq} do trigger cấp lúc commit nên tăng đúng thứ tự commit trong một tenant, và {@code UpdatesService} trả lời
 * "từ phiên bản X có gì mới" cho đúng tenant, có {@code reset}/{@code hasMore}.
 * <p>
 * Mọi IT dùng chung một database và mốc dọn {@code plt.change_feed_purge.purged_through} là <b>toàn cục</b>, nên mỗi test dùng
 * tenant ngẫu nhiên của riêng mình, chỉ khẳng định về dòng của mình và tính kỳ vọng theo giá trị đã đọc; không khẳng định số dòng
 * toàn bảng. Test dọn đặt {@code changed_at} ở năm 2001 (xa quá khứ) để chỉ dọn dòng của chính nó.
 */
@MepIntegrationTest
class ChangeFeedIT {

    private static final String VOUCHER = "tst.sample_voucher";
    private static final String ORDER = "tst.sample_order";
    private static final Duration WAIT = Duration.ofSeconds(15);

    @Autowired
    PlatformApi platformApi;

    @Autowired
    ChangeFeedStore store;

    @Autowired
    UpdatesService updates;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    @Test
    void notifyOutsideTransactionIsRejected() {
        UUID tenant = UUID.randomUUID();
        UUID entity = Ids.newId();

        Throwable thrown = catchThrowable(
                () -> TenantFixtures.runAsTenant(tenant, () -> platformApi.notifyChange(VOUCHER, entity)));

        assertThat(thrown).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(rowCount(tenant, entity)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sai-dang", "SAL.order", "a.order", "sal.", "sal.Order", "sal.order-line", "sal.1order"})
    void invalidTopicIsRejected(String topic) {
        UUID tenant = UUID.randomUUID();
        UUID entity = Ids.newId();

        Throwable thrown = catchThrowable(() -> notify(tenant, topic, entity));

        assertThat(thrown).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Topic");
        assertThat(rowCount(tenant, entity)).isZero();
    }

    @Test
    void rolledBackChangesAreInvisible() {
        UUID tenant = UUID.randomUUID();
        UUID rolledBack = Ids.newId();
        UUID committed = Ids.newId();
        long before = pollAs(tenant, null).version();

        TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(status -> {
                    platformApi.notifyChange(VOUCHER, rolledBack);
                    status.setRollbackOnly();
                }));
        notify(tenant, VOUCHER, committed);

        UpdatesResult result = pollAs(tenant, before);
        assertThat(rowCount(tenant, rolledBack)).isZero();
        // Chỉ thay đổi đã commit có phiên bản; thay đổi bị hủy không để lại phiên bản nào, không để lại khoảng trống
        // thấy được.
        assertThat(result.changes()).containsExactly(entry(VOUCHER, List.of(committed)));
    }

    @Test
    void sameEntityTwiceInOneTransactionIsRecordedOnce() {
        UUID tenant = UUID.randomUUID();
        UUID a = Ids.newId();
        UUID b = Ids.newId();

        TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(status -> {
                    platformApi.notifyChange(VOUCHER, a);
                    platformApi.notifyChange(VOUCHER, a);
                    platformApi.notifyChange(VOUCHER, b);
                    platformApi.notifyChange(ORDER, a); // cùng id, khác topic: vẫn là thay đổi khác
                    platformApi.notifyChange(VOUCHER, a);
                }));

        assertThat(rowCount(tenant, a)).isEqualTo(2);
        assertThat(rowCount(tenant, b)).isEqualTo(1);
        // Việc gộp chỉ trong một transaction: transaction khác báo lại cùng đối tượng là thay đổi mới.
        notify(tenant, VOUCHER, a);
        assertThat(rowCount(tenant, a)).isEqualTo(3);
    }

    /**
     * Tập "đã báo" gắn với transaction chứ không với luồng: transaction ngoài bị tạm dừng bởi {@code REQUIRES_NEW}, transaction
     * trong báo lại cùng đối tượng thì vẫn phải ghi (nếu tập đứng theo luồng thì thay đổi này bị nuốt).
     */
    @Test
    void suspendedOuterTransactionDoesNotHideChangesOfInnerNewTransaction() {
        UUID tenant = UUID.randomUUID();
        UUID entity = Ids.newId();
        TransactionTemplate requiresNew = new TransactionTemplate(tx.getTransactionManager());
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(outer -> {
                    platformApi.notifyChange(VOUCHER, entity);
                    requiresNew.executeWithoutResult(inner -> platformApi.notifyChange(VOUCHER, entity));
                    platformApi.notifyChange(VOUCHER, entity); // ngoài vẫn nhớ lần đã báo của mình
                }));

        assertThat(rowCount(tenant, entity)).isEqualTo(2);
    }

    /**
     * Tính chất cốt lõi: luồng 1 gọi {@code notifyChange} trước nhưng commit sau luồng 2. Phiên bản cấp lúc commit nên của luồng 1
     * lớn hơn của luồng 2; và người đọc đã đọc tới phiên bản của luồng 2 (khi luồng 1 chưa commit) vẫn thấy thay đổi của luồng 1
     * ở lần hỏi sau. Nếu phiên bản cấp lúc insert thì thay đổi của luồng 1 có phiên bản nhỏ hơn mà commit muộn hơn, và người đọc
     * ở phiên bản của luồng 2 sẽ không bao giờ thấy nó.
     */
    @Test
    void commitOrderDecidesSequence() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID first = Ids.newId();
        UUID second = Ids.newId();
        CountDownLatch firstNotified = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> thread1 = pool.submit(() -> TenantFixtures.runAsTenant(
                    tenant,
                    () -> tx.executeWithoutResult(status -> {
                        platformApi.notifyChange(VOUCHER, first);
                        firstNotified.countDown();
                        await(releaseFirst);
                    })));
            await(firstNotified);
            Future<?> thread2 = pool.submit(() -> notify(tenant, VOUCHER, second));

            thread2.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            // Luồng 2 đã commit, luồng 1 vẫn mở: người đọc ở giữa chỉ thấy phiên bản của luồng 2.
            assertThat(thread1.isDone()).isFalse();
            UpdatesResult between = pollAs(tenant, null);
            releaseFirst.countDown();
            thread1.get(WAIT.toSeconds(), TimeUnit.SECONDS);

            long firstSeq = seqOf(tenant, first);
            long secondSeq = seqOf(tenant, second);
            assertThat(firstSeq)
                    .as("luồng 1 commit sau nên có phiên bản lớn hơn")
                    .isGreaterThan(secondSeq);
            assertThat(between.version()).isEqualTo(secondSeq);
            UpdatesResult later = pollAs(tenant, between.version());
            assertThat(later.reset()).isFalse();
            assertThat(later.changes()).containsExactly(entry(VOUCHER, List.of(first)));
            assertThat(later.version()).isEqualTo(firstSeq);
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
    }

    /**
     * Khóa advisory theo tenant giữ tới khi commit xong: giao dịch thứ hai của cùng tenant không lấy được phiên bản (nên không
     * commit được) cho tới khi giao dịch thứ nhất commit. Giao dịch 1 được ép chạy trigger sớm ({@code set constraints all
     * immediate}: đã cấp phiên bản và giữ khóa) rồi dừng trước khi commit, để thấy giao dịch 2 thật sự bị chặn ở khóa. Không có khóa
     * thì giao dịch 2 commit ngay với phiên bản lớn hơn trong khi giao dịch 1 chưa commit: người đọc ở phiên bản đó sẽ sót thay đổi
     * của giao dịch 1.
     */
    @Test
    void commitsOfTheSameTenantAreSerialized() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID first = Ids.newId();
        UUID second = Ids.newId();
        CountDownLatch firstHasSeq = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> thread1 = pool.submit(() -> TenantFixtures.runAsTenant(
                    tenant,
                    () -> tx.executeWithoutResult(status -> {
                        platformApi.notifyChange(VOUCHER, first);
                        jdbc.sql("set constraints all immediate")
                                .update(); // chạy trigger ngay: cấp phiên bản và lấy khóa tenant
                        firstHasSeq.countDown();
                        await(releaseFirst);
                    })));
            await(firstHasSeq);
            Future<?> thread2 = pool.submit(() -> notify(tenant, VOUCHER, second));

            awaitWaitingOnTenantLock(tenant);
            assertThat(thread2.isDone())
                    .as("giao dịch 2 phải chờ giao dịch 1 commit")
                    .isFalse();
            // Trong lúc đó chưa có gì commit nên người đọc chưa thấy gì.
            assertThat(pollAs(tenant, null).changes()).isEmpty();

            releaseFirst.countDown();
            thread1.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            thread2.get(WAIT.toSeconds(), TimeUnit.SECONDS);
            assertThat(seqOf(tenant, second)).isGreaterThan(seqOf(tenant, first));
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void otherTenantsChangesAreInvisible() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID entity = Ids.newId();
        long versionOfB = pollAs(tenantB, null).version();

        notify(tenantA, VOUCHER, entity);

        UpdatesResult resultOfB = pollAs(tenantB, versionOfB);
        assertThat(resultOfB.changes()).isEmpty();
        assertThat(resultOfB.reset()).isFalse();
        assertThat(rowCount(tenantB, entity)).isZero();
        assertThat(rowCount(tenantA, entity)).isEqualTo(1);
    }

    @Test
    void firstPollReturnsVersionWithoutChanges() {
        UUID tenant = UUID.randomUUID();
        notify(tenant, VOUCHER, Ids.newId());
        notify(tenant, ORDER, Ids.newId());

        UpdatesResult result = pollAs(tenant, null);

        assertThat(result.reset()).isFalse();
        assertThat(result.hasMore()).isFalse();
        assertThat(result.changes()).isEmpty();
        assertThat(result.version()).isPositive();
        // Phiên bản của lần hỏi đầu là phiên bản mới nhất của tenant: hỏi tiếp với nó không trả lại những gì đã có.
        assertThat(pollAs(tenant, result.version()).changes()).isEmpty();
    }

    @Test
    void pollReturnsChangesGroupedByTopic() {
        UUID tenant = UUID.randomUUID();
        UUID v1 = Ids.newId();
        UUID o1 = Ids.newId();
        UUID v2 = Ids.newId();
        long since = pollAs(tenant, null).version();
        notify(tenant, VOUCHER, v1);
        notify(tenant, ORDER, o1);
        notify(tenant, VOUCHER, v2);
        notify(tenant, VOUCHER, v1); // đối tượng đã đổi lần nữa ở transaction khác: id không trùng trong một topic

        UpdatesResult result = pollAs(tenant, since);

        assertThat(result.reset()).isFalse();
        assertThat(result.hasMore()).isFalse();
        // Thứ tự topic theo lần xuất hiện đầu tiên; id theo thứ tự phiên bản.
        assertThat(result.changes()).containsExactly(entry(VOUCHER, List.of(v1, v2)), entry(ORDER, List.of(o1)));
        assertThat(result.version()).isEqualTo(seqOfLast(tenant, v1));
        assertThat(pollAs(tenant, result.version()).changes()).isEmpty();
    }

    @Test
    void hasMoreWhenOverLimit() {
        UUID tenant = UUID.randomUUID();
        List<UUID> ids = List.of(Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId());
        long since = pollAs(tenant, null).version();
        ids.forEach(id -> notify(tenant, VOUCHER, id));

        UpdatesResult firstPage = pollAs(tenant, since, 3);
        assertThat(firstPage.hasMore()).isTrue();
        assertThat(firstPage.reset()).isFalse();
        assertThat(firstPage.changes()).containsExactly(entry(VOUCHER, ids.subList(0, 3)));
        assertThat(firstPage.version()).isEqualTo(seqOf(tenant, ids.get(2)));

        UpdatesResult secondPage = pollAs(tenant, firstPage.version(), 3);
        assertThat(secondPage.hasMore()).isFalse();
        assertThat(secondPage.changes()).containsExactly(entry(VOUCHER, ids.subList(3, 5)));
        assertThat(secondPage.version()).isEqualTo(seqOf(tenant, ids.get(4)));

        assertThat(pollAs(tenant, secondPage.version(), 3).changes()).isEmpty();
    }

    @Test
    void exactlyLimitChangesIsNotHasMore() {
        UUID tenant = UUID.randomUUID();
        long since = pollAs(tenant, null).version();
        List<UUID> ids = List.of(Ids.newId(), Ids.newId(), Ids.newId());
        ids.forEach(id -> notify(tenant, VOUCHER, id));

        UpdatesResult result = pollAs(tenant, since, 3);

        assertThat(result.hasMore()).isFalse();
        assertThat(result.changes()).containsExactly(entry(VOUCHER, ids));
    }

    @Test
    void futureSinceResets() {
        UUID tenant = UUID.randomUUID();
        notify(tenant, VOUCHER, Ids.newId());
        long current = pollAs(tenant, null).version();

        UpdatesResult result = pollAs(tenant, current + 1000);

        assertThat(result.reset()).isTrue();
        assertThat(result.hasMore()).isFalse();
        assertThat(result.changes()).isEmpty();
        assertThat(result.version()).isEqualTo(current);
    }

    /**
     * Tenant im lặng (không có thay đổi nào từ lúc người dùng có phiên bản) bị dọn đẩy mốc vượt phiên bản của người dùng: lần
     * hỏi đầu tiên sau đó báo {@code reset}, và với {@code version} vừa nhận thì lần sau không {@code reset} nữa (phiên bản
     * trả về không bao giờ nhỏ hơn mốc dọn).
     */
    @Test
    void quietTenantIsResetOnlyOnce() {
        UUID quiet = UUID.randomUUID();
        UUID busy = UUID.randomUUID();
        notify(quiet, VOUCHER, Ids.newId());
        long known = pollAs(quiet, null).version();
        notifyAt(busy, VOUCHER, Ids.newId(), Instant.parse("2001-02-03T04:05:06Z")); // phiên bản lớn hơn known
        store.purge(Instant.parse("2002-01-01T00:00:00Z"));

        UpdatesResult first = pollAs(quiet, known);
        assertThat(first.reset()).isTrue();
        assertThat(first.changes()).isEmpty();
        assertThat(first.hasMore()).isFalse();
        assertThat(first.version()).isGreaterThan(known);

        UpdatesResult second = pollAs(quiet, first.version());
        assertThat(second.reset()).isFalse();
        assertThat(second.changes()).isEmpty();
        assertThat(second.version()).isEqualTo(first.version());

        // Sau reset dòng chảy bình thường tiếp tục.
        UUID later = Ids.newId();
        notify(quiet, VOUCHER, later);
        UpdatesResult third = pollAs(quiet, second.version());
        assertThat(third.reset()).isFalse();
        assertThat(third.changes()).containsExactly(entry(VOUCHER, List.of(later)));
    }

    @Test
    void purgeDeletesOldRowsOfEveryTenantAndAdvancesHorizon() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID tenantC = UUID.randomUUID();
        UUID oldA = Ids.newId();
        UUID oldB = Ids.newId();
        UUID recentC = Ids.newId();
        Instant longAgo = Instant.parse("2001-03-01T00:00:00Z");
        notifyAt(tenantA, VOUCHER, oldA, longAgo);
        notifyAt(tenantB, VOUCHER, oldB, longAgo);
        notify(tenantC, VOUCHER, recentC); // changed_at theo đồng hồ test (2026), phiên bản lớn hơn hai dòng cũ
        long seqOldA = seqOf(tenantA, oldA);
        long seqOldB = seqOf(tenantB, oldB);
        long seqRecentC = seqOf(tenantC, recentC);
        long horizonBefore = horizon();

        long deleted = store.purge(Instant.parse("2002-01-01T00:00:00Z"));

        assertThat(deleted).isGreaterThanOrEqualTo(2);
        assertThat(rowCount(tenantA, oldA)).isZero();
        assertThat(rowCount(tenantB, oldB)).isZero();
        assertThat(rowCount(tenantC, recentC)).as("dòng mới không bị dọn").isEqualTo(1);
        long horizonAfter = horizon();
        assertThat(horizonAfter).isGreaterThanOrEqualTo(horizonBefore);
        assertThat(horizonAfter).isBetween(Math.max(seqOldA, seqOldB), seqRecentC - 1);
        // Người đọc còn giữ phiên bản cũ hơn mốc phải tải lại; người đọc ở ngay trước dòng còn lại vẫn thấy nó.
        assertThat(pollAs(tenantA, seqOldA - 1).reset()).isTrue();
        UpdatesResult survivor = pollAs(tenantC, seqRecentC - 1);
        assertThat(survivor.reset()).isFalse();
        assertThat(survivor.changes()).containsExactly(entry(VOUCHER, List.of(recentC)));
    }

    @Test
    void purgeWithNothingOldChangesNothing() {
        notify(UUID.randomUUID(), VOUCHER, Ids.newId());
        long horizonBefore = horizon();

        long deleted = store.purge(Instant.parse("1990-01-01T00:00:00Z"));

        assertThat(deleted).isZero();
        assertThat(horizon()).isEqualTo(horizonBefore);
    }

    /**
     * Ứng dụng chỉ thêm dòng, đọc và gán phiên bản (cột {@code seq}); không sửa nội dung dòng, không xóa, không đụng mốc dọn: mốc
     * chỉ đổi qua hàm {@code SECURITY DEFINER}, nếu không người đọc có thể không được báo {@code reset} khi cần.
     */
    @Test
    void appCannotTamperWithFeedRowsOrHorizon() {
        JdbcTemplate app = MepPostgres.jdbcAs(MepPostgres.APP);

        for (String statement : List.of(
                "delete from plt.change_feed",
                "update plt.change_feed set topic = 'abc.def'",
                "update plt.change_feed set entity_id = gen_random_uuid()",
                "update plt.change_feed_purge set purged_through = 0",
                "delete from plt.change_feed_purge",
                "insert into plt.change_feed_purge (id, purged_through, purged_at) values (gen_random_uuid(), 0, now())")) {
            assertThatThrownBy(() -> app.update(statement))
                    .as(statement)
                    .satisfies(denied -> assertThat(SqlStates.of(denied)).isEqualTo("42501"));
        }
    }

    @Test
    void clientsThatAreNotUsersAreDenied() {
        UUID tenant = UUID.randomUUID();
        SecurityContext previous = SecurityContextHolder.getContext();
        try {
            // Không có xác thực nào.
            SecurityContextHolder.clearContext();
            assertThatThrownBy(() ->
                            TenantContext.runAs(tenant, TenantContext.SYSTEM_USER_ID, () -> updates.changesSince(null)))
                    .isInstanceOf(AccessDeniedException.class);

            // Client dịch vụ: không phải người dùng.
            SecurityContext service = SecurityContextHolder.createEmptyContext();
            service.setAuthentication(new MepAuthenticationToken(
                    new ServiceClient("mep-integration", Set.of("integration.callback:write"))));
            SecurityContextHolder.setContext(service);
            assertThatThrownBy(() ->
                            TenantContext.runAs(tenant, TenantContext.SYSTEM_USER_ID, () -> updates.changesSince(null)))
                    .isInstanceOf(AccessDeniedException.class);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    // --- tiện ích ---

    /** Một transaction ngắn của tenant có báo một thay đổi. */
    private void notify(UUID tenant, String topic, UUID entity) {
        TenantFixtures.runAsTenant(
                tenant, () -> tx.executeWithoutResult(status -> platformApi.notifyChange(topic, entity)));
    }

    /** Như {@link #notify} nhưng đặt đồng hồ ở {@code changedAt} trong lúc báo (cột {@code changed_at}), rồi trả đồng hồ về. */
    private void notifyAt(UUID tenant, String topic, UUID entity, Instant changedAt) {
        Instant now = clock.instant();
        clock.setInstant(changedAt);
        try {
            notify(tenant, topic, entity);
        } finally {
            clock.setInstant(now);
        }
    }

    private UpdatesResult pollAs(UUID tenant, @Nullable Long since) {
        return asUser(tenant, () -> updates.changesSince(since));
    }

    private UpdatesResult pollAs(UUID tenant, @Nullable Long since, int limit) {
        return asUser(tenant, () -> updates.changesSince(since, limit));
    }

    /** Chạy dưới một người dùng đăng nhập của {@code tenant}: security context (cho {@code CurrentUser}) và {@code TenantContext}. */
    private static <T> T asUser(UUID tenant, Supplier<T> action) {
        UUID user = UUID.randomUUID();
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(
                new MepAuthenticationToken(new CurrentUser(user, tenant, "test.user", "Test User", Set.of())));
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(tenant, user, action);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private <T> @Nullable T inTenant(UUID tenant, Supplier<T> action) {
        return TenantFixtures.asTenant(tenant, () -> tx.execute(status -> action.get()));
    }

    private long rowCount(UUID tenant, UUID entity) {
        Long count = inTenant(
                tenant,
                () -> jdbc.sql("select count(*) from plt.change_feed where entity_id = :id")
                        .param("id", entity)
                        .query(Long.class)
                        .single());
        return count == null ? 0 : count;
    }

    /** Phiên bản của dòng đã commit của đối tượng (đối tượng chỉ được báo một lần ở test gọi hàm này). */
    private long seqOf(UUID tenant, UUID entity) {
        Long seq = inTenant(
                tenant,
                () -> jdbc.sql("select seq from plt.change_feed where entity_id = :id")
                        .param("id", entity)
                        .query(Long.class)
                        .single());
        assertThat(seq).as("dòng đã commit phải có phiên bản").isNotNull();
        return seq;
    }

    /** Phiên bản lớn nhất của các dòng của đối tượng (đối tượng có thể được báo nhiều lần). */
    private long seqOfLast(UUID tenant, UUID entity) {
        Long seq = inTenant(
                tenant,
                () -> jdbc.sql("select max(seq) from plt.change_feed where entity_id = :id")
                        .param("id", entity)
                        .query(Long.class)
                        .single());
        assertThat(seq).isNotNull();
        return seq;
    }

    private long horizon() {
        Long value = jdbc.sql("select purged_through from plt.change_feed_purge")
                .query(Long.class)
                .single();
        return value;
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(WAIT.toSeconds(), TimeUnit.SECONDS))
                    .as("chờ tín hiệu của luồng khác")
                    .isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Bị ngắt khi chờ tín hiệu của luồng khác", e);
        }
    }

    /**
     * Chờ (có hạn) tới khi có một phiên đang chờ khóa advisory theo tenant của change feed ({@code pg_locks} không cấp khóa):
     * đó là bằng chứng giao dịch thứ hai đã tới trigger và bị chặn ở khóa, không phải chưa kịp chạy.
     */
    private void awaitWaitingOnTenantLock(UUID tenant) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            Long waiting = jdbc.sql("""
                            select count(*) from pg_locks
                            where locktype = 'advisory' and not granted
                              and ((classid::bigint << 32) | objid::bigint) = hashtextextended(cast(:key as text), 0)
                            """)
                    .param("key", "mep:change_feed:" + tenant)
                    .query(Long.class)
                    .single();
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Không có phiên nào chờ khóa change feed của tenant " + tenant + " trong " + WAIT);
    }
}
