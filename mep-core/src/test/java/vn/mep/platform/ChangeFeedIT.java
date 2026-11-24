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
import org.springframework.transaction.NestedTransactionNotSupportedException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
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
 * Mọi IT dùng chung một database và hàm dọn xóa dòng của <b>mọi</b> tenant, nên mỗi test dùng tenant ngẫu nhiên của riêng mình
 * (mốc dọn cũng theo tenant), chỉ khẳng định về dòng và mốc của mình và tính kỳ vọng theo giá trị đã đọc; không khẳng định số
 * dòng toàn bảng. Test dọn đặt {@code changed_at} ở năm 2001 (xa quá khứ) để chỉ dọn dòng của chính nó.
 */
@MepIntegrationTest
class ChangeFeedIT {

    private static final String VOUCHER = "tst.sample_voucher";
    private static final String ORDER = "tst.sample_order";
    private static final Duration WAIT = Duration.ofSeconds(15);

    /** {@code changed_at} xa quá khứ của các dòng test dọn (không trùng dòng nào của test khác, đồng hồ test ở năm 2026). */
    private static final Instant FAR_PAST = Instant.parse("2001-03-01T00:00:00Z");

    /** Mốc hạn lưu truyền cho hàm dọn: chỉ dòng {@link #FAR_PAST} cũ hơn nó. */
    private static final Instant PURGE_BEFORE = Instant.parse("2002-01-01T00:00:00Z");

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
     * Mốc dọn theo tenant: dọn dòng cũ của tenant bận không đụng tới tenant im lặng. Người dùng của tenant im lặng giữ phiên bản
     * cũ (nhỏ hơn mốc của tenant bận) vẫn hỏi bình thường: không {@code reset}, không thay đổi, và vẫn nhận thay đổi mới. Với mốc
     * dùng chung mọi tenant thì họ bị tải lại cả màn hình ở mỗi lần dọn.
     */
    @Test
    void purgeOfAnotherTenantDoesNotResetQuietTenant() {
        UUID quiet = UUID.randomUUID();
        UUID busy = UUID.randomUUID();
        UUID oldRow = Ids.newId();
        notify(quiet, VOUCHER, Ids.newId());
        long known = pollAs(quiet, null).version();
        notifyAt(busy, VOUCHER, oldRow, FAR_PAST); // phiên bản lớn hơn known
        long busySeq = seqOf(busy, oldRow);
        assertThat(busySeq).isGreaterThan(known);

        long deleted = store.purge(PURGE_BEFORE);

        assertThat(deleted).isGreaterThanOrEqualTo(1);
        assertThat(horizonOf(busy)).isEqualTo(busySeq);
        assertThat(horizonOf(quiet))
                .as("tenant im lặng không có dòng bị dọn nên không có mốc")
                .isZero();
        UpdatesResult result = pollAs(quiet, known);
        assertThat(result.reset()).isFalse();
        assertThat(result.hasMore()).isFalse();
        assertThat(result.changes()).isEmpty();
        assertThat(result.version()).isEqualTo(known);

        UUID later = Ids.newId();
        notify(quiet, VOUCHER, later);
        UpdatesResult afterChange = pollAs(quiet, known);
        assertThat(afterChange.reset()).isFalse();
        assertThat(afterChange.changes()).containsExactly(entry(VOUCHER, List.of(later)));
    }

    /**
     * Tenant có dòng bị dọn: người dùng giữ phiên bản cũ hơn mốc của tenant bị {@code reset} đúng một lần; với {@code version}
     * vừa nhận (không nhỏ hơn mốc) lần sau không {@code reset} nữa và dòng chảy bình thường tiếp tục.
     */
    @Test
    void purgedTenantIsResetOnceThenNot() {
        UUID tenant = UUID.randomUUID();
        UUID oldRow = Ids.newId();
        notify(tenant, VOUCHER, Ids.newId());
        long known = pollAs(tenant, null).version();
        notifyAt(tenant, VOUCHER, oldRow, FAR_PAST);
        long oldSeq = seqOf(tenant, oldRow);

        store.purge(PURGE_BEFORE);

        UpdatesResult first = pollAs(tenant, known);
        assertThat(first.reset()).isTrue();
        assertThat(first.changes()).isEmpty();
        assertThat(first.hasMore()).isFalse();
        assertThat(first.version()).isEqualTo(oldSeq);

        UpdatesResult second = pollAs(tenant, first.version());
        assertThat(second.reset()).isFalse();
        assertThat(second.changes()).isEmpty();
        assertThat(second.version()).isEqualTo(first.version());

        UUID later = Ids.newId();
        notify(tenant, VOUCHER, later);
        UpdatesResult third = pollAs(tenant, second.version());
        assertThat(third.reset()).isFalse();
        assertThat(third.changes()).containsExactly(entry(VOUCHER, List.of(later)));
    }

    @Test
    void purgeDeletesOldRowsOfEveryTenantAndAdvancesEachHorizon() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID tenantC = UUID.randomUUID();
        UUID oldA = Ids.newId();
        UUID recentA = Ids.newId();
        UUID oldB = Ids.newId();
        UUID recentC = Ids.newId();
        notifyAt(tenantA, VOUCHER, oldA, FAR_PAST);
        notifyAt(tenantB, VOUCHER, oldB, FAR_PAST);
        notify(
                tenantA, VOUCHER,
                recentA); // changed_at theo đồng hồ test (2026), phiên bản lớn hơn dòng cũ của chính tenant A
        notify(tenantC, VOUCHER, recentC);
        long seqOldA = seqOf(tenantA, oldA);
        long seqOldB = seqOf(tenantB, oldB);
        long seqRecentC = seqOf(tenantC, recentC);

        long deleted = store.purge(PURGE_BEFORE);

        assertThat(deleted).isGreaterThanOrEqualTo(2);
        assertThat(rowCount(tenantA, oldA)).isZero();
        assertThat(rowCount(tenantB, oldB)).isZero();
        assertThat(rowCount(tenantA, recentA))
                .as("dòng mới của cùng tenant không bị dọn")
                .isEqualTo(1);
        assertThat(rowCount(tenantC, recentC)).as("dòng mới không bị dọn").isEqualTo(1);
        // Mốc của từng tenant là seq lớn nhất đã xóa của chính tenant đó; tenant không có dòng bị xóa không có mốc.
        assertThat(horizonOf(tenantA)).isEqualTo(seqOldA);
        assertThat(horizonOf(tenantB)).isEqualTo(seqOldB);
        assertThat(horizonOf(tenantC)).isZero();
        // Người đọc cũ hơn mốc phải tải lại; người đọc ở đúng mốc thấy các dòng còn lại.
        assertThat(pollAs(tenantA, seqOldA - 1).reset()).isTrue();
        UpdatesResult atHorizon = pollAs(tenantA, seqOldA);
        assertThat(atHorizon.reset()).isFalse();
        assertThat(atHorizon.changes()).containsExactly(entry(VOUCHER, List.of(recentA)));
        UpdatesResult untouched = pollAs(tenantC, seqRecentC - 1);
        assertThat(untouched.reset()).isFalse();
        assertThat(untouched.changes()).containsExactly(entry(VOUCHER, List.of(recentC)));
    }

    @Test
    void purgeWithNothingOldChangesNothing() {
        UUID tenant = UUID.randomUUID();
        notify(tenant, VOUCHER, Ids.newId());

        long deleted = store.purge(Instant.parse("1990-01-01T00:00:00Z"));

        assertThat(deleted).isZero();
        assertThat(horizonOf(tenant)).isZero();
    }

    /**
     * Mốc không bao giờ lùi: hai lần dọn liên tiếp nâng mốc theo dòng mới xóa; lần dọn không còn dòng quá hạn của tenant giữ
     * nguyên mốc; và lần dọn chỉ xóa dòng có seq nhỏ hơn mốc đang có (mốc đã bị nâng sẵn) cũng giữ mốc cao.
     */
    @Test
    void horizonNeverMovesBackwards() {
        UUID tenant = UUID.randomUUID();
        UUID first = Ids.newId();
        UUID second = Ids.newId();
        UUID third = Ids.newId();
        notifyAt(tenant, VOUCHER, first, FAR_PAST);
        long firstSeq = seqOf(tenant, first);
        store.purge(PURGE_BEFORE);
        assertThat(horizonOf(tenant)).isEqualTo(firstSeq);

        notifyAt(tenant, VOUCHER, second, FAR_PAST);
        long secondSeq = seqOf(tenant, second);
        store.purge(PURGE_BEFORE);
        assertThat(horizonOf(tenant)).isEqualTo(secondSeq).isGreaterThan(firstSeq);

        // Không có dòng nào quá hạn của tenant: mốc đứng yên.
        store.purge(PURGE_BEFORE);
        assertThat(horizonOf(tenant)).isEqualTo(secondSeq);

        // Mốc đã cao hơn mọi dòng sắp xóa: giữ mốc cao (greatest), không hạ về seq của dòng vừa xóa.
        notifyAt(tenant, VOUCHER, third, FAR_PAST);
        long thirdSeq = seqOf(tenant, third);
        long raised = thirdSeq + 1_000_000L;
        MepPostgres.jdbcAsSuperuser()
                .update("update plt.change_feed_horizon set purged_through = ? where tenant_id = ?", raised, tenant);
        store.purge(PURGE_BEFORE);
        assertThat(rowCount(tenant, third)).isZero();
        assertThat(horizonOf(tenant)).isEqualTo(raised);
    }

    /**
     * Dòng chưa hết hạn nhưng có seq nhỏ hơn mốc: một giao dịch báo thay đổi trước (nên {@code changed_at} xa quá khứ) mà commit
     * sau một giao dịch khác báo muộn hơn. Hàm dọn xóa dòng hết hạn và nâng mốc lên seq của nó, dòng chưa hết hạn nằm lại. Người
     * đọc ở phiên bản cũ hơn mốc bị {@code reset} (thừa nhưng an toàn), người đọc ở mốc không sót gì.
     */
    @Test
    void unexpiredRowBelowHorizonStaysAndReadersAtHorizonMissNothing() {
        UUID tenant = UUID.randomUUID();
        UUID late = Ids.newId(); // báo trước (changed_at xa quá khứ) nhưng commit sau
        UUID early = Ids.newId(); // báo sau (changed_at hiện tại) nhưng commit trước
        TransactionTemplate requiresNew = new TransactionTemplate(tx.getTransactionManager());
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        long since = pollAs(tenant, null).version();

        TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(outer -> {
                    Instant now = clock.instant();
                    clock.setInstant(FAR_PAST);
                    platformApi.notifyChange(VOUCHER, late);
                    clock.setInstant(now);
                    requiresNew.executeWithoutResult(inner -> platformApi.notifyChange(VOUCHER, early));
                }));
        long earlySeq = seqOf(tenant, early);
        long lateSeq = seqOf(tenant, late);
        assertThat(lateSeq)
                .as("giao dịch ngoài commit sau nên có phiên bản lớn hơn")
                .isGreaterThan(earlySeq);

        store.purge(PURGE_BEFORE);

        assertThat(rowCount(tenant, late)).isZero();
        assertThat(rowCount(tenant, early)).as("dòng chưa hết hạn nằm lại").isEqualTo(1);
        assertThat(horizonOf(tenant)).isEqualTo(lateSeq);
        assertThat(pollAs(tenant, since).reset()).isTrue();
        UpdatesResult atHorizon = pollAs(tenant, lateSeq);
        assertThat(atHorizon.reset()).isFalse();
        assertThat(atHorizon.changes()).isEmpty();
    }

    /** Mỗi tenant chỉ thấy mốc của chính mình (RLS trên {@code plt.change_feed_horizon}). */
    @Test
    void horizonIsIsolatedPerTenant() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID tenantC = UUID.randomUUID();
        notifyAt(tenantA, VOUCHER, Ids.newId(), FAR_PAST);
        notifyAt(tenantB, VOUCHER, Ids.newId(), FAR_PAST);
        notify(tenantC, VOUCHER, Ids.newId());

        store.purge(PURGE_BEFORE);

        assertThat(visibleHorizonTenants(tenantA)).containsExactly(tenantA);
        assertThat(visibleHorizonTenants(tenantB)).containsExactly(tenantB);
        assertThat(visibleHorizonTenants(tenantC)).isEmpty();
        assertThat(inTenant(
                        tenantB,
                        () -> jdbc.sql("select count(*) from plt.change_feed_horizon where tenant_id = :id")
                                .param("id", tenantA)
                                .query(Long.class)
                                .single()))
                .as("tenant B không thấy mốc của tenant A dù hỏi đích danh")
                .isZero();
    }

    /**
     * Canh một giả định của việc gộp trùng: không có đường nào tới savepoint. {@code JpaTransactionManager} với
     * {@code HibernateJpaDialect} không hỗ trợ {@code Propagation.NESTED}, nên rollback về savepoint (xóa dòng đã insert mà tập
     * "đã báo" vẫn nhớ) không xảy ra. Nếu test này đỏ vì nền đã đổi thì {@code RecordedChanges} (đã xử lý savepoint, có
     * {@code RecordedChangesTest}) phải được kiểm lại với transaction manager mới.
     */
    @Test
    void nestedTransactionsAreNotSupported() {
        UUID tenant = UUID.randomUUID();
        AbstractPlatformTransactionManager manager = (AbstractPlatformTransactionManager) tx.getTransactionManager();
        boolean before = manager.isNestedTransactionAllowed();
        manager.setNestedTransactionAllowed(true); // dù bật cờ, dialect JPA cũng không có savepoint
        try {
            TransactionTemplate nested = new TransactionTemplate(manager);
            nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);

            Throwable thrown = catchThrowable(() -> TenantFixtures.runAsTenant(
                    tenant, () -> tx.executeWithoutResult(outer -> nested.executeWithoutResult(inner -> {}))));

            assertThat(thrown).isInstanceOf(NestedTransactionNotSupportedException.class);
        } finally {
            manager.setNestedTransactionAllowed(before);
        }
    }

    /**
     * Dòng không gán được {@code seq} lúc commit (ở đây: biến phiên {@code app.tenant_id} bị đổi sang tenant khác sau khi insert nên
     * RLS ẩn dòng khỏi câu {@code update} của trigger) phải làm hỏng commit. Nếu không, dòng commit với {@code seq = null}: người
     * đọc không bao giờ thấy và hàm dọn không bao giờ xóa, tức là thay đổi mất trong im lặng.
     */
    @Test
    void rowThatCannotBeNumberedFailsTheCommit() {
        UUID tenant = UUID.randomUUID();
        UUID entity = Ids.newId();

        Throwable thrown = catchThrowable(() -> TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(status -> {
                    platformApi.notifyChange(VOUCHER, entity);
                    jdbc.sql("select set_config('app.tenant_id', :other, true)")
                            .param("other", UUID.randomUUID().toString())
                            .query(String.class)
                            .single();
                })));

        assertThat(thrown).isNotNull();
        assertThat(SqlStates.of(thrown)).as("raise exception của trigger").isEqualTo("P0001");
        assertThat(rowCount(tenant, entity))
                .as("commit hỏng nên không có dòng nào")
                .isZero();
    }

    /**
     * Thứ tự {@code seq} = thứ tự commit chỉ đúng khi sequence không giữ trước khối giá trị cho từng phiên ({@code cache 1}) và
     * không quay vòng: canh để không ai "tối ưu" sequence mà phá lời hứa "không sót thay đổi".
     */
    @Test
    void sequenceHasNoCacheAndDoesNotCycle() {
        var sequence = jdbc.sql(
                        "select seqcache, seqcycle from pg_sequence where seqrelid = 'plt.change_feed_seq'::regclass")
                .query((rs, rowNum) -> java.util.Map.entry(rs.getLong("seqcache"), rs.getBoolean("seqcycle")))
                .single();

        assertThat(sequence.getKey()).isEqualTo(1L);
        assertThat(sequence.getValue()).isFalse();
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
                "update plt.change_feed_horizon set purged_through = 0",
                "delete from plt.change_feed_horizon",
                "insert into plt.change_feed_horizon (id, tenant_id, purged_through, purged_at)"
                        + " values (gen_random_uuid(), gen_random_uuid(), 1, now())")) {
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

    /** Mốc dọn của tenant (0 khi tenant chưa từng có dòng bị dọn), đọc dưới RLS của chính tenant. */
    private long horizonOf(UUID tenant) {
        Long value = inTenant(
                tenant,
                () -> jdbc.sql("select coalesce(max(purged_through), 0) from plt.change_feed_horizon")
                        .query(Long.class)
                        .single());
        return value == null ? 0 : value;
    }

    /** Các tenant có dòng mốc mà phiên của {@code tenant} thấy được. */
    private List<UUID> visibleHorizonTenants(UUID tenant) {
        List<UUID> visible = inTenant(
                tenant,
                () -> jdbc.sql("select tenant_id from plt.change_feed_horizon")
                        .query(UUID.class)
                        .list());
        return visible == null ? List.of() : visible;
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
