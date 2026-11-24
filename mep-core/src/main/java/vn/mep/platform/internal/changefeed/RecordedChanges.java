package vn.mep.platform.internal.changefeed;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronization;

/**
 * Các thay đổi {@code (tenant, topic, entityId)} đã ghi vào change feed trong <b>một transaction</b>, để {@code append} không
 * ghi trùng. Là một {@link TransactionSynchronization} đăng ký vào chính transaction: danh sách đồng bộ là của riêng từng
 * transaction (transaction bị tạm dừng bởi {@code REQUIRES_NEW} giữ danh sách của nó, transaction mới bắt đầu với danh sách
 * rỗng) và biến mất khi transaction kết thúc, nên không có gì phải dọn và không rò sang transaction khác trên cùng luồng.
 * <p>
 * <b>Theo savepoint:</b> rollback về savepoint xóa các dòng đã insert sau nó. Nếu tập vẫn nhớ chúng, lần báo lại sau đó bị coi
 * là trùng và thay đổi mất hẳn, nên mỗi savepoint chụp lại tập và rollback về savepoint đó khôi phục đúng bản chụp (thiếu bản
 * chụp thì bỏ hết: ghi thừa một dòng còn hơn mất thay đổi). <b>Hôm nay không có đường nào tới savepoint:</b>
 * {@code JpaTransactionManager} với {@code HibernateJpaDialect} không hỗ trợ {@code Propagation.NESTED} (ném
 * {@code NestedTransactionNotSupportedException}, {@code ChangeFeedIT.nestedTransactionsAreNotSupported} canh điều đó); phần mã
 * này giữ cho đúng nếu nền thay đổi.
 */
final class RecordedChanges implements TransactionSynchronization {

    private Set<ChangeKey> keys = new HashSet<>();
    private final Map<Object, Set<ChangeKey>> atSavepoint = new IdentityHashMap<>();

    /** {@code true} nếu đây là lần đầu cặp này được ghi trong transaction (và ghi nhớ nó). */
    boolean firstTime(UUID tenantId, String topic, UUID entityId) {
        return keys.add(new ChangeKey(tenantId, topic, entityId));
    }

    @Override
    public void savepoint(Object savepoint) {
        atSavepoint.put(savepoint, new HashSet<>(keys));
    }

    @Override
    public void savepointRollback(Object savepoint) {
        Set<ChangeKey> snapshot = atSavepoint.get(savepoint);
        keys = snapshot == null ? new HashSet<>() : new HashSet<>(snapshot);
    }

    private record ChangeKey(UUID tenantId, String topic, UUID entityId) {}
}
