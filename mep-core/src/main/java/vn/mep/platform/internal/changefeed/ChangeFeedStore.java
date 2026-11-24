package vn.mep.platform.internal.changefeed;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.mep.platform.internal.outbox.OutboxStore;
import vn.mep.platform.kernel.Ids;
import vn.mep.platform.kernel.TenantContext;

/**
 * Đọc ghi {@code plt.change_feed} (ADR 0007, ADR 0017): ghi thay đổi cùng transaction với người gọi, đọc theo phiên bản cho
 * {@code GET /api/updates}, và dọn dòng quá hạn. Module khác không dùng lớp này mà đi qua {@code PlatformApi.notifyChange}.
 * <p>
 * <b>Ghi ({@link #append}):</b> {@link Propagation#MANDATORY}, như {@code OutboxStore.append}: thay đổi tự commit riêng là thay
 * đổi của một chứng từ có thể đã rollback, nên không có transaction thì {@code IllegalTransactionStateException}. Dòng được
 * insert với {@code seq} rỗng; <b>phiên bản do trigger cấp lúc commit</b> ({@code plt.change_feed_assign_seq}, khóa advisory
 * theo tenant), nên trong một tenant {@code seq} lớn hơn khi và chỉ khi commit muộn hơn. Rollback thì dòng mất, không để lại
 * phiên bản nào.
 * <p>
 * <b>Đọc ({@link #findAfter}, {@link #position}):</b> dưới RLS của transaction người gọi, chỉ thấy dòng đã commit (đã có
 * {@code seq}) của tenant mình. <b>Dọn ({@link #purge}):</b> hàm {@code SECURITY DEFINER} đa tenant (ADR 0016).
 */
@Component
public class ChangeFeedStore {

    /** {@code id} của dòng duy nhất trong {@code plt.change_feed_purge}. */
    private static final UUID PURGE_MARKER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private final JdbcClient jdbc;
    private final Clock clock;

    public ChangeFeedStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * Ghi một thay đổi {@code (topic, entityId)} của tenant hiện tại. Cùng cặp {@code (topic, entityId)} gọi nhiều lần trong
     * <b>một transaction</b> chỉ ghi một dòng (tập đã ghi gắn với transaction đó: transaction bị tạm dừng bởi
     * {@code REQUIRES_NEW} có tập riêng, không che thay đổi của transaction mới).
     *
     * @throws IllegalArgumentException {@code topic} sai dạng {@code <module>.<bảng>} (cùng dạng {@code aggregate_type} của outbox)
     * @throws IllegalStateException    ngoài mọi phạm vi {@code TenantContext}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String topic, UUID entityId) {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(entityId, "entityId");
        if (!OutboxStore.AGGREGATE_TYPE_PATTERN.matcher(topic).matches()) {
            throw new IllegalArgumentException("Topic của change feed phải có dạng <module>.<bảng> khớp "
                    + OutboxStore.AGGREGATE_TYPE_PATTERN.pattern() + ": " + topic);
        }
        UUID tenantId = TenantContext.requireTenantId();
        UUID userId = TenantContext.currentUserId()
                .orElseThrow(() -> new IllegalStateException("Không xác định được người dùng của phiên hiện tại"));
        if (!firstTimeInTransaction(tenantId, topic, entityId)) {
            return;
        }
        jdbc.sql("""
                        insert into plt.change_feed (id, tenant_id, seq, topic, entity_id, changed_at, changed_by)
                        values (:id, :tenantId, null, :topic, :entityId, :now, :userId)
                        """)
                .param("id", Ids.newId())
                .param("tenantId", tenantId)
                .param("topic", topic)
                .param("entityId", entityId)
                .param("now", utc(clock.instant()))
                .param("userId", userId)
                .update();
    }

    /**
     * Tối đa {@code limit} dòng của tenant hiện tại có {@code seq > since}, theo {@code seq} tăng dần. Chỉ dòng đã commit có
     * {@code seq}. Chạy trong transaction của người gọi (đọc dưới RLS).
     */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public List<ChangeFeedRow> findAfter(long since, int limit) {
        return jdbc.sql("""
                        select seq, topic, entity_id from plt.change_feed
                        where tenant_id = :tenantId and seq > :since
                        order by seq
                        limit :limit
                        """)
                .param("tenantId", TenantContext.requireTenantId())
                .param("since", since)
                .param("limit", limit)
                .query((rs, rowNum) -> new ChangeFeedRow(
                        rs.getLong("seq"), rs.getString("topic"), rs.getObject("entity_id", UUID.class)))
                .list();
    }

    /**
     * Mốc dọn và phiên bản hiện tại của tenant, đọc trong <b>một câu lệnh</b> (một snapshot). Phiên bản hiện tại là
     * {@code max(seq của tenant)}, không thấp hơn mốc dọn: tenant im lặng (mọi dòng đã dọn) vẫn có phiên bản để trả cho giao
     * diện, và phiên bản đó không bao giờ nhỏ hơn mốc nên lần hỏi kế tiếp không bị {@code reset} lần nữa.
     */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public ChangeFeedPosition position() {
        return jdbc.sql("""
                        select p.purged_through,
                               greatest(p.purged_through, coalesce(
                                   (select max(f.seq) from plt.change_feed f where f.tenant_id = :tenantId), 0)) as current_version
                        from plt.change_feed_purge p
                        where p.id = :markerId
                        """)
                .param("tenantId", TenantContext.requireTenantId())
                .param("markerId", PURGE_MARKER_ID)
                .query((rs, rowNum) ->
                        new ChangeFeedPosition(rs.getLong("purged_through"), rs.getLong("current_version")))
                .single();
    }

    /**
     * Xóa dòng của <b>mọi tenant</b> đã quá hạn lưu và đẩy mốc dọn (hàm {@code plt.purge_change_feed}, {@code SECURITY
     * DEFINER}, ADR 0016), trả số dòng đã xóa. Chạy được khi không có tenant; tự mở transaction nếu chưa có.
     *
     * @param before dòng có {@code changed_at < before} được dọn (cùng mọi dòng có {@code seq} nhỏ hơn hoặc bằng chúng)
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public long purge(Instant before) {
        return jdbc.sql("select plt.purge_change_feed(cast(:before as timestamptz))")
                .param("before", utc(before))
                .query(Long.class)
                .single();
    }

    /**
     * Ghi nhận cặp {@code (tenant, topic, entityId)} cho transaction hiện tại và cho biết đây có phải lần đầu không. Tập đã
     * ghi nằm trong một {@link TransactionSynchronization} đăng ký vào chính transaction: danh sách đồng bộ là của riêng từng
     * transaction (transaction bị tạm dừng giữ danh sách của nó, transaction mới bắt đầu với danh sách rỗng) và biến mất khi
     * transaction kết thúc, nên không có gì phải dọn và không rò sang transaction khác trên cùng luồng.
     */
    private static boolean firstTimeInTransaction(UUID tenantId, String topic, UUID entityId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            // Không có đồng bộ hóa giao dịch (quản lý giao dịch cấu hình không đồng bộ): ghi thừa một dòng vô hại vì
            // người đọc
            // gộp id trùng; chỉ mất việc gộp sớm.
            return true;
        }
        RecordedChanges recorded = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(RecordedChanges.class::isInstance)
                .map(RecordedChanges.class::cast)
                .findFirst()
                .orElse(null);
        if (recorded == null) {
            recorded = new RecordedChanges();
            TransactionSynchronizationManager.registerSynchronization(recorded);
        }
        return recorded.keys.add(new ChangeKey(tenantId, topic, entityId));
    }

    /** Cột là {@code timestamptz} (micro giây): cắt về micro giây để giá trị đọc lại bằng giá trị đã đặt. */
    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    private record ChangeKey(UUID tenantId, String topic, UUID entityId) {}

    /** Các thay đổi đã ghi của một transaction; không làm gì khi transaction kết thúc (danh sách đồng bộ tự bỏ). */
    private static final class RecordedChanges implements TransactionSynchronization {

        private final Set<ChangeKey> keys = new HashSet<>();
    }
}
