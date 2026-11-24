package vn.mep.platform.internal.audit;

import java.util.Optional;
import java.util.UUID;
import org.hibernate.event.spi.PostLoadEvent;
import org.hibernate.event.spi.PostLoadEventListener;
import org.hibernate.event.spi.PreDeleteEvent;
import org.hibernate.event.spi.PreDeleteEventListener;
import org.hibernate.event.spi.PreInsertEvent;
import org.hibernate.event.spi.PreInsertEventListener;
import org.hibernate.event.spi.PreUpdateEvent;
import org.hibernate.event.spi.PreUpdateEventListener;
import org.hibernate.proxy.HibernateProxy;
import vn.mep.platform.kernel.TenantContext;
import vn.mep.platform.kernel.TenantEntity;

/**
 * Chặn đổi {@link TenantContext} giữa một transaction (ADR 0011, ADR 0017; đóng việc hoãn "bindResource" của M2).
 * <p>
 * Transaction đặt {@code app.tenant_id} <b>một lần lúc bắt đầu</b> ({@code TenantSessionJpaDialect}), còn code nghiệp vụ đọc
 * tenant từ {@link TenantContext} <b>mỗi lần</b>. Hai nơi này lệch nhau khi ai đó mở {@code TenantContext.runAs(B)} bên trong
 * transaction của tenant A: database vẫn ở A (RLS cho thấy dòng của A) nhưng code tưởng đã sang B, nên dữ liệu hai tenant có
 * thể lẫn vào nhau mà không có lỗi nào. Listener này biến chỗ lệch đó thành lỗi lớn tiếng: khi một {@link TenantEntity} được
 * <b>nạp</b> (post-load), <b>thêm</b>, <b>sửa</b> hoặc <b>xóa</b> mà {@code tenantId} của nó khác tenant của
 * {@link TenantContext} lúc đó (kể cả khi phiên không có tenant), ném {@link IllegalStateException}.
 * <p>
 * Chỉ áp cho {@link TenantEntity}; thực thể khác (không có {@code tenant_id}) đi qua. Không đổi hành vi của đường hợp lệ:
 * request và job chạy trong một phạm vi tenant từ đầu đến cuối transaction nên luôn khớp. Bổ sung cho kiểm tra lúc lưu và
 * sửa ở {@code TenantEntity} (không bắt được xóa và nạp) và cho RLS (không bắt được lệch giữa ngữ cảnh ứng dụng và biến
 * phiên của một transaction đã mở).
 */
final class TenantConsistencyListener
        implements PreInsertEventListener, PreUpdateEventListener, PreDeleteEventListener, PostLoadEventListener {

    @Override
    public boolean onPreInsert(PreInsertEvent event) {
        verify(event.getEntity(), "thêm");
        return false;
    }

    @Override
    public boolean onPreUpdate(PreUpdateEvent event) {
        verify(event.getEntity(), "sửa");
        return false;
    }

    @Override
    public boolean onPreDelete(PreDeleteEvent event) {
        verify(event.getEntity(), "xóa");
        return false;
    }

    @Override
    public void onPostLoad(PostLoadEvent event) {
        verify(event.getEntity(), "nạp");
    }

    private static void verify(Object entity, String operation) {
        if (!(entity instanceof TenantEntity tenantEntity)) {
            return;
        }
        UUID owner = tenantEntity.getTenantId();
        Optional<UUID> current = TenantContext.currentTenantId();
        if (owner != null && current.isPresent() && owner.equals(current.get())) {
            return;
        }
        throw new IllegalStateException("TenantContext đổi giữa transaction: không được " + operation + " thực thể "
                + entityName(tenantEntity) + " thuộc tenant " + (owner == null ? "(chưa gán)" : owner.toString())
                + " khi phiên hiện tại chạy dưới "
                + current.map(tenant -> "tenant " + tenant).orElse("phạm vi không có tenant")
                + ". Transaction đặt app.tenant_id một lần lúc bắt đầu nên đổi TenantContext giữa chừng không đổi tenant của"
                + " transaction; mở phạm vi tenant trước, rồi mới mở transaction bên trong nó.");
    }

    private static String entityName(TenantEntity entity) {
        return entity instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getEntityName()
                : entity.getClass().getSimpleName();
    }
}
