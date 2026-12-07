package vn.mep.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionTemplate;
import vn.mep.platform.internal.outbox.LockedEvent;
import vn.mep.platform.internal.outbox.OutboxCandidate;
import vn.mep.platform.internal.outbox.OutboxStats;
import vn.mep.platform.internal.outbox.OutboxStore;
import vn.mep.platform.internal.web.TraceIds;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.testsupport.MepIntegrationTest;
import vn.mep.testsupport.MepPostgres;
import vn.mep.testsupport.MutableClock;
import vn.mep.testsupport.SqlStates;
import vn.mep.testsupport.TenantFixtures;
import vn.mep.testsupport.ThreadDumpOnFailure;

/**
 * Outbox trên PostgreSQL thật (ADR 0002, ADR 0017): {@code PlatformApi.publish} ghi sự kiện cùng transaction với người
 * gọi, và hàm {@code SECURITY DEFINER} liệt kê ứng viên của mọi tenant mà không cần tenant.
 * <p>
 * Mọi IT dùng chung một database và các test sau (worker) cũng quét {@code plt.outbox_event}, nên mỗi test dùng tenant
 * ngẫu nhiên, chỉ đọc theo id của mình và <b>xóa sự kiện của mình ở {@code @AfterEach}</b>. Test về {@code claim} và
 * {@code stats} đặt đồng hồ ở một mốc xa trong quá khứ mà test khác không dùng, để lô ứng viên chỉ chứa sự kiện của chúng.
 * <p>
 * Đã có một lần CI đỏ chập chờn ở {@code markDoneIfCompleteNeedsEveryListedHandler}: sự kiện thành {@code DONE} giữa hai
 * câu khẳng định, với {@code processedAt} là giờ mặc định của {@code MutableClock} của một context khác (không phải giờ
 * test đặt), tức một {@code OutboxProcessor} ở context khác đã nhặt sự kiện. Chưa tái hiện được, nên {@link
 * ThreadDumpOnFailure} đính vào báo cáo lỗi danh sách luồng scheduler và luồng chạy code {@code vn.mep} còn sống để lần
 * sau chỉ ra thủ phạm. Có nguyên nhân thì sửa ở gốc và có thể gỡ.
 */
@MepIntegrationTest
@ExtendWith(ThreadDumpOnFailure.class)
class OutboxStoreIT {

    private static final String EVENT_TYPE = "tst.SampleVoucherApproved";
    private static final String AGGREGATE_TYPE = "tst.sample_voucher";

    @Autowired
    PlatformApi platformApi;

    @Autowired
    OutboxStore store;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    MutableClock clock;

    /** Sự kiện test này đã tạo, để xóa ở {@link #deleteEventsOfThisTest()}. */
    private final List<Created> created = new ArrayList<>();

    /** Nội dung sự kiện mẫu; số tiền kiểm cách ghi {@code BigDecimal} thành chuỗi. */
    record VoucherApproved(UUID voucherId, BigDecimal amount) {}

    /** Dùng để dựng payload có kích thước chính xác. */
    record Blob(String text) {}

    private record Created(UUID tenantId, UUID eventId) {}

    @AfterEach
    void deleteEventsOfThisTest() {
        for (Created event : created) {
            inTenant(
                    event.tenantId(),
                    () -> jdbc.sql("delete from plt.outbox_event where id = :id")
                            .param("id", event.eventId())
                            .update());
        }
    }

    @Test
    void publishInsideTransactionStoresPendingEvent() {
        UUID tenant = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID voucherId = UUID.randomUUID();
        Instant now = Instant.parse("2026-03-10T08:15:30.123456Z");
        clock.setInstant(now);
        String traceId = "0123456789abcdef0123456789abcdef";

        UUID eventId;
        MDC.put(TraceIds.MDC_KEY, traceId);
        try {
            eventId = TenantContext.callAs(
                    tenant,
                    user,
                    () -> tx.execute(status -> platformApi.publish(
                            EVENT_TYPE,
                            AGGREGATE_TYPE,
                            voucherId,
                            new VoucherApproved(voucherId, new BigDecimal("1500000.00")))));
        } finally {
            MDC.remove(TraceIds.MDC_KEY);
        }
        created.add(new Created(tenant, eventId));

        assertThat(eventId.version()).isEqualTo(7);
        EventRow row = rowOf(tenant, eventId).orElseThrow();
        assertThat(row.tenantId()).isEqualTo(tenant);
        assertThat(row.eventType()).isEqualTo(EVENT_TYPE);
        assertThat(row.aggregateType()).isEqualTo(AGGREGATE_TYPE);
        assertThat(row.aggregateId()).isEqualTo(voucherId);
        assertThat(row.status()).isEqualTo("PENDING");
        assertThat(row.attempts()).isZero();
        assertThat(row.availableAt()).isEqualTo(now);
        assertThat(row.lastError()).isNull();
        assertThat(row.processedAt()).isNull();
        assertThat(row.traceId()).isEqualTo(traceId);
        assertThat(row.version()).isZero();
        assertThat(row.createdAt()).isEqualTo(now);
        assertThat(row.createdBy()).isEqualTo(user);
        assertThat(row.updatedAt()).isEqualTo(now);
        assertThat(row.updatedBy()).isEqualTo(user);
        // BigDecimal ra chuỗi dạng thường, giữ nguyên số chữ số thập phân; jsonb không đổi giá trị chuỗi.
        assertThat(row.amount()).isEqualTo("1500000.00");
        assertThat(row.payloadVoucherId()).isEqualTo(voucherId.toString());
    }

    @Test
    void publishWithoutTraceIdStoresNull() {
        UUID tenant = UUID.randomUUID();
        MDC.remove(TraceIds.MDC_KEY);

        UUID eventId = publishAs(tenant, new VoucherApproved(UUID.randomUUID(), BigDecimal.TEN));

        assertThat(rowOf(tenant, eventId).orElseThrow().traceId()).isNull();
    }

    @Test
    void publishOutsideTransactionIsRejected() {
        UUID tenant = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();

        Throwable thrown = catchThrowable(() -> TenantFixtures.runAsTenant(
                tenant,
                () -> platformApi.publish(
                        EVENT_TYPE, AGGREGATE_TYPE, aggregateId, new VoucherApproved(aggregateId, BigDecimal.ONE))));

        assertThat(thrown).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(countByAggregate(tenant, aggregateId)).isZero();
    }

    @Test
    void rolledBackTransactionLeavesNoEvent() {
        UUID tenant = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        AtomicReference<UUID> eventId = new AtomicReference<>();

        TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(status -> {
                    eventId.set(platformApi.publish(
                            EVENT_TYPE, AGGREGATE_TYPE, aggregateId, new VoucherApproved(aggregateId, BigDecimal.ONE)));
                    // Chứng từ ghi dở bị hủy thì sự kiện của nó cũng phải mất theo (ADR 0002).
                    status.setRollbackOnly();
                }));

        assertThat(eventId.get()).isNotNull();
        assertThat(rowOf(tenant, eventId.get())).isEmpty();
        assertThat(countByAggregate(tenant, aggregateId)).isZero();
    }

    /**
     * Người gọi bắt lỗi của {@code publish} rồi vẫn cố commit thì commit bị từ chối: không thể ghi chứng từ mà thiếu
     * sự kiện của nó chỉ vì nuốt lỗi.
     */
    @Test
    void swallowingAFailedPublishDoesNotLetTheCallerCommit() {
        UUID tenant = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        UUID document = Ids.newId();
        AtomicReference<Throwable> swallowed = new AtomicReference<>();

        Throwable thrown = catchThrowable(() -> TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(status -> {
                    // Chứng từ giả: một dòng cùng transaction, sẽ phải mất theo nếu transaction không commit được.
                    insertRawEvent(document, tenant);
                    swallowed.set(catchThrowable(() -> platformApi.publish(
                            "sai-dang",
                            AGGREGATE_TYPE,
                            aggregateId,
                            new VoucherApproved(aggregateId, BigDecimal.ONE))));
                })));

        assertThat(swallowed.get()).isInstanceOf(IllegalArgumentException.class);
        assertThat(thrown).isInstanceOf(UnexpectedRollbackException.class);
        assertThat(rowOf(tenant, document)).isEmpty();
    }

    @Test
    void publishWithoutTenantContextIsRejected() {
        UUID aggregateId = UUID.randomUUID();

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> platformApi.publish(
                        EVENT_TYPE, AGGREGATE_TYPE, aggregateId, new VoucherApproved(aggregateId, BigDecimal.ONE))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tenant");
    }

    @Test
    void invalidEventTypeOrAggregateTypeIsRejected() {
        UUID tenant = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        List<String> invalidEventTypes = List.of(
                "SampleVoucherApproved", // thiếu tiền tố module
                "tst.sampleVoucherApproved", // phần tên không viết hoa chữ đầu
                "TST.SampleVoucherApproved", // tiền tố viết hoa
                "t.SampleVoucherApproved", // tiền tố quá ngắn
                "tests.SampleVoucherApproved", // tiền tố quá dài
                "tst.Ab", // tên quá ngắn
                "tst.Sample Voucher", // có khoảng trắng
                "tst.Sample_Voucher", // dấu gạch dưới
                "tst.S" + "a".repeat(81), // tên dài hơn 81 ký tự
                "tst.SampleVoucherApproved\n", // ký tự xuống dòng ở cuối
                "");
        List<String> invalidAggregateTypes = List.of(
                "sample_voucher", // thiếu tiền tố module
                "tst.Sample_voucher", // chữ đầu viết hoa
                "tst.s", // tên quá ngắn
                "tst.sample-voucher", // gạch ngang
                "tst.sample voucher",
                "tst.s" + "a".repeat(61), // tên dài hơn 61 ký tự
                "tst.sample_voucher\n",
                "");

        for (String eventType : invalidEventTypes) {
            assertThat(publishFails(tenant, eventType, AGGREGATE_TYPE, aggregateId))
                    .as("event_type %s", eventType)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        for (String aggregateType : invalidAggregateTypes) {
            assertThat(publishFails(tenant, EVENT_TYPE, aggregateType, aggregateId))
                    .as("aggregate_type %s", aggregateType)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(countByAggregate(tenant, aggregateId)).isZero();
    }

    @Test
    void longestAllowedTypesAreAccepted() {
        UUID tenant = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();
        String eventType = "abcd.S" + "a".repeat(80);
        String aggregateType = "abcd.s" + "a".repeat(60);

        UUID eventId = TenantFixtures.asTenant(
                tenant,
                () -> tx.execute(status -> platformApi.publish(
                        eventType, aggregateType, aggregateId, new VoucherApproved(aggregateId, BigDecimal.ONE))));
        created.add(new Created(tenant, eventId));

        EventRow row = rowOf(tenant, eventId).orElseThrow();
        assertThat(row.eventType()).isEqualTo(eventType);
        assertThat(row.aggregateType()).isEqualTo(aggregateType);
    }

    @Test
    void oversizedPayloadIsRejected() {
        UUID tenant = UUID.randomUUID();
        UUID aggregateId = UUID.randomUUID();

        // {"text":"…"} dài 11 ký tự cộng phần nội dung: 65525 ký tự ASCII là đúng 65536 byte (mức cho phép).
        UUID accepted = publishAs(tenant, aggregateId, new Blob("a".repeat(65_525)));
        assertThat(rowOf(tenant, accepted)).isPresent();

        assertThat(publishPayloadFails(tenant, aggregateId, new Blob("a".repeat(65_526))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("65537")
                .hasMessageContaining("65536");
        // Giới hạn tính theo byte UTF-8 chứ không theo số ký tự: 30000 chữ "ệ" (3 byte) chỉ dài 30011 ký tự.
        assertThat(publishPayloadFails(tenant, aggregateId, new Blob("ệ".repeat(30_000))))
                .isInstanceOf(IllegalArgumentException.class);
        // Chỉ một sự kiện (cái hợp lệ) nằm trong bảng.
        assertThat(countByAggregate(tenant, aggregateId)).isEqualTo(1);
    }

    @Test
    void claimListsPendingEventsOfEveryTenantInOrder() {
        UUID tenantX = UUID.randomUUID();
        UUID tenantY = UUID.randomUUID();
        Instant start = Instant.parse("1999-03-04T05:00:00Z");
        clock.setInstant(start);
        UUID first = publishAs(tenantX, "tst.FirstOne");
        clock.setInstant(start.plusSeconds(1));
        UUID second = publishAs(tenantY, "tst.SecondOne");
        clock.setInstant(start.plusSeconds(2));
        UUID third = publishAs(tenantX, "tst.ThirdOne");
        clock.setInstant(start.plusSeconds(3));
        UUID done = publishAs(tenantY, "tst.DoneOne");
        clock.setInstant(start.plus(Duration.ofHours(1)));
        UUID future = publishAs(tenantX, "tst.FutureOne");
        clock.setInstant(start.plusSeconds(4));
        UUID failed = publishAs(tenantY, "tst.FailedOne");
        markDone(tenantY, done, start.plusSeconds(5));
        markFailed(tenantY, failed);
        Instant now = start.plusSeconds(10);

        // Gọi không có tenant (đúng như poller của worker): vẫn thấy sự kiện của cả hai tenant.
        assertThat(TenantContext.currentTenantId()).isEmpty();
        List<OutboxCandidate> candidates = store.claim(now, 100);

        // Sự kiện DONE, FAILED và sự kiện chưa đến hạn không có trong danh sách.
        assertThat(candidates)
                .containsExactly(
                        new OutboxCandidate(first, tenantX, "tst.FirstOne"),
                        new OutboxCandidate(second, tenantY, "tst.SecondOne"),
                        new OutboxCandidate(third, tenantX, "tst.ThirdOne"));
        assertThat(candidates).extracting(OutboxCandidate::eventId).doesNotContain(done, failed, future);
        // Tôn trọng cỡ lô, giữ thứ tự (available_at, id).
        assertThat(store.claim(now, 2)).extracting(OutboxCandidate::eventId).containsExactly(first, second);
        // Cỡ lô không hợp lệ bị kẹp về ít nhất 1, không lỗi và không trả cả bảng.
        assertThat(store.claim(now, 0)).extracting(OutboxCandidate::eventId).containsExactly(first);
        assertThat(store.claim(now, -5)).extracting(OutboxCandidate::eventId).containsExactly(first);
        // Đến hạn của sự kiện hẹn giờ thì nó vào danh sách, đứng sau những sự kiện cũ hơn.
        assertThat(store.claim(start.plus(Duration.ofHours(2)), 100))
                .extracting(OutboxCandidate::eventId)
                .containsExactly(first, second, third, future);
    }

    @Test
    void claimOrdersByAvailableAtThenId() {
        UUID tenant = UUID.randomUUID();
        Instant at = Instant.parse("1999-06-07T08:00:00Z");
        clock.setInstant(at);
        // Cùng available_at: id UUID v7 tăng dần theo thứ tự sinh nên thứ tự publish là thứ tự trả về.
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(publishAs(tenant, "tst.SameInstant"));
        }

        assertThat(store.claim(at, 100)).extracting(OutboxCandidate::eventId).containsExactlyElementsOf(ids);
    }

    @Test
    void claimDoesNotLockOrChangeAnything() {
        UUID tenant = UUID.randomUUID();
        Instant at = Instant.parse("1999-09-10T11:00:00Z");
        clock.setInstant(at);
        UUID eventId = publishAs(tenant, "tst.Untouched");

        List<OutboxCandidate> once = store.claim(at, 100);
        List<OutboxCandidate> twice = store.claim(at, 100);

        // Hàm chỉ liệt kê: gọi lại cho cùng kết quả, trạng thái và số lần thử không đổi (khóa dòng làm ở bước sau).
        assertThat(once).containsExactly(new OutboxCandidate(eventId, tenant, "tst.Untouched"));
        assertThat(twice).isEqualTo(once);
        EventRow row = rowOf(tenant, eventId).orElseThrow();
        assertThat(row.status()).isEqualTo("PENDING");
        assertThat(row.attempts()).isZero();
        assertThat(row.version()).isZero();
    }

    @Test
    void otherTenantCannotSeeEvents() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID eventId = publishAs(tenantA, new VoucherApproved(UUID.randomUUID(), BigDecimal.TEN));

        long seenByB = inTenant(
                tenantB,
                () -> jdbc.sql("select count(*) from plt.outbox_event where id = :id")
                        .param("id", eventId)
                        .query(Long.class)
                        .single());
        int updatedByB = inTenant(
                tenantB,
                () -> jdbc.sql("update plt.outbox_event set status = 'DONE' where id = :id")
                        .param("id", eventId)
                        .update());
        int deletedByB = inTenant(
                tenantB,
                () -> jdbc.sql("delete from plt.outbox_event where id = :id")
                        .param("id", eventId)
                        .update());

        assertThat(seenByB).isZero();
        assertThat(updatedByB).isZero();
        assertThat(deletedByB).isZero();
        assertThat(rowOf(tenantA, eventId).orElseThrow().status()).isEqualTo("PENDING");
    }

    @Test
    void insertingEventForAnotherTenantIsRejected() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();

        Throwable thrown = catchThrowable(() -> inTenant(tenantB, () -> insertRawEvent(UUID.randomUUID(), tenantA)));

        assertThat(SqlStates.of(thrown)).isEqualTo("42501");
    }

    @Test
    void handledRowCannotPointToAnotherTenantsEvent() {
        UUID tenantA = UUID.randomUUID();
        UUID tenantB = UUID.randomUUID();
        UUID eventId = publishAs(tenantA, new VoucherApproved(UUID.randomUUID(), BigDecimal.TEN));
        Instant now = clock.instant();

        // Tenant B ghi dòng của chính mình nhưng trỏ vào sự kiện của A: khóa ngoại ghép (tenant_id, event_id) chặn.
        Throwable crossTenant =
                catchThrowable(() -> inTenant(tenantB, () -> insertHandled(tenantB, eventId, "ke-toan", now)));
        // Tenant B ghi dòng mang tenant của A: RLS chặn trước khi tới khóa ngoại.
        Throwable wrongTenantColumn =
                catchThrowable(() -> inTenant(tenantB, () -> insertHandled(tenantA, eventId, "ke-toan", now)));

        assertThat(SqlStates.of(crossTenant)).isEqualTo("23503");
        assertThat(SqlStates.of(wrongTenantColumn)).isEqualTo("42501");
        assertThat(handledCount(tenantA, eventId)).isZero();
        // Chính chủ ghi được; ghi lại cùng cặp (sự kiện, handler) là vi phạm duy nhất (đúng một lần cho mỗi handler).
        assertThat(inTenant(tenantA, () -> insertHandled(tenantA, eventId, "ke-toan", now)))
                .isEqualTo(1);
        assertThat(inTenant(tenantA, () -> insertHandled(tenantA, eventId, "gui-email", now)))
                .isEqualTo(1);
        Throwable duplicate =
                catchThrowable(() -> inTenant(tenantA, () -> insertHandled(tenantA, eventId, "ke-toan", now)));
        assertThat(SqlStates.of(duplicate)).isEqualTo("23505");
        assertThat(handledCount(tenantA, eventId)).isEqualTo(2);
        assertThat(handledCount(tenantB, eventId)).isZero();
    }

    /** Dòng ghi nhận handler xóa theo sự kiện (job dọn của task sau xóa sự kiện {@code DONE} cũ), không phải xóa tay. */
    @Test
    void deletingEventDeletesItsHandledRows() {
        UUID tenant = UUID.randomUUID();
        UUID eventId = publishAs(tenant, new VoucherApproved(UUID.randomUUID(), BigDecimal.TEN));
        inTenant(tenant, () -> insertHandled(tenant, eventId, "ke-toan", clock.instant()));
        assertThat(handledCount(tenant, eventId)).isEqualTo(1);

        int deleted = inTenant(
                tenant,
                () -> jdbc.sql("delete from plt.outbox_event where id = :id")
                        .param("id", eventId)
                        .update());

        assertThat(deleted).isEqualTo(1);
        assertThat(handledCount(tenant, eventId)).isZero();
    }

    @Test
    void readonlyCannotClaim() {
        JdbcTemplate readonly = MepPostgres.jdbcAs(MepPostgres.READONLY);

        Throwable claim = catchThrowable(() -> readonly.queryForList(
                "select * from plt.claim_outbox_events('2026-01-01T00:00:00Z'::timestamptz, 10)"));
        Throwable stats = catchThrowable(
                () -> readonly.queryForList("select * from plt.outbox_stats('2026-01-01T00:00:00Z'::timestamptz)"));

        assertThat(claim).isInstanceOf(DataAccessException.class);
        assertThat(SqlStates.of(claim)).isEqualTo("42501");
        assertThat(stats).isInstanceOf(DataAccessException.class);
        assertThat(SqlStates.of(stats)).isEqualTo("42501");
    }

    /** Payload sự kiện là bản sao dữ liệu nghiệp vụ nên role báo cáo không đọc bảng này (docs/db/quy-uoc.md, mục Quyền). */
    @Test
    void readonlyCannotSelectOutboxEventButAppHasDml() {
        for (String privilege : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
            assertThat(hasTablePrivilege("mep_app", "plt.outbox_event", privilege))
                    .as("mep_app %s plt.outbox_event", privilege)
                    .isTrue();
        }
        assertThat(hasTablePrivilege("mep_readonly", "plt.outbox_event", "SELECT"))
                .isFalse();
        assertThat(hasTablePrivilege("mep_readonly", "plt.outbox_handled", "SELECT"))
                .isTrue();
        assertThat(hasTablePrivilege("mep_app", "plt.outbox_handled", "INSERT")).isTrue();
    }

    /**
     * {@code outbox_stats} mô tả tồn đọng cho người vận hành: {@code pending} là MỌI sự kiện {@code PENDING} (kể cả sự kiện
     * đang chờ thử lại, {@code available_at} ở tương lai), {@code failed} là mọi sự kiện {@code FAILED},
     * {@code oldest_pending_at} là {@code created_at} sớm nhất của {@code PENDING} (tuổi của sự kiện chưa xử lý lâu nhất).
     * Database dùng chung nên số đếm so theo hiệu trước/sau; sự kiện cũ nhất tạo ở năm 1998, sớm hơn mọi test khác.
     */
    @Test
    void statsCountsPendingAndFailed() {
        UUID tenant = UUID.randomUUID();
        Instant start = Instant.parse("1998-02-03T04:00:00Z");
        Instant now = start.plusSeconds(60);
        OutboxStats before = store.stats(now);

        clock.setInstant(start);
        UUID retrying = publishAs(tenant, "tst.WaitingForRetry");
        clock.setInstant(start.plusSeconds(5));
        publishAs(tenant, "tst.NewerPending");
        clock.setInstant(start.plusSeconds(6));
        UUID done = publishAs(tenant, "tst.AlreadyDone");
        clock.setInstant(start.plusSeconds(7));
        UUID failed = publishAs(tenant, "tst.GaveUp");
        markDone(tenant, done, start.plusSeconds(8));
        markFailed(tenant, failed);
        // Sự kiện cũ nhất đã thử một lần và đang chờ thử lại sau 1 giờ: vẫn PENDING, nhưng chưa đến hạn tại `now`.
        markRetrying(tenant, retrying, start.plus(Duration.ofHours(1)));

        OutboxStats stats = store.stats(now);

        EventRow retryingRow = rowOf(tenant, retrying).orElseThrow();
        assertThat(retryingRow.status()).isEqualTo("PENDING");
        assertThat(retryingRow.attempts()).isEqualTo(1);
        assertThat(retryingRow.availableAt()).isAfter(now);
        // pending đếm cả sự kiện đang chờ thử lại (retrying) cùng sự kiện đến hạn (NewerPending); DONE và FAILED thì
        // không.
        assertThat(stats.pending() - before.pending()).isEqualTo(2);
        assertThat(stats.failed() - before.failed()).isEqualTo(1);
        // Cũ nhất theo created_at (start), không theo available_at (của retrying là start + 1 giờ, của NewerPending là
        // start + 5 giây).
        assertThat(retryingRow.createdAt()).isEqualTo(start);
        assertThat(stats.oldestPendingAt()).isEqualTo(retryingRow.createdAt());
        // Tồn đọng không phụ thuộc mốc hỏi: p_now hiện không ảnh hưởng kết quả (giữ trong chữ ký cho nhất quán và dùng
        // sau này).
        assertThat(store.stats(start.plus(Duration.ofHours(2)))).isEqualTo(stats);
    }

    // --- khóa và ghi trạng thái của worker: mỗi câu SQL tự giữ điều kiện status = PENDING ---

    @Test
    void lockDueReturnsOnlyPendingEventsThatAreDue() {
        UUID tenant = UUID.randomUUID();
        Instant start = Instant.parse("1999-12-01T00:00:00Z");
        clock.setInstant(start);
        UUID pending = publishAs(tenant, "tst.LockProbe");
        UUID done = publishAs(tenant, "tst.LockProbe");
        UUID failed = publishAs(tenant, "tst.LockProbe");
        UUID retrying = publishAs(tenant, "tst.LockProbe");
        markDone(tenant, done, start);
        markFailed(tenant, failed);
        markRetrying(tenant, retrying, start.plus(Duration.ofHours(1)));

        Optional<LockedEvent> locked = inTenant(tenant, () -> store.lockDue(pending, start));

        assertThat(locked).hasValueSatisfying(event -> {
            assertThat(event.eventId()).isEqualTo(pending);
            assertThat(event.tenantId()).isEqualTo(tenant);
            assertThat(event.eventType()).isEqualTo("tst.LockProbe");
            assertThat(event.createdAt()).isEqualTo(start);
        });
        // DONE và FAILED không bao giờ được khóa lại; chờ thử lại thì chưa đến hạn.
        assertThat(inTenant(tenant, () -> store.lockDue(done, start))).isEmpty();
        assertThat(inTenant(tenant, () -> store.lockDue(failed, start))).isEmpty();
        assertThat(inTenant(tenant, () -> store.lockDue(retrying, start))).isEmpty();
        assertThat(inTenant(tenant, () -> store.lockDue(retrying, start.plus(Duration.ofHours(2)))))
                .isPresent();
        // Tenant khác không thấy sự kiện (RLS).
        assertThat(inTenant(UUID.randomUUID(), () -> store.lockDue(pending, start)))
                .isEmpty();
    }

    @Test
    void lockPendingAttemptsReturnsOnlyForPendingEvents() {
        UUID tenant = UUID.randomUUID();
        Instant start = Instant.parse("1999-12-02T00:00:00Z");
        clock.setInstant(start);
        UUID fresh = publishAs(tenant, "tst.LockProbe");
        UUID retrying = publishAs(tenant, "tst.LockProbe");
        UUID done = publishAs(tenant, "tst.LockProbe");
        UUID failed = publishAs(tenant, "tst.LockProbe");
        markRetrying(tenant, retrying, start.plus(Duration.ofHours(1)));
        markDone(tenant, done, start);
        markFailed(tenant, failed);

        assertThat(inTenant(tenant, () -> store.lockPendingAttempts(fresh))).hasValue(0);
        // Đang chờ thử lại vẫn khóa được (không kiểm available_at): việc ghi thất bại không được mất.
        assertThat(inTenant(tenant, () -> store.lockPendingAttempts(retrying))).hasValue(1);
        // DONE và FAILED không bao giờ được hồi sinh.
        assertThat(inTenant(tenant, () -> store.lockPendingAttempts(done))).isEmpty();
        assertThat(inTenant(tenant, () -> store.lockPendingAttempts(failed))).isEmpty();
    }

    @Test
    void recordFailureUpdatesPendingEventAndCanMarkItFailed() {
        UUID tenant = UUID.randomUUID();
        Instant start = Instant.parse("1999-12-03T00:00:00Z");
        clock.setInstant(start);
        UUID retry = publishAs(tenant, "tst.LockProbe");
        UUID giveUp = publishAs(tenant, "tst.LockProbe");
        Instant retryAt = start.plusSeconds(10);
        Instant now = start.plusSeconds(1);

        boolean retried = inTenant(tenant, () -> store.recordFailure(retry, 1, false, retryAt, "lỗi một", now));
        boolean gaveUp = inTenant(tenant, () -> store.recordFailure(giveUp, 10, true, retryAt, "lỗi mười", now));

        assertThat(retried).isTrue();
        EventRow retryRow = rowOf(tenant, retry).orElseThrow();
        assertThat(retryRow.status()).isEqualTo("PENDING");
        assertThat(retryRow.attempts()).isEqualTo(1);
        assertThat(retryRow.availableAt()).isEqualTo(retryAt);
        assertThat(retryRow.lastError()).isEqualTo("lỗi một");
        assertThat(retryRow.version()).isEqualTo(1);
        assertThat(retryRow.updatedAt()).isEqualTo(now);
        assertThat(retryRow.updatedBy()).isEqualTo(TenantContext.SYSTEM_USER_ID);
        assertThat(gaveUp).isTrue();
        EventRow giveUpRow = rowOf(tenant, giveUp).orElseThrow();
        assertThat(giveUpRow.status()).isEqualTo("FAILED");
        assertThat(giveUpRow.attempts()).isEqualTo(10);
    }

    @Test
    void recordFailureChangesNothingOnDoneOrFailedEvents() {
        UUID tenant = UUID.randomUUID();
        Instant start = Instant.parse("1999-12-04T00:00:00Z");
        clock.setInstant(start);
        UUID done = publishAs(tenant, "tst.LockProbe");
        UUID failed = publishAs(tenant, "tst.LockProbe");
        markDone(tenant, done, start);
        markFailed(tenant, failed);
        EventRow doneBefore = rowOf(tenant, done).orElseThrow();
        EventRow failedBefore = rowOf(tenant, failed).orElseThrow();
        Instant later = start.plusSeconds(60);

        // Gọi thẳng, không qua lockPendingAttempts: chính câu update phải từ chối dòng không còn PENDING.
        boolean doneChanged = inTenant(tenant, () -> store.recordFailure(done, 5, false, later, "lỗi muộn", later));
        boolean failedChanged = inTenant(tenant, () -> store.recordFailure(failed, 11, true, later, "lỗi muộn", later));

        assertThat(doneChanged).isFalse();
        assertThat(failedChanged).isFalse();
        assertThat(rowOf(tenant, done).orElseThrow()).isEqualTo(doneBefore);
        assertThat(rowOf(tenant, failed).orElseThrow()).isEqualTo(failedBefore);
        assertThat(doneBefore.status()).isEqualTo("DONE");
        assertThat(failedBefore.status()).isEqualTo("FAILED");
    }

    @Test
    void markDoneIfCompleteNeedsEveryListedHandler() {
        UUID tenant = UUID.randomUUID();
        Instant start = Instant.parse("1999-12-05T00:00:00Z");
        clock.setInstant(start);
        UUID event = publishAs(tenant, "tst.LockProbe");
        Instant doneAt = start.plusSeconds(30);
        inTenant(tenant, () -> insertHandled(tenant, event, "ke-toan-a", start));
        // Handler ngoài danh sách đã xong không thay được handler trong danh sách chưa xong.
        inTenant(tenant, () -> insertHandled(tenant, event, "ngoai-danh-sach", start));
        EventRow before = rowOf(tenant, event).orElseThrow();

        Optional<Instant> notYet =
                inTenant(tenant, () -> store.markDoneIfComplete(event, List.of("ke-toan-a", "ke-toan-b"), doneAt));

        assertThat(notYet).isEmpty();
        assertThat(rowOf(tenant, event).orElseThrow()).isEqualTo(before);
        assertThat(before.status()).isEqualTo("PENDING");

        inTenant(tenant, () -> insertHandled(tenant, event, "ke-toan-b", start));
        Optional<Instant> done =
                inTenant(tenant, () -> store.markDoneIfComplete(event, List.of("ke-toan-a", "ke-toan-b"), doneAt));

        assertThat(done).hasValue(start);
        EventRow after = rowOf(tenant, event).orElseThrow();
        assertThat(after.status()).isEqualTo("DONE");
        assertThat(after.processedAt()).isEqualTo(doneAt);
        assertThat(after.version()).isEqualTo(1);
    }

    @Test
    void markDoneIfCompleteWithoutHandlersMarksPendingEventDone() {
        UUID tenant = UUID.randomUUID();
        Instant start = Instant.parse("1999-12-06T00:00:00Z");
        clock.setInstant(start);
        UUID event = publishAs(tenant, "tst.LockProbe");

        Optional<Instant> done = inTenant(tenant, () -> store.markDoneIfComplete(event, List.of(), start));

        assertThat(done).hasValue(start);
        assertThat(rowOf(tenant, event).orElseThrow().status()).isEqualTo("DONE");
    }

    @Test
    void markDoneIfCompleteChangesNothingOnDoneOrFailedEvents() {
        UUID tenant = UUID.randomUUID();
        Instant start = Instant.parse("1999-12-07T00:00:00Z");
        clock.setInstant(start);
        UUID done = publishAs(tenant, "tst.LockProbe");
        UUID failed = publishAs(tenant, "tst.LockProbe");
        markDone(tenant, done, start);
        markFailed(tenant, failed);
        for (UUID event : List.of(done, failed)) {
            inTenant(tenant, () -> insertHandled(tenant, event, "ke-toan-a", start));
        }
        EventRow doneBefore = rowOf(tenant, done).orElseThrow();
        EventRow failedBefore = rowOf(tenant, failed).orElseThrow();
        Instant later = start.plusSeconds(60);

        // Mọi handler đã xong, nhưng sự kiện đã DONE/FAILED nên không được đặt lại (processed_at, version đứng yên).
        Optional<Instant> doneAgain =
                inTenant(tenant, () -> store.markDoneIfComplete(done, List.of("ke-toan-a"), later));
        Optional<Instant> failedDone =
                inTenant(tenant, () -> store.markDoneIfComplete(failed, List.of("ke-toan-a"), later));

        assertThat(doneAgain).isEmpty();
        assertThat(failedDone).isEmpty();
        assertThat(rowOf(tenant, done).orElseThrow()).isEqualTo(doneBefore);
        assertThat(rowOf(tenant, failed).orElseThrow()).isEqualTo(failedBefore);
        assertThat(failedBefore.status()).isEqualTo("FAILED");
    }

    // --- trợ giúp ---

    private UUID publishAs(UUID tenant, Object payload) {
        return publishAs(tenant, UUID.randomUUID(), payload);
    }

    private UUID publishAs(UUID tenant, String eventType) {
        return publishAs(tenant, eventType, UUID.randomUUID(), new VoucherApproved(UUID.randomUUID(), BigDecimal.ONE));
    }

    private UUID publishAs(UUID tenant, UUID aggregateId, Object payload) {
        return publishAs(tenant, EVENT_TYPE, aggregateId, payload);
    }

    private UUID publishAs(UUID tenant, String eventType, UUID aggregateId, Object payload) {
        UUID eventId = TenantFixtures.asTenant(
                tenant,
                () -> tx.execute(status -> platformApi.publish(eventType, AGGREGATE_TYPE, aggregateId, payload)));
        created.add(new Created(tenant, eventId));
        return eventId;
    }

    private Throwable publishFails(UUID tenant, String eventType, String aggregateType, UUID aggregateId) {
        return catchThrowable(() -> TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(status -> platformApi.publish(
                        eventType, aggregateType, aggregateId, new VoucherApproved(aggregateId, BigDecimal.ONE)))));
    }

    private Throwable publishPayloadFails(UUID tenant, UUID aggregateId, Object payload) {
        return catchThrowable(() -> TenantFixtures.runAsTenant(
                tenant,
                () -> tx.executeWithoutResult(
                        status -> platformApi.publish(EVENT_TYPE, AGGREGATE_TYPE, aggregateId, payload))));
    }

    /** Chạy {@code action} trong một transaction của {@code tenant} (người dùng hệ thống). */
    private <T> T inTenant(UUID tenant, Supplier<T> action) {
        return TenantContext.callAs(tenant, TenantContext.SYSTEM_USER_ID, () -> tx.execute(status -> action.get()));
    }

    private void markDone(UUID tenant, UUID eventId, Instant processedAt) {
        inTenant(
                tenant,
                () -> jdbc.sql("""
                        update plt.outbox_event set status = 'DONE', processed_at = :at where id = :id
                        """)
                        .param("at", OffsetDateTime.ofInstant(processedAt, java.time.ZoneOffset.UTC))
                        .param("id", eventId)
                        .update());
    }

    /** Mô phỏng một lần thử thất bại: vẫn PENDING, đã đếm một lần, {@code available_at} dời về {@code availableAt}. */
    private void markRetrying(UUID tenant, UUID eventId, Instant availableAt) {
        inTenant(
                tenant,
                () -> jdbc.sql("""
                        update plt.outbox_event set attempts = 1, last_error = 'x', available_at = :at where id = :id
                        """)
                        .param("at", OffsetDateTime.ofInstant(availableAt, java.time.ZoneOffset.UTC))
                        .param("id", eventId)
                        .update());
    }

    private void markFailed(UUID tenant, UUID eventId) {
        inTenant(tenant, () -> jdbc.sql("""
                        update plt.outbox_event set status = 'FAILED', attempts = 10, last_error = 'x' where id = :id
                        """).param("id", eventId).update());
    }

    private int insertRawEvent(UUID id, UUID tenantId) {
        Instant now = clock.instant();
        return jdbc.sql("""
                        insert into plt.outbox_event (id, tenant_id, event_type, aggregate_type, aggregate_id, payload,
                            status, attempts, available_at, version, created_at, created_by, updated_at, updated_by)
                        values (:id, :tenantId, :eventType, :aggregateType, :aggregateId, '{}'::jsonb,
                            'PENDING', 0, :now, 0, :now, :user, :now, :user)
                        """)
                .param("id", id)
                .param("tenantId", tenantId)
                .param("eventType", EVENT_TYPE)
                .param("aggregateType", AGGREGATE_TYPE)
                .param("aggregateId", UUID.randomUUID())
                .param("now", OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC))
                .param("user", TenantContext.SYSTEM_USER_ID)
                .update();
    }

    private int insertHandled(UUID tenantId, UUID eventId, String handler, Instant handledAt) {
        return jdbc.sql("""
                        insert into plt.outbox_handled (id, tenant_id, event_id, handler, handled_at)
                        values (:id, :tenantId, :eventId, :handler, :handledAt)
                        """)
                .param("id", Ids.newId())
                .param("tenantId", tenantId)
                .param("eventId", eventId)
                .param("handler", handler)
                .param("handledAt", OffsetDateTime.ofInstant(handledAt, java.time.ZoneOffset.UTC))
                .update();
    }

    private long handledCount(UUID tenant, UUID eventId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("select count(*) from plt.outbox_handled where event_id = :id")
                        .param("id", eventId)
                        .query(Long.class)
                        .single());
    }

    private long countByAggregate(UUID tenant, UUID aggregateId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("select count(*) from plt.outbox_event where aggregate_id = :id")
                        .param("id", aggregateId)
                        .query(Long.class)
                        .single());
    }

    private boolean hasTablePrivilege(String role, String table, String privilege) {
        return Boolean.TRUE.equals(jdbc.sql("select has_table_privilege(:role, :table, :privilege)")
                .param("role", role)
                .param("table", table)
                .param("privilege", privilege)
                .query(Boolean.class)
                .single());
    }

    private Optional<EventRow> rowOf(UUID tenant, UUID eventId) {
        return inTenant(
                tenant,
                () -> jdbc.sql("""
                        select tenant_id, event_type, aggregate_type, aggregate_id, status, attempts, available_at,
                               last_error, trace_id, processed_at, version, created_at, created_by, updated_at,
                               updated_by, payload ->> 'amount' as amount, payload ->> 'voucherId' as voucher_id
                        from plt.outbox_event where id = :id
                        """)
                        .param("id", eventId)
                        .query((rs, rowNum) -> new EventRow(
                                rs.getObject("tenant_id", UUID.class),
                                rs.getString("event_type"),
                                rs.getString("aggregate_type"),
                                rs.getObject("aggregate_id", UUID.class),
                                rs.getString("status"),
                                rs.getInt("attempts"),
                                instant(rs.getObject("available_at", OffsetDateTime.class)),
                                rs.getString("last_error"),
                                rs.getString("trace_id"),
                                instant(rs.getObject("processed_at", OffsetDateTime.class)),
                                rs.getLong("version"),
                                instant(rs.getObject("created_at", OffsetDateTime.class)),
                                rs.getObject("created_by", UUID.class),
                                instant(rs.getObject("updated_at", OffsetDateTime.class)),
                                rs.getObject("updated_by", UUID.class),
                                rs.getString("amount"),
                                rs.getString("voucher_id")))
                        .optional());
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    /** Một dòng {@code plt.outbox_event} đọc lại cho test (kèm hai field của payload mẫu). */
    private record EventRow(
            UUID tenantId,
            String eventType,
            String aggregateType,
            UUID aggregateId,
            String status,
            int attempts,
            Instant availableAt,
            String lastError,
            String traceId,
            Instant processedAt,
            long version,
            Instant createdAt,
            UUID createdBy,
            Instant updatedAt,
            UUID updatedBy,
            String amount,
            String payloadVoucherId) {}
}
